package com.example.ui.automation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.automation.AutomationEngine
import com.example.data.local.entity.AutomationActionType
import com.example.data.local.entity.AutomationConditionType
import com.example.data.local.entity.AutomationRuleEntity
import com.example.data.local.entity.AutomationRunLogEntity
import com.example.data.local.entity.AutomationTriggerType
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AutomationUiState(
    val rules: List<AutomationRuleEntity> = emptyList(),
    val runLogs: List<AutomationRunLogEntity> = emptyList(),
    val emergencyShutdown: Boolean = false,
    val exactAlarmPermitted: Boolean = false,
    val draftPreview: AutomationRuleEntity? = null,
    val statusMessage: String? = null
)

class AutomationViewModel(
    private val aiMemoryRepo: AiAndMemoryRepository,
    private val preferencesRepo: UserPreferencesRepository,
    private val engine: AutomationEngine
) : ViewModel() {

    private val _draftPreview = MutableStateFlow<AutomationRuleEntity?>(null)
    private val _statusMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<AutomationUiState> = combine(
        aiMemoryRepo.automationRules,
        aiMemoryRepo.automationRunLogs,
        preferencesRepo.preferencesFlow,
        _draftPreview,
        _statusMessage
    ) { rules, logs, prefs, draft, msg ->
        AutomationUiState(
            rules = rules,
            runLogs = logs,
            emergencyShutdown = prefs.emergencyAutomationShutdown,
            exactAlarmPermitted = engine.canScheduleExactAlarms(),
            draftPreview = draft,
            statusMessage = msg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = AutomationUiState()
    )

    fun setEmergencyShutdown(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) {
                engine.emergencyShutdownAll()
                _statusMessage.value = "Emergency shutdown activated: all automations paused."
            } else {
                preferencesRepo.updateEmergencyAutomationShutdown(false)
                _statusMessage.value = "Emergency shutdown lifted. Re-enable desired rules below."
            }
        }
    }

    fun draftFromNaturalLanguage(instruction: String) {
        if (instruction.isBlank()) return
        viewModelScope.launch {
            _statusMessage.value = "Drafting automation rule..."
            engine.draftRuleFromNaturalLanguage(instruction).fold(
                onSuccess = { draft ->
                    _draftPreview.value = draft
                    _statusMessage.value = "Drafted automation preview — review before saving."
                },
                onFailure = { err ->
                    _statusMessage.value = err.message ?: "Unable to draft rule from AI provider."
                }
            )
        }
    }

    fun clearDraftPreview() {
        _draftPreview.value = null
    }

    fun saveRule(
        id: Long = 0L,
        name: String,
        description: String,
        triggerType: AutomationTriggerType,
        conditionType: AutomationConditionType,
        actionType: AutomationActionType,
        actionPayload: String,
        hourOfDay: Int,
        minuteOfDay: Int,
        dayOfWeek: Int,
        dayOfMonth: Int,
        useExactAlarmIfPermitted: Boolean,
        requiresApproval: Boolean,
        isEnabled: Boolean
    ) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val entity = AutomationRuleEntity(
                id = id,
                name = name.trim(),
                description = description.trim(),
                triggerType = triggerType.name,
                hourOfDay = hourOfDay.coerceIn(0, 23),
                minuteOfDay = minuteOfDay.coerceIn(0, 59),
                dayOfWeek = dayOfWeek.coerceIn(1, 7),
                dayOfMonth = dayOfMonth.coerceIn(1, 28),
                conditionType = conditionType.name,
                actionType = actionType.name,
                actionTitle = name.trim(),
                actionPayload = actionPayload.trim(),
                requiresApproval = requiresApproval,
                useExactAlarmIfPermitted = useExactAlarmIfPermitted,
                isEnabled = isEnabled
            )
            val savedId = aiMemoryRepo.saveAutomationRule(entity)
            val persisted = entity.copy(id = savedId)
            if (persisted.isEnabled && !uiState.value.emergencyShutdown) {
                engine.scheduleRule(persisted)
            } else {
                engine.cancelRuleSchedule(savedId)
            }
            _draftPreview.value = null
            _statusMessage.value = "Saved automation \"${persisted.name}\"."
        }
    }

    fun toggleRuleEnabled(rule: AutomationRuleEntity, enabled: Boolean) {
        viewModelScope.launch {
            val updated = rule.copy(isEnabled = enabled)
            aiMemoryRepo.saveAutomationRule(updated)
            if (enabled && !uiState.value.emergencyShutdown) {
                engine.scheduleRule(updated)
                _statusMessage.value = "Enabled ${rule.name}."
            } else {
                engine.cancelRuleSchedule(rule.id)
                _statusMessage.value = "Paused ${rule.name}."
            }
        }
    }

    fun duplicateRule(rule: AutomationRuleEntity) {
        viewModelScope.launch {
            val copy = rule.copy(id = 0L, name = "${rule.name} (Copy)", isEnabled = false)
            aiMemoryRepo.saveAutomationRule(copy)
            _statusMessage.value = "Duplicated ${rule.name} (paused)."
        }
    }

    fun deleteRule(ruleId: Long) {
        viewModelScope.launch {
            engine.cancelRuleSchedule(ruleId)
            aiMemoryRepo.deleteAutomationRule(ruleId)
            _statusMessage.value = "Deleted automation."
        }
    }

    fun runNow(rule: AutomationRuleEntity) {
        viewModelScope.launch {
            val outcome = engine.executeRule(rule, bypassApproval = true)
            _statusMessage.value = "${rule.name}: ${outcome.message}"
        }
    }

    fun retryFailedRun(log: AutomationRunLogEntity) {
        viewModelScope.launch {
            val rule = uiState.value.rules.firstOrNull { it.id == log.ruleId }
            if (rule == null) {
                _statusMessage.value = "Original rule no longer exists."
                return@launch
            }
            val outcome = engine.executeRule(rule, bypassApproval = true)
            _statusMessage.value = "Retry ${rule.name}: ${outcome.message}"
        }
    }

    fun clearHistory() {
        viewModelScope.launch { aiMemoryRepo.clearAutomationLogs() }
    }

    class Factory(
        private val aiMemoryRepo: AiAndMemoryRepository,
        private val preferencesRepo: UserPreferencesRepository,
        private val engine: AutomationEngine
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            AutomationViewModel(aiMemoryRepo, preferencesRepo, engine) as T
    }
}
