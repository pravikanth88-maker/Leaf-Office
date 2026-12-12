package org.leafoffice.core.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind

enum class ThemeMode { System, Light, Dark }

/**
 * Everything Leaf Office remembers, kept on the device in one small private file. No account,
 * no sync, no network. A handful of values and a short list don't need a database.
 *
 * Values are read once at startup and exposed as [StateFlow]s; writes are applied in memory at
 * once and saved in the background.
 */
class LeafData private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("leaf", Context.MODE_PRIVATE)

    private val _theme = MutableStateFlow(
        prefs.getString(KEY_THEME, null)?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.System,
    )
    val theme: StateFlow<ThemeMode> = _theme.asStateFlow()

    private val _nightPages = MutableStateFlow(prefs.getBoolean(KEY_NIGHT_PAGES, false))

    /** Reader mode: PDF pages shown light-on-dark. */
    val nightPages: StateFlow<Boolean> = _nightPages.asStateFlow()

    private val _recents = MutableStateFlow(readRecents())
    val recents: StateFlow<List<DocumentRef>> = _recents.asStateFlow()

    fun setTheme(mode: ThemeMode) {
        _theme.value = mode
        prefs.edit().putString(KEY_THEME, mode.name).apply()
    }

    fun setNightPages(on: Boolean) {
        _nightPages.value = on
        prefs.edit().putBoolean(KEY_NIGHT_PAGES, on).apply()
    }

    /** Puts [doc] at the top of the recent list. */
    fun addRecent(doc: DocumentRef) = updateRecents { list ->
        (listOf(doc) + list.filterNot { it.uri == doc.uri }).take(MAX_RECENTS)
    }

    fun removeRecent(uri: String) = updateRecents { list -> list.filterNot { it.uri == uri } }

    private fun updateRecents(change: (List<DocumentRef>) -> List<DocumentRef>) {
        _recents.update(change)
        val json = JSONArray()
        _recents.value.forEach { doc ->
            json.put(
                JSONObject()
                    .put("uri", doc.uri)
                    .put("name", doc.name)
                    .put("kind", doc.kind.name)
                    .put("detail", doc.detail),
            )
        }
        prefs.edit().putString(KEY_RECENTS, json.toString()).apply()
    }

    private fun readRecents(): List<DocumentRef> {
        val raw = prefs.getString(KEY_RECENTS, null) ?: return emptyList()
        return runCatching {
            val json = JSONArray(raw)
            List(json.length()) { i ->
                val o = json.getJSONObject(i)
                DocumentRef(
                    uri = o.getString("uri"),
                    name = o.getString("name"),
                    kind = runCatching { FileKind.valueOf(o.getString("kind")) }.getOrDefault(FileKind.Other),
                    detail = o.optString("detail"),
                )
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val KEY_THEME = "theme"
        private const val KEY_NIGHT_PAGES = "night_pages"
        private const val KEY_RECENTS = "recents"
        private const val MAX_RECENTS = 30

        @Volatile
        private var instance: LeafData? = null

        fun get(context: Context): LeafData =
            instance ?: synchronized(this) { instance ?: LeafData(context).also { instance = it } }
    }
}
