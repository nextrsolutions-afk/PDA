package com.example.ui.cloud

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.firebase.CloudNote
import com.example.core.firebase.CloudSyncRepository
import com.example.core.firebase.CloudTask
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface CloudUiState<out T> {
    data object Loading : CloudUiState<Nothing>
    data class Success<T>(val data: T) : CloudUiState<T>
    data class Error(val message: String) : CloudUiState<Nothing>
}

class CloudSyncViewModel(
    private val repository: CloudSyncRepository
) : ViewModel() {

    val notesState: StateFlow<CloudUiState<List<CloudNote>>> = repository.observeNotes()
        .map<List<CloudNote>, CloudUiState<List<CloudNote>>> { CloudUiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            emit(CloudUiState.Error(rootError.message ?: "Failed to load cloud notes."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = CloudUiState.Loading
        )

    val tasksState: StateFlow<CloudUiState<List<CloudTask>>> = repository.observeTasks()
        .map<List<CloudTask>, CloudUiState<List<CloudTask>>> { CloudUiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            emit(CloudUiState.Error(rootError.message ?: "Failed to load cloud tasks."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = CloudUiState.Loading
        )

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    init {
        viewModelScope.launch {
            repository.upsertUserProfile()
        }
    }

    fun clearFeedback() {
        _statusMessage.value = null
        _errorMessage.value = null
    }

    fun pushLocalToCloud() {
        runAction {
            repository.pushLocalRecordsToCloud().fold(
                onSuccess = { _statusMessage.value = it },
                onFailure = { _errorMessage.value = it.localizedMessage ?: "Failed to push records to Cloud Firestore." }
            )
        }
    }

    fun pullCloudToLocal() {
        runAction {
            repository.pullCloudRecordsToLocal().fold(
                onSuccess = { _statusMessage.value = it },
                onFailure = { _errorMessage.value = it.localizedMessage ?: "Failed to import records from Cloud Firestore." }
            )
        }
    }

    fun addCloudNote(title: String, content: String, category: String = "General") {
        runAction {
            repository.addNote(title, content, category).fold(
                onSuccess = { _statusMessage.value = "Note saved to Cloud Firestore." },
                onFailure = { _errorMessage.value = it.localizedMessage ?: "Failed to save note." }
            )
        }
    }

    fun toggleNotePinned(note: CloudNote) {
        runAction {
            repository.toggleNotePinned(note).onFailure {
                _errorMessage.value = it.localizedMessage ?: "Failed to update note."
            }
        }
    }

    fun deleteCloudNote(noteId: String) {
        runAction {
            repository.deleteNote(noteId).onFailure {
                _errorMessage.value = it.localizedMessage ?: "Failed to delete note."
            }
        }
    }

    fun addCloudTask(title: String, description: String, priority: String = "MEDIUM") {
        runAction {
            repository.addTask(title, description, priority).fold(
                onSuccess = { _statusMessage.value = "Task saved to Cloud Firestore." },
                onFailure = { _errorMessage.value = it.localizedMessage ?: "Failed to save task." }
            )
        }
    }

    fun toggleTaskCompleted(task: CloudTask) {
        runAction {
            repository.toggleTaskCompleted(task).onFailure {
                _errorMessage.value = it.localizedMessage ?: "Failed to update task."
            }
        }
    }

    fun deleteCloudTask(taskId: String) {
        runAction {
            repository.deleteTask(taskId).onFailure {
                _errorMessage.value = it.localizedMessage ?: "Failed to delete task."
            }
        }
    }

    private fun runAction(block: suspend () -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            _statusMessage.value = null
            try {
                block()
            } finally {
                _isBusy.value = false
            }
        }
    }
}
