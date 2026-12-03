package com.example.core.ai

import kotlinx.serialization.Serializable

@Serializable
enum class AgentStepStatus {
    PLANNED,
    RUNNING,
    COMPLETED,
    FAILED,
    WAITING_APPROVAL,
    CANCELLED
}

@Serializable
data class AgentStepLog(
    val id: String,
    val stepNumber: Int,
    val toolName: String,
    val summary: String,
    val status: AgentStepStatus,
    val resultMessage: String = "",
    val errorMessage: String = "",
    val verified: Boolean = false,
    val proposal: ToolProposal? = null
)

data class AgentActivityState(
    val goal: String = "",
    val isRunning: Boolean = false,
    val steps: List<AgentStepLog> = emptyList(),
    val currentOperation: String = "",
    val finalSummary: String = "",
    val isExpanded: Boolean = false
)
