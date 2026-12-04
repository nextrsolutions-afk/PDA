package com.example.core.sharing

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.core.ai.ChatAttachmentCodec
import com.example.data.local.entity.ChatMessageEntity
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

enum class ExportFormat(
    val label: String,
    val extension: String,
    val mimeType: String
) {
    TXT("Plain Text (.txt)", "txt", "text/plain"),
    MARKDOWN("Markdown (.md)", "md", "text/markdown"),
    PDF("PDF Document (.pdf)", "pdf", "application/pdf")
}

object ConversationExporter {

    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN = 42f
    private const val CONTENT_WIDTH = PAGE_WIDTH - (MARGIN * 2f)

    fun formatAsPlainText(
        title: String,
        messages: List<ChatMessageEntity>
    ): String = buildString {
        val cleanTitle = title.ifBlank { "PDA Conversation" }
        appendLine(cleanTitle)
        appendLine("Exported: ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date())}")
        appendLine("Messages: ${messages.size}")
        appendLine("=".repeat(44))
        appendLine()
        messages.forEach { msg ->
            val roleLabel = when (msg.role) {
                "USER" -> "You"
                "ASSISTANT" -> "PDA"
                else -> "System"
            }
            val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(Date(msg.timestampMillis))
            appendLine("[$roleLabel • $time]")
            val attachments = ChatAttachmentCodec.decode(msg.attachmentsJson)
            if (attachments.isNotEmpty()) {
                appendLine("Attachments: ${attachments.joinToString { "${it.title} (${it.type.name.lowercase()})" }}")
            }
            appendLine(msg.content.trim())
            if (msg.providerMeta.isNotBlank()) {
                appendLine("Provider: ${msg.providerMeta}")
            }
            appendLine()
        }
    }.trim()

    fun formatAsMarkdown(
        title: String,
        messages: List<ChatMessageEntity>
    ): String = buildString {
        val cleanTitle = title.ifBlank { "PDA Conversation" }
        appendLine("# $cleanTitle")
        appendLine()
        appendLine("*Exported from PDA on ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date())}*")
        appendLine()
        appendLine("---")
        appendLine()
        messages.forEach { msg ->
            val roleLabel = when (msg.role) {
                "USER" -> "### You"
                "ASSISTANT" -> "### PDA Assistant"
                else -> "### System"
            }
            val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(Date(msg.timestampMillis))
            appendLine("$roleLabel ($time)")
            val attachments = ChatAttachmentCodec.decode(msg.attachmentsJson)
            if (attachments.isNotEmpty()) {
                appendLine("> Attachments: ${attachments.joinToString { "`${it.title}`" }}")
                appendLine()
            }
            appendLine(msg.content.trim())
            if (msg.providerMeta.isNotBlank()) {
                appendLine()
                appendLine("*Model: ${msg.providerMeta}*")
            }
            appendLine()
        }
    }.trim()

