package com.example.core.ai

import android.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
enum class AttachmentType {
    IMAGE,
    DOCUMENT
}

@Serializable
data class ChatAttachment(
    val id: String,
    val title: String,
    val type: AttachmentType,
    val mimeType: String,
    val sizeBytes: Long = 0L,
    val pageCount: Int = 1,
    val extractedText: String = "",
    val previewUri: String = "",
    val isScannedPdfFallback: Boolean = false,
    @Transient val imageBase64: String = "",
    @Transient val renderedPdfImagesBase64: List<String> = emptyList()
) {
    fun resolveImageBase64List(): List<String> {
        if (imageBase64.isNotBlank()) return listOf(imageBase64)
        if (renderedPdfImagesBase64.isNotEmpty()) return renderedPdfImagesBase64
        if (type == AttachmentType.IMAGE && previewUri.startsWith("file://")) {
            val file = File(previewUri.removePrefix("file://"))
            if (file.exists() && file.length() in 1L..5_000_000L) {
                return try {
                    listOf(Base64.encodeToString(file.readBytes(), Base64.NO_WRAP))
                } catch (_: OutOfMemoryError) {
                    emptyList()
                } catch (_: Exception) {
                    emptyList()
                }
            }
        }
        return emptyList()
    }
}

object ChatAttachmentCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(attachments: List<ChatAttachment>): String {
        if (attachments.isEmpty()) return "[]"
        // Keep persisted metadata compact (avoid dumping giant doc text into chat_messages row)
        val compact = attachments.map {
            it.copy(
                extractedText = it.extractedText.take(600)
            )
        }
        return json.encodeToString(compact)
    }

    fun decode(rawJson: String): List<ChatAttachment> {
        if (rawJson.isBlank() || rawJson.trim() == "[]") return emptyList()
        return runCatching {
            json.decodeFromString<List<ChatAttachment>>(rawJson)
        }.getOrDefault(emptyList())
    }
}
