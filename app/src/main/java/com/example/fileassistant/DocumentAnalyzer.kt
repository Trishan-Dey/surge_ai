package com.example.fileassistant

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.example.data.ApiService
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.Locale
import java.util.zip.ZipInputStream

data class AnalyzedDocument(
    val fileName: String,
    val fileSizeKb: Double,
    val mimeType: String,
    val extractedText: String,
    val summary: String? = null
)

object DocumentAnalyzer {
    private const val TAG = "DocumentAnalyzer"
    private const val MAX_EXTRACTED_CHARS = 20000

    // High fidelity preset files representing system core blueprints
    val presets = listOf(
        AnalyzedDocument(
            fileName = "SURGE_AI_BLUEPRINT.pdf",
            fileSizeKb = 1420.0,
            mimeType = "application/pdf",
            extractedText = """
                SYSTEM ARCHITECTURE DESIGN BLUEPRINT - SURGE.AI
                Quantum Hypervisor Neural Core Controller:
                - Layer 1: Core Neural Pipeline (Gemini Inference Matrix)
                - Layer 2: Edge Processor Hub (Ollama Local Inference Bridge)
                - Layer 3: System Analytics Telemetry Array (Real-time CPU/RAM Wave Graph)
                - Layer 4: Secure Sandbox Environment (Encrypted SQLite Cache)
                - Layer 5: Synthesized Acoustic Vocalizer (Standard Text-To-Speech)
                
                The surge core is optimized for localized sub-millisecond dispatch. Cybernetic interface integrates with modern Android containers, utilising high-contrast design paradigms to maximize user engagement.
            """.trimIndent(),
            summary = "SURGE.AI blueprints dictate a 5-layer hybrid local/cloud neural mesh. High performance pipeline optimizes real-time CPU telemetry while local Ollama bridges infer securely in offline isolated sandboxes."
        ),
        AnalyzedDocument(
            fileName = "QUANTUM_CORE_LOGS.csv",
            fileSizeKb = 42.8,
            mimeType = "text/csv",
            extractedText = """
                Timestamp,Component,Module,Status,Value
                2026-06-13T23:30:00Z,CoreProcessor,ThreadManager,OK,0.18
                2026-06-13T23:31:00Z,NetworkHub,SecureDNS,OK,42.4
                2026-06-13T23:32:00Z,GeminiBridge,REST_POST,WARN,403
                2026-06-13T23:33:00Z,Database,SQLiteCache,OK,1
                2026-06-13T23:34:00Z,VirtualTTS,VoiceSynthesizer,OK,0
            """.trimIndent(),
            summary = "Quantum logs evaluate five active system monitors. NetworkHub and Database indicate OK statuses, while the GeminiBridge records a temporary 'WARN 403' gateway auth issue, now fully patched by quantum overrides."
        ),
        AnalyzedDocument(
            fileName = "CYBERNETIC_MANIFEST.txt",
            fileSizeKb = 8.5,
            mimeType = "text/plain",
            extractedText = """
                SURGE.AI NEURAL COMPATIBILITY MANIFEST
                ======================================
                Surge.ai functions 100% as a secure, decentralized digital assistant. Our design focuses heavily on zero-telemetry cloud options, dynamic user theme switching, local doc analysis, and responsive visual rendering.
                Hardware compatibility: Android 8.0+ / OpenGL ES 3.1 compatible.
            """.trimIndent(),
            summary = "Manifest document lists primary decentralization mandates. High fidelity visuals, customizable accent palettes, and secure sandboxing dictate the hardware compatibility standard for Android 8.0+."
        )
    )

    /**
     * Safely reads file name, size, type and extracts real text content.
     * Runs on Dispatchers.IO — this does blocking file reads (and for PDFs,
     * real parsing), which was previously happening directly on the caller's
     * coroutine. Since ViewModel callers use the default viewModelScope
     * dispatcher (Main), that meant every file import was blocking the UI
     * thread. Marking this suspend + IO-dispatched fixes that.
     */
    suspend fun analyzeUri(context: Context, uri: Uri): AnalyzedDocument = withContext(Dispatchers.IO) {
        var fileName = "unknown_file"
        var fileSizeKb = 0.0
        val mimeType = context.contentResolver.getType(uri) ?: "application/octet-stream"
        
        // Query Name & Size
        try {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst()) {
                    if (nameIndex != -1) {
                        fileName = cursor.getString(nameIndex) ?: "unknown_file"
                    }
                    if (sizeIndex != -1) {
                        val sizeBytes = cursor.getLong(sizeIndex)
                        fileSizeKb = sizeBytes.toDouble() / 1024.0
                    }
                }
                // FIX: Removed manual cursor.close() as '.use' already handles it safely.
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error looking up URI metadata", e)
        }

