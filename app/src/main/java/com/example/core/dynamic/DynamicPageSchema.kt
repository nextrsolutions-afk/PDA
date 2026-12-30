package com.example.core.dynamic

import kotlinx.serialization.Serializable
import java.time.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

enum class DynamicFieldType(val label: String) {
    TEXT("Short Text"),
    NUMBER("Number"),
    DATE("Date"),
    CHECKBOX("Checkbox"),
    SELECT("Choice"),
    NOTE("Long Note")
}

@Serializable
data class DynamicFieldSchema(
    val key: String,
    val label: String,
    val type: DynamicFieldType = DynamicFieldType.TEXT,
    val required: Boolean = false,
    val options: List<String> = emptyList(),
    val defaultValue: String = ""
)

@Serializable
data class DynamicPageSchemaDefinition(
    val fields: List<DynamicFieldSchema>,
    val listDisplayFieldKey: String = fields.firstOrNull()?.key ?: "",
    val enableSearch: Boolean = true,
    val enableStatusFilter: Boolean = true
)

/**
 * Safe declarative dynamic page schema parser, validator, and record serializer (Level A).
 * Executes zero dynamic code; all pages render via Compose using validated field descriptors.
 */
object DynamicPageSchemaEngine {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encodeSchema(schema: DynamicPageSchemaDefinition): String = json.encodeToString(schema)

    fun decodeSchema(schemaJson: String): DynamicPageSchemaDefinition? =
        runCatching { json.decodeFromString<DynamicPageSchemaDefinition>(schemaJson) }.getOrNull()

    fun generateSlug(title: String): String {
        val base = title.trim().lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .ifBlank { "custom_page" }
        return base.take(40)
    }

    /**
     * Parses shorthand syntax like "Name:TEXT|Amount:NUMBER|Due:DATE|Done:CHECKBOX"
     * for conversational page creation.
     */
    fun parseShorthandFields(raw: String): List<DynamicFieldSchema> {
        val parts = raw.split("|", ",").map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) {
            return listOf(
                DynamicFieldSchema(key = "title", label = "Title", type = DynamicFieldType.TEXT, required = true),
                DynamicFieldSchema(key = "notes", label = "Notes", type = DynamicFieldType.NOTE),
                DynamicFieldSchema(key = "completed", label = "Completed", type = DynamicFieldType.CHECKBOX)
            )
        }
        return parts.mapIndexed { index, part ->
            val pieces = part.split(":").map { it.trim() }
            val label = pieces.first().ifBlank { "Field ${index + 1}" }
            val type = pieces.getOrNull(1)?.uppercase()?.let { token ->
                runCatching { DynamicFieldType.valueOf(token) }.getOrNull()
            } ?: DynamicFieldType.TEXT
            val options = pieces.getOrNull(2)
                ?.split("/")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?: if (type == DynamicFieldType.SELECT) listOf("Low", "Medium", "High") else emptyList()
            val key = generateSlug(label).ifBlank { "field_$index" }
            DynamicFieldSchema(
                key = key,
                label = label,
                type = type,
                required = index == 0,
                options = options
            )
        }
    }

    fun validateSchema(schema: DynamicPageSchemaDefinition): Result<DynamicPageSchemaDefinition> {
        if (schema.fields.isEmpty()) {
            return Result.failure(IllegalArgumentException("Dynamic page must define at least one field."))
        }
        val keys = mutableSetOf<String>()
        for (field in schema.fields) {
            val cleanKey = field.key.trim()
            if (cleanKey.isBlank() || !Regex("^[a-z0-9_]{1,40}$").matches(cleanKey)) {
                return Result.failure(
                    IllegalArgumentException("Invalid field key '${field.key}'. Use lowercase letters, digits, or underscores.")
                )
            }
            if (!keys.add(cleanKey)) {
                return Result.failure(IllegalArgumentException("Duplicate field key '$cleanKey'."))
            }
            if (field.label.isBlank()) {
                return Result.failure(IllegalArgumentException("Field '$cleanKey' must have a display label."))
            }
            if (field.type == DynamicFieldType.SELECT && field.options.isEmpty()) {
                return Result.failure(IllegalArgumentException("Choice field '${field.label}' requires options."))
            }
        }
        return Result.success(schema)
    }

    fun validateAndEncodeRecord(
        schema: DynamicPageSchemaDefinition,
        values: Map<String, String>
    ): Result<String> {
        val sanitized = linkedMapOf<String, JsonPrimitive>()
        for (field in schema.fields) {
            val rawVal = (values[field.key] ?: field.defaultValue).trim()
            if (field.required && rawVal.isEmpty()) {
                return Result.failure(IllegalArgumentException("${field.label} is required."))
            }
            if (rawVal.isNotEmpty()) {
                when (field.type) {
                    DynamicFieldType.NUMBER -> {
                        if (rawVal.toDoubleOrNull() == null) {
                            return Result.failure(IllegalArgumentException("${field.label} must be a valid number."))
                        }
                    }
                    DynamicFieldType.CHECKBOX -> {
                        val b = rawVal.lowercase()
                        if (b != "true" && b != "false") {
                            return Result.failure(IllegalArgumentException("${field.label} must be true or false."))
                        }
                    }
                    DynamicFieldType.SELECT -> {
                        if (field.options.isNotEmpty() && rawVal !in field.options) {
                            return Result.failure(IllegalArgumentException("${field.label} must be one of: ${field.options.joinToString()}"))
                        }
                    }
                    DynamicFieldType.DATE -> {
                        val validDate = runCatching { LocalDate.parse(rawVal) }.isSuccess
                        if (!validDate) {
                            return Result.failure(
                                IllegalArgumentException("${field.label} must use a valid date in YYYY-MM-DD format.")
                            )
                        }
                    }
                    DynamicFieldType.TEXT, DynamicFieldType.NOTE -> Unit
                }
            }
            sanitized[field.key] = JsonPrimitive(rawVal)
        }
        return Result.success(JsonObject(sanitized).toString())
    }

    fun decodeRecordValues(dataJson: String): Map<String, String> = runCatching {
        val obj = json.parseToJsonElement(dataJson).jsonObject
        obj.entries.associate { (k, v) -> k to (v.jsonPrimitive.contentOrNull ?: v.toString()) }
    }.getOrDefault(emptyMap())
}
