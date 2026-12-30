package com.example.core.firebase

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class CloudUserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String = "",
    val photoUrl: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = buildMap {
        put("userId", userId)
        put("displayName", displayName.trim().take(100).ifBlank { "PDA User" })
        put("email", email.trim().take(254))
        photoUrl?.trim()?.take(500)?.takeIf { it.isNotEmpty() }?.let { put("photoUrl", it) }
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }

    fun toUpdateMap(): Map<String, Any> = buildMap {
        put("displayName", displayName.trim().take(100).ifBlank { "PDA User" })
        put("email", email.trim().take(254))
        photoUrl?.trim()?.take(500)?.takeIf { it.isNotEmpty() }?.let { put("photoUrl", it) }
        put("updatedAt", FieldValue.serverTimestamp())
    }
}

@Keep
@IgnoreExtraProperties
data class CloudNote(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val content: String = "",
    val category: String = "General",
    val pinned: Boolean = false,
    val archived: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = buildMap {
        put("userId", userId)
        put("title", title.trim().take(200).ifBlank { "Untitled Note" })
        put("content", content.take(20_000))
        put("category", category.trim().take(60).ifBlank { "General" })
        put("pinned", pinned)
        put("archived", archived)
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }
}

@Keep
@IgnoreExtraProperties
data class CloudTask(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val description: String = "",
    val priority: String = "MEDIUM",
    val category: String = "Personal",
    val completed: Boolean = false,
    val dueDateEpochDay: Long? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = buildMap {
        val safePriority = if (priority in ALLOWED_PRIORITIES) priority else "MEDIUM"
        put("userId", userId)
        put("title", title.trim().take(200).ifBlank { "Untitled Task" })
        put("description", description.take(4_000))
        put("priority", safePriority)
        put("category", category.trim().take(60).ifBlank { "Personal" })
        put("completed", completed)
        dueDateEpochDay?.let { put("dueDateEpochDay", it) }
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }

    companion object {
        val ALLOWED_PRIORITIES = setOf("LOW", "MEDIUM", "HIGH", "URGENT")
    }
}
