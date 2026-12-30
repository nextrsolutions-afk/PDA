package com.example.core.firebase

import android.content.Context
import com.example.R
import com.example.data.local.entity.NoteEntity
import com.example.data.local.entity.TaskEntity
import com.example.data.repository.ProductivityRepository
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class CloudSyncRepository(
    private val db: FirebaseFirestore,
    private val productivityRepository: ProductivityRepository
) {
    constructor(context: Context, productivityRepository: ProductivityRepository) : this(
        db = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        ),
        productivityRepository = productivityRepository
    )

    private val auth = Firebase.auth

    private fun requireUserId(): String =
        auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("User must be signed in with Google before accessing Cloud Sync.")

    suspend fun upsertUserProfile(): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val user = auth.currentUser
                ?: throw IllegalStateException("User must be signed in with Google before syncing profile.")
            val uid = user.uid
            val docRef = db.collection("users").document(uid)
            docPath = docRef.path
            val snapshot = docRef.get().await()
            val profile = CloudUserProfile(
                userId = uid,
                displayName = user.displayName.orEmpty().ifBlank { user.email.orEmpty().substringBefore('@').ifBlank { "PDA User" } },
                email = user.email.orEmpty(),
                photoUrl = user.photoUrl?.toString()
            )
            if (snapshot.exists()) {
                docRef.update(profile.toUpdateMap()).await()
            } else {
                docRef.set(profile.toCreateMap()).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    fun observeNotes(): Flow<List<CloudNote>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/notes"
        emitAll(
            db.collection("users").document(uid).collection("notes")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(CloudNote::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.pinned }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeTasks(): Flow<List<CloudTask>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/tasks"
        emitAll(
            db.collection("users").document(uid).collection("tasks")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(CloudTask::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedBy { it.completed }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun addNote(title: String, content: String, category: String = "General", pinned: Boolean = false): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/notes"
        return try {
            val uid = requireUserId()
            val cleanTitle = title.trim()
            require(cleanTitle.isNotEmpty()) { "Note title cannot be empty." }
            val docRef = db.collection("users").document(uid).collection("notes").document()
            docPath = docRef.path
            val note = CloudNote(
                userId = uid,
                title = cleanTitle.take(200),
                content = content.take(20_000),
                category = category.trim().take(60).ifBlank { "General" },
                pinned = pinned,
                archived = false
            )
            docRef.set(note.toCreateMap()).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun toggleNotePinned(note: CloudNote): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/notes/${note.id}"
        return try {
            val uid = requireUserId()
            require(note.id.isNotBlank()) { "Note ID must not be blank." }
            val docRef = db.collection("users").document(uid).collection("notes").document(note.id)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "pinned" to !note.pinned,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteNote(noteId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/notes/$noteId"
        return try {
            val uid = requireUserId()
            require(noteId.isNotBlank()) { "Note ID must not be blank." }
            val docRef = db.collection("users").document(uid).collection("notes").document(noteId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun addTask(
        title: String,
        description: String = "",
        priority: String = "MEDIUM",
        category: String = "Personal",
        dueDateEpochDay: Long? = null
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tasks"
        return try {
            val uid = requireUserId()
            val cleanTitle = title.trim()
            require(cleanTitle.isNotEmpty()) { "Task title cannot be empty." }
            val docRef = db.collection("users").document(uid).collection("tasks").document()
            docPath = docRef.path
            val task = CloudTask(
                userId = uid,
                title = cleanTitle.take(200),
                description = description.take(4_000),
                priority = priority,
                category = category.trim().take(60).ifBlank { "Personal" },
                completed = false,
                dueDateEpochDay = dueDateEpochDay
            )
            docRef.set(task.toCreateMap()).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun toggleTaskCompleted(task: CloudTask): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tasks/${task.id}"
        return try {
            val uid = requireUserId()
            require(task.id.isNotBlank()) { "Task ID must not be blank." }
            val docRef = db.collection("users").document(uid).collection("tasks").document(task.id)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "completed" to !task.completed,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteTask(taskId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tasks/$taskId"
        return try {
            val uid = requireUserId()
            require(taskId.isNotBlank()) { "Task ID must not be blank." }
            val docRef = db.collection("users").document(uid).collection("tasks").document(taskId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun pushLocalRecordsToCloud(): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            val localNotes = productivityRepository.notes.first()
            val localTasks = productivityRepository.tasks.first()

            val notesRef = db.collection("users").document(uid).collection("notes")
            val tasksRef = db.collection("users").document(uid).collection("tasks")
            var pushedNotes = 0
            var pushedTasks = 0

            for (note in localNotes) {
                val docId = "local_note_${note.id}"
                docPath = "users/$uid/notes/$docId"
                val ref = notesRef.document(docId)
                val existing = ref.get().await()
                val title = note.title.trim().take(200).ifBlank { "Untitled Note" }
                val content = note.content.take(20_000)
                val category = note.category.trim().take(60).ifBlank { "General" }
                if (existing.exists()) {
                    ref.update(
                        mapOf(
                            "title" to title,
                            "content" to content,
                            "category" to category,
                            "pinned" to note.isPinned,
                            "archived" to note.isArchived,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                } else {
                    val cloudNote = CloudNote(
                        userId = uid,
                        title = title,
                        content = content,
                        category = category,
                        pinned = note.isPinned,
                        archived = note.isArchived
                    )
                    ref.set(cloudNote.toCreateMap()).await()
                }
                pushedNotes++
            }

            for (task in localTasks) {
                val docId = "local_task_${task.id}"
                docPath = "users/$uid/tasks/$docId"
                val ref = tasksRef.document(docId)
                val existing = ref.get().await()
                val title = task.title.trim().take(200).ifBlank { "Untitled Task" }
                val desc = task.description.take(4_000)
                val priority = if (task.priority in CloudTask.ALLOWED_PRIORITIES) task.priority else "MEDIUM"
                val category = task.category.trim().take(60).ifBlank { "Personal" }
                if (existing.exists()) {
                    val updateMap = mutableMapOf<String, Any>(
                        "title" to title,
                        "description" to desc,
                        "priority" to priority,
                        "category" to category,
                        "completed" to task.isCompleted,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    if (task.dueDateEpochDay != null) {
                        updateMap["dueDateEpochDay"] = task.dueDateEpochDay
                    }
                    ref.update(updateMap).await()
                } else {
                    val cloudTask = CloudTask(
                        userId = uid,
                        title = title,
                        description = desc,
                        priority = priority,
                        category = category,
                        completed = task.isCompleted,
                        dueDateEpochDay = task.dueDateEpochDay
                    )
                    ref.set(cloudTask.toCreateMap()).await()
                }
                pushedTasks++
            }

            Result.success("Synced $pushedNotes note(s) and $pushedTasks task(s) to Cloud Firestore.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun pullCloudRecordsToLocal(): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            docPath = "users/$uid/notes"
            val cloudNotes = db.collection("users").document(uid).collection("notes")
                .get().await()
                .toObjects(CloudNote::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            docPath = "users/$uid/tasks"
            val cloudTasks = db.collection("users").document(uid).collection("tasks")
                .get().await()
                .toObjects(CloudTask::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)

            val existingNotes = productivityRepository.notes.first()
            val existingTasks = productivityRepository.tasks.first()

            val existingNoteKeys = existingNotes.map { "${it.title.trim().lowercase()}|${it.content.trim()}" }.toMutableSet()
            val existingTaskKeys = existingTasks.map { "${it.title.trim().lowercase()}|${it.description.trim()}" }.toMutableSet()

            var importedNotes = 0
            for (cn in cloudNotes) {
                val key = "${cn.title.trim().lowercase()}|${cn.content.trim()}"
                if (existingNoteKeys.add(key)) {
                    productivityRepository.saveNote(
                        NoteEntity(
                            title = cn.title,
                            content = cn.content,
                            category = cn.category,
                            isPinned = cn.pinned,
                            isArchived = cn.archived
                        )
                    )
                    importedNotes++
                }
            }

            var importedTasks = 0
            for (ct in cloudTasks) {
                val key = "${ct.title.trim().lowercase()}|${ct.description.trim()}"
                if (existingTaskKeys.add(key)) {
                    productivityRepository.saveTask(
                        TaskEntity(
                            title = ct.title,
                            description = ct.description,
                            priority = if (ct.priority in CloudTask.ALLOWED_PRIORITIES) ct.priority else "MEDIUM",
                            category = ct.category,
                            isCompleted = ct.completed,
                            dueDateEpochDay = ct.dueDateEpochDay
                        )
                    )
                    importedTasks++
                }
            }

            Result.success("Imported $importedNotes new note(s) and $importedTasks new task(s) to this device.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, docPath)
            Result.failure(e)
        }
    }
}