    fun exportToCacheFile(
        context: Context,
        title: String,
        messages: List<ChatMessageEntity>,
        format: ExportFormat
    ): Result<Pair<File, Uri>> = runCatching {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        pruneOldExports(exportDir)

        val safeStem = title
            .replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .trim('_')
            .take(36)
            .ifBlank { "pda_chat" }
        val file = File(exportDir, "${safeStem}_${System.currentTimeMillis()}.${format.extension}")

        when (format) {
            ExportFormat.TXT -> file.writeText(formatAsPlainText(title, messages))
            ExportFormat.MARKDOWN -> file.writeText(formatAsMarkdown(title, messages))
            ExportFormat.PDF -> writePdf(file, title, messages)
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        file to uri
    }

    private fun writePdf(
        outputFile: File,
        title: String,
        messages: List<ChatMessageEntity>
    ) {
        val nativeWorked = runCatching {
            writeNativePdf(outputFile, title, messages)
            outputFile.exists() && outputFile.length() > 100L
        }.getOrDefault(false)
        if (!nativeWorked) {
            writeFallbackPdf14(outputFile, title, messages)
        }
    }

    private fun writeNativePdf(
        outputFile: File,
        title: String,
        messages: List<ChatMessageEntity>
    ) {
        val doc = PdfDocument()
        try {
            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(18, 28, 45)
                textSize = 16f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(90, 102, 120)
                textSize = 9.5f
            }
            val rolePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(0, 96, 132)
                textSize = 11f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(32, 36, 42)
                textSize = 10.5f
            }
            val dividerPaint = Paint().apply {
                color = Color.rgb(210, 218, 226)
                strokeWidth = 1f
            }

            var pageNumber = 1
            var page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
            var canvas = page.canvas
            var y = MARGIN + 8f

            fun newPage() {
                doc.finishPage(page)
                pageNumber++
                page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
                canvas = page.canvas
                y = MARGIN + 8f
            }

            fun ensureSpace(neededHeight: Float) {
                if (y + neededHeight > PAGE_HEIGHT - MARGIN) {
                    newPage()
                }
            }

            val cleanTitle = title.ifBlank { "PDA Conversation" }
            wrapLines(cleanTitle, titlePaint, CONTENT_WIDTH).forEach { line ->
                ensureSpace(22f)
                canvas.drawText(line, MARGIN, y, titlePaint)
                y += 20f
            }
            val subtitle = "Exported ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date())} • ${messages.size} message(s)"
            canvas.drawText(subtitle, MARGIN, y, metaPaint)
            y += 12f
            canvas.drawLine(MARGIN, y, PAGE_WIDTH - MARGIN, y, dividerPaint)
            y += 18f

            messages.forEach { msg ->
                val roleLabel = when (msg.role) {
                    "USER" -> "You"
                    "ASSISTANT" -> "PDA Assistant"
                    else -> "System"
                }
                val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                    .format(Date(msg.timestampMillis))
                ensureSpace(28f)
                canvas.drawText("$roleLabel • $time", MARGIN, y, rolePaint)
                y += 15f

                val attachments = ChatAttachmentCodec.decode(msg.attachmentsJson)
                if (attachments.isNotEmpty()) {
                    val attLine = "Attachments: ${attachments.joinToString { it.title }}"
                    wrapLines(attLine, metaPaint, CONTENT_WIDTH).forEach { line ->
                        ensureSpace(14f)
                        canvas.drawText(line, MARGIN, y, metaPaint)
                        y += 13f
                    }
                }

                msg.content.trim().split('\n').forEach { rawPara ->
                    val wrapped = wrapLines(rawPara, bodyPaint, CONTENT_WIDTH)
                    if (wrapped.isEmpty()) {
                        y += 10f
                    } else {
                        wrapped.forEach { line ->
                            ensureSpace(15f)
                            canvas.drawText(line, MARGIN, y, bodyPaint)
                            y += 14.5f
                        }
                    }
                }

                if (msg.providerMeta.isNotBlank()) {
                    ensureSpace(14f)
                    canvas.drawText(msg.providerMeta, MARGIN, y, metaPaint)
                    y += 13f
                }

                y += 8f
                ensureSpace(10f)
                canvas.drawLine(MARGIN, y, PAGE_WIDTH - MARGIN, y, dividerPaint)
                y += 14f
            }

            doc.finishPage(page)
            outputFile.outputStream().use { out ->
                doc.writeTo(out)
            }
        } finally {
            doc.close()
        }
    }

    private fun writeFallbackPdf14(
        outputFile: File,
        title: String,
        messages: List<ChatMessageEntity>
    ) {
        val allLines = mutableListOf<String>()
        val cleanTitle = title.ifBlank { "PDA Conversation" }
        allLines += cleanTitle
        allLines += "Exported: ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date())} (${messages.size} messages)"
        allLines += "------------------------------------------------------------"
        messages.forEach { msg ->
            val roleLabel = when (msg.role) {
                "USER" -> "You"
                "ASSISTANT" -> "PDA Assistant"
                else -> "System"
            }
            val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(Date(msg.timestampMillis))
            allLines += "[$roleLabel - $time]"
            msg.content.trim().split('\n').forEach { para ->
                para.chunked(84).ifEmpty { listOf("") }.forEach { chunk ->
                    allLines += chunk
                }
            }
            if (msg.providerMeta.isNotBlank()) {
                allLines += "Provider: ${msg.providerMeta}"
            }
            allLines += ""
        }

        val linesPerPage = 46
        val pagedLines = allLines.chunked(linesPerPage).ifEmpty { listOf(listOf(cleanTitle)) }

        fun escapePdfText(input: String): String = input
            .replace("\\", "\\\\")
            .replace("(", "\\(")
            .replace(")", "\\)")
            .map { ch -> if (ch.code in 32..126) ch else '?' }
            .joinToString("")

        val objects = mutableListOf<String>()
        val pageCount = pagedLines.size
        // Object 1: Catalog, Object 2: Pages, Object 3: Font
        val pageObjectIds = (0 until pageCount).map { 4 + it * 2 }
        objects += "<< /Type /Catalog /Pages 2 0 R >>"
        objects += "<< /Type /Pages /Kids [${pageObjectIds.joinToString(" ") { "$it 0 R" }}] /Count $pageCount >>"
        objects += "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"

        pagedLines.forEachIndexed { idx, pageLines ->
            val pageObjId = 4 + idx * 2
            val contentObjId = pageObjId + 1
            objects += "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $PAGE_WIDTH $PAGE_HEIGHT] /Resources << /Font << /F1 3 0 R >> >> /Contents $contentObjId 0 R >>"
            val streamBody = buildString {
                appendLine("BT")
                appendLine("/F1 10.5 Tf")
                var yPos = PAGE_HEIGHT - 54
                pageLines.forEach { line ->
                    appendLine("1 0 0 1 42 $yPos Tm (${escapePdfText(line)}) Tj")
                    yPos -= 15
                }
                append("ET")
            }
            objects += "<< /Length ${streamBody.toByteArray(Charsets.US_ASCII).size} >>\nstream\n$streamBody\nendstream"
        }

        val pdfText = buildString {
            append("%PDF-1.4\n")
            val offsets = mutableListOf<Int>()
            objects.forEachIndexed { index, body ->
                offsets += length
                append("${index + 1} 0 obj\n$body\nendobj\n")
            }
            val xrefStart = length
            append("xref\n0 ${objects.size + 1}\n")
            append("0000000000 65535 f \n")
            offsets.forEach { offset ->
                append(String.format(Locale.US, "%010d 00000 n \n", offset))
            }
            append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xrefStart\n%%EOF\n")
        }
        outputFile.writeBytes(pdfText.toByteArray(Charsets.US_ASCII))
    }

    private fun wrapLines(text: String, paint: Paint, maxWidth: Float): List<String> {
        if (text.isBlank()) return emptyList()
        val lines = mutableListOf<String>()
        val words = text.split(Regex("\\s+"))
        var current = StringBuilder()
        for (word in words) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) <= maxWidth) {
                current = StringBuilder(candidate)
            } else {
                if (current.isNotEmpty()) {
                    lines.add(current.toString())
                    current = StringBuilder()
                }
                if (paint.measureText(word) <= maxWidth) {
                    current.append(word)
                } else {
                    // Break very long tokens (e.g., URLs) cleanly
                    var chunk = StringBuilder()
                    for (ch in word) {
                        if (paint.measureText("$chunk$ch") <= maxWidth) {
                            chunk.append(ch)
                        } else {
                            if (chunk.isNotEmpty()) lines.add(chunk.toString())
                            chunk = StringBuilder().append(ch)
                        }
                    }
                    if (chunk.isNotEmpty()) current.append(chunk)
                }
            }
        }
        if (current.isNotEmpty()) lines.add(current.toString())
        return lines
    }

    private fun pruneOldExports(dir: File) {
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        dir.listFiles()?.forEach { f ->
            if (f.lastModified() < cutoff) f.delete()
        }
    }
}
