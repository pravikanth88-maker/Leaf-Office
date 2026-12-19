package org.leafoffice.core.ai

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Manages local `.litertlm` model files in app-private storage (`filesDir/models/`).
 * Supports SAF import with zero `INTERNET` permission and remembers the active model.
 */
class ModelManager(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val modelsDir: File = File(context.filesDir, "models").also { it.mkdirs() }

    fun fileFor(spec: ModelSpec): File = File(modelsDir, spec.fileName)

    fun isInstalled(spec: ModelSpec): Boolean = fileFor(spec).let { it.isFile && it.length() > MIN_MODEL_BYTES }

    fun installedModels(): List<ModelSpec> = ModelCatalog.models.filter(::isInstalled)

    fun activeModel(): ModelSpec? {
        val saved = ModelCatalog.byId(prefs.getString(KEY_ACTIVE_MODEL, null))
        if (saved != null && isInstalled(saved)) return saved
        return installedModels().firstOrNull()
    }

    fun setActiveModel(spec: ModelSpec) {
        prefs.edit().putString(KEY_ACTIVE_MODEL, spec.id).apply()
    }

    fun deleteModel(spec: ModelSpec): Boolean {
        val ok = fileFor(spec).delete()
        if (prefs.getString(KEY_ACTIVE_MODEL, null) == spec.id) {
            prefs.edit().remove(KEY_ACTIVE_MODEL).apply()
        }
        return ok
    }

    /** Total storage used by installed models, in MB. */
    fun usedStorageMb(): Long =
        (modelsDir.listFiles()?.sumOf { it.length() } ?: 0L) / (1024L * 1024L)

    /**
     * Copies a user-selected `.litertlm` file from [uri] into app-private storage for [spec].
     * Calls [onProgress] with 0f..1f when the source reports a size.
     */
    suspend fun importModel(
        spec: ModelSpec,
        uri: Uri,
        onProgress: (Float) -> Unit = {},
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val target = fileFor(spec)
            val tmp = File(modelsDir, "${spec.fileName}.part")
            val total = runCatching {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            }.getOrDefault(-1L)

            val input = context.contentResolver.openInputStream(uri)
                ?: error("Could not open the selected file.")
            input.use { src ->
                tmp.outputStream().use { dst ->
                    val buf = ByteArray(256 * 1024)
                    var copied = 0L
                    while (true) {
                        val n = src.read(buf)
                        if (n <= 0) break
                        dst.write(buf, 0, n)
                        copied += n
                        if (total > 0) onProgress((copied.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            check(tmp.length() > MIN_MODEL_BYTES) { "The selected file is too small to be a language model." }
            if (target.exists()) target.delete()
            check(tmp.renameTo(target)) { "Could not save the imported model." }
            setActiveModel(spec)
            onProgress(1f)
            target
        }
    }

    companion object {
        private const val PREFS_NAME = "leaf_ai"
        private const val KEY_ACTIVE_MODEL = "active_model_id"
        private const val MIN_MODEL_BYTES = 10L * 1024L * 1024L // 10 MB sanity floor
    }
}