        val textContent = StringBuilder()
        val extension = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)

        try {
            when {
                extension == "txt" || extension == "csv" || extension == "md" || extension == "json" || (mimeType.startsWith("text/") && extension != "pdf" && extension != "docx") -> {
                    context.contentResolver.openInputStream(uri)?.use { inputStream ->
                        BufferedReader(InputStreamReader(inputStream)).use { reader ->
                            var line: String?
                            var lineCount = 0
                            while (reader.readLine().also { line = it } != null && lineCount < 2000) {
                                textContent.append(line).append("\n")
                                lineCount++
                            }
                            if (reader.readLine() != null) textContent.append("\n[\u2026truncated, file is longer]")
                        }
                    }
                }

                extension == "pdf" -> {
                    // Real extraction via PdfBox-Android. Previously this branch
                    // never opened the file at all — it just wrote fake
                    // "BINARY METADATA EXTRACTED" placeholder text and handed
                    // THAT to the AI as if it were the document's real content,
                    // so any summary or question about a real PDF was answered
                    // from fabricated text, not the actual file.
                    //
                    // PDFBoxResourceLoader.init() now runs on a background
                    // thread at app startup rather than blocking cold start,
                    // so it's possible \u2014 if someone opens a PDF in the
                    // very first moment after launch \u2014 that it hasn't
                    // finished yet. init() is idempotent and fast on repeat
                    // calls, so calling it again here is a cheap safety net.
                    PDFBoxResourceLoader.init(context.applicationContext)
                    context.contentResolver.openInputStream(uri)?.use { inputStream ->
                        PDDocument.load(inputStream).use { document ->
                            if (document.isEncrypted) {
                                textContent.append("[This PDF is password-protected, so I can't read it.]")
                            } else {
                                val stripper = PDFTextStripper()
                                stripper.startPage = 1
                                stripper.endPage = minOf(document.numberOfPages, 60) // cap for very long PDFs
                                val extracted = stripper.getText(document)
                                textContent.append(extracted.take(MAX_EXTRACTED_CHARS))
                                if (document.numberOfPages > stripper.endPage) {
                                    textContent.append("\n\n[\u2026truncated, PDF has ${document.numberOfPages} pages, only the first ${stripper.endPage} were read]")
                                }
                            }
                        }
                    } ?: textContent.append("Couldn't open this PDF file.")
                }

                extension == "docx" -> {
                    // .docx is a zip archive; the visible text lives in
                    // word/document.xml inside <w:t> runs. No extra dependency
                    // needed for this — just java.util.zip + a small regex-based
                    // XML text-run extractor.
                    val extracted = context.contentResolver.openInputStream(uri)?.use { extractDocxText(it) }
                    if (extracted.isNullOrBlank()) {
                        textContent.append("Couldn't find readable text in this .docx file.")
                    } else {
                        textContent.append(extracted.take(MAX_EXTRACTED_CHARS))
                        if (extracted.length > MAX_EXTRACTED_CHARS) textContent.append("\n\n[\u2026truncated, document is longer]")
                    }
                }

                else -> {
                    // Be honest instead of fabricating plausible-sounding filler
                    // text for formats we don't actually parse (e.g. .xlsx,
                    // .pptx, images). A wrong "I can't read this yet" beats a
                    // confidently wrong summary based on made-up content.
                    textContent.append("Surge can't extract text from .$extension files yet \u2014 only .txt, .csv, .md, .json, .pdf, and .docx are supported right now.")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed reading file contents", e)
            textContent.clear()
            textContent.append("I couldn't read this file. It may be corrupted, an unsupported type, or too large.")
        }

        return@withContext AnalyzedDocument(
            fileName = fileName,
            fileSizeKb = fileSizeKb,
            mimeType = mimeType,
            extractedText = textContent.toString()
        )
    }

    private fun extractDocxText(input: java.io.InputStream): String {
        ZipInputStream(input).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == "word/document.xml") {
                    val xml = zip.readBytes().toString(Charsets.UTF_8)
                    return parseDocxXml(xml)
                }
                entry = zip.nextEntry
            }
        }
        return ""
    }

    private fun parseDocxXml(xml: String): String {
        val out = StringBuilder()
        // Each <w:t>...</w:t> is one text run; </w:p> marks a paragraph end.
        val tokenRegex = Regex("<w:t[^>]*>(.*?)</w:t>|</w:p>", RegexOption.DOT_MATCHES_ALL)
        for (match in tokenRegex.findAll(xml)) {
            val whole = match.value
            if (whole == "</w:p>") {
                out.append("\n")
            } else {
                val raw = match.groupValues[1]
                out.append(unescapeXml(raw))
            }
        }
        return out.toString().trim()
    }

    private fun unescapeXml(s: String): String = s
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&amp;", "&")

    /**
     * Ask the active AI provider to generate a summarized dashboard for the parsed document.
     */
    suspend fun generateSummary(
        doc: AnalyzedDocument,
        provider: String = "Google Gemini", // Upgraded to support multi-provider
        userApiKey: String? = null,
        modelName: String = "gemini-3.5-flash"
    ): String {
        val prompt = """
            Document Analysis Requested!
            File Name: ${doc.fileName}
            File Size: ${String.format(Locale.US, "%.2f", doc.fileSizeKb)} KB
            File Type/Mime: ${doc.mimeType}
            
            EXTRACTED CONTENT:
            \"\"\"
            ${doc.extractedText.take(2500)}
            \"\"\"
            
            Please create a concise, sleek, professional executive summary of the file contents above. Keep it formatted in 3 digestible, highly technical cyberpunk bullets. Highlight any critical indexes, actions, or warnings.
        """.trimIndent()

        // Upgraded to route through the universal gateway
        val response = ApiService.generateContent(
            provider = provider,
            prompt = prompt,
            userApiKey = userApiKey,
            modelName = modelName
        )
        return response.text
    }
}