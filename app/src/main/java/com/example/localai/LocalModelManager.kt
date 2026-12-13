package com.example.localai

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Model storage + import for Surge Local AI.
 *
 * Convention (mirrors proven offline-LLM practice, reimplemented for Surge):
 * - models live in filesDir/models/ as .gguf files
 * - SAF import copies via .part then validates GGUF magic + size before rename
 * - no auto-download of huge models without explicit user consent
 *
 * Native inference (llama.cpp JNI, Apache-2.0/MIT recipe) is intentionally
 * NOT bundled yet: the submodule, NDK/Vulkan build (~30 min) and arm64-only
 * packaging must land as a separate `:local-llm` module. Until then this
 * manager tracks models and [LocalLlmProvider] stays unavailable, so the UI
 * can already show install/active state honestly.
 */
class LocalModelManager(private val appContext: Context) {

    private val modelsDir = File(appContext.filesDir, "models").apply { mkdirs() }

    private val _models = MutableStateFlow<List<LocalModelInfo>>(emptyList())
    val models: StateFlow<List<LocalModelInfo>> = _models.asStateFlow()

    private val _state = MutableStateFlow(LocalModelState.IDLE)
    val state: StateFlow<LocalModelState> = _state.asStateFlow()

    var activeModelId: String? = null
        private set

    suspend fun refresh() = withContext(Dispatchers.IO) {
        val files = modelsDir.listFiles()?.filter { it.extension.lowercase() == "gguf" }.orEmpty()
        _models.value = files.map {
            LocalModelInfo(
                id = it.nameWithoutExtension,
                name = it.name,
                sizeBytes = it.length(),
                installed = true,
                active = it.nameWithoutExtension == activeModelId,
                path = it.absolutePath
            )
        }
        if (_models.value.isEmpty()) _state.value = LocalModelState.NOT_INSTALLED
    }

    /** Import a .gguf via the system file picker. Returns the model id or null. */
    suspend fun importModel(uri: Uri): String? = withContext(Dispatchers.IO) {
        val name = uri.lastPathSegment?.substringAfterLast('/')?.take(120)
            ?: "model-${System.currentTimeMillis()}.gguf"
        val safeName = name.replace(Regex("[^A-Za-z0-9._-]"), "_").let {
            if (it.lowercase().endsWith(".gguf")) it else "$it.gguf"
        }
        val tmp = File(modelsDir, "$safeName.part")
        val dest = File(modelsDir, safeName)
        try {
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            } ?: return@withContext null
            if (tmp.length() < 1024) { tmp.delete(); return@withContext null }
            // GGUF magic check: first 4 bytes must be "GGUF".
            val magic = ByteArray(4)
            tmp.inputStream().use { it.read(magic) }
            if (String(magic) != "GGUF") { tmp.delete(); return@withContext null }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) { tmp.delete(); return@withContext null }
            refresh()
            dest.nameWithoutExtension
        } catch (_: Exception) {
            tmp.delete()
            null
        }
    }

    suspend fun setActive(id: String) = withContext(Dispatchers.IO) {
        activeModelId = id
        refresh()
        _state.value = LocalModelState.READY
    }

    suspend fun delete(id: String): Boolean = withContext(Dispatchers.IO) {
        val target = File(modelsDir, "$id.gguf")
        val ok = if (target.exists()) target.delete() else false
        if (activeModelId == id) activeModelId = null
        refresh()
        ok
    }

    fun activeModelFile(): File? =
        activeModelId?.let { File(modelsDir, "$it.gguf").takeIf { f -> f.exists() } }
}
