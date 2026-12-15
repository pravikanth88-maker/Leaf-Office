package org.leafoffice.core.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import org.leafoffice.core.model.BookCollection
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind
import org.leafoffice.core.model.LibraryBook
import org.leafoffice.core.model.MotionSettings

enum class ThemeMode { System, Light, Dark }
enum class AppPalette { Leaf, Ocean, Sunset, Slate }
enum class TextSize(val scale: Float) { Small(0.9f), Default(1f), Large(1.15f) }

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

    private val _sepiaPages = MutableStateFlow(prefs.getBoolean(KEY_SEPIA_PAGES, false))

    /** Reading mode paper: warm sepia instead of white (when night pages are off). */
    val sepiaPages: StateFlow<Boolean> = _sepiaPages.asStateFlow()

    private val _readerFontScale = MutableStateFlow(prefs.getFloat(KEY_READER_FONT, 1f))

    /** Book text size in reading mode, 1 = default. */
    val readerFontScale: StateFlow<Float> = _readerFontScale.asStateFlow()

    private val _palette = MutableStateFlow(
        prefs.getString(KEY_PALETTE, null)?.let { runCatching { AppPalette.valueOf(it) }.getOrNull() } ?: AppPalette.Leaf,
    )
    val palette: StateFlow<AppPalette> = _palette.asStateFlow()

    private val _textSize = MutableStateFlow(
        prefs.getString(KEY_TEXT_SIZE, null)?.let { runCatching { TextSize.valueOf(it) }.getOrNull() } ?: TextSize.Default,
    )
    val textSize: StateFlow<TextSize> = _textSize.asStateFlow()

    private val _recents = MutableStateFlow(readRecents())
    val recents: StateFlow<List<DocumentRef>> = _recents.asStateFlow()

    private val _library = MutableStateFlow(readLibrary())
    val library: StateFlow<List<LibraryBook>> = _library.asStateFlow()

    private val _collections = MutableStateFlow(readCollections())
    val collections: StateFlow<List<BookCollection>> = _collections.asStateFlow()

    private val _linkedFolders = MutableStateFlow(readLinkedFolders())
    val linkedFolders: StateFlow<List<String>> = _linkedFolders.asStateFlow()

    private val _folderPickerHintShown = MutableStateFlow(prefs.getBoolean(KEY_FOLDER_HINT_SHOWN, false))
    val folderPickerHintShown: StateFlow<Boolean> = _folderPickerHintShown.asStateFlow()

    private val _allFilesPromptDismissedAt = MutableStateFlow(prefs.getLong(KEY_ALL_FILES_DISMISSED_AT, 0L))
    val allFilesPromptDismissedAt: StateFlow<Long> = _allFilesPromptDismissedAt.asStateFlow()

    private val _defaultPdfTipShown = MutableStateFlow(prefs.getBoolean(KEY_DEFAULT_PDF_TIP_SHOWN, false))
    val defaultPdfTipShown: StateFlow<Boolean> = _defaultPdfTipShown.asStateFlow()

    private val _motion = MutableStateFlow(readMotion())

    /** Animation speed and the window effects chosen in Settings. */
    val motion: StateFlow<MotionSettings> = _motion.asStateFlow()

    fun setMotion(settings: MotionSettings) {
        _motion.value = settings
        prefs.edit()
            .putString(KEY_ANIM_SPEED, settings.speed.name)
            .putString(KEY_CLOSE_EFFECT, settings.close.name)
            .putString(KEY_MINIMIZE_EFFECT, settings.minimize.name)
            .putString(KEY_TAB_EFFECT, settings.tab.name)
            .putBoolean(KEY_WOBBLY, settings.wobbly)
            .apply()
    }

    private fun readMotion(): MotionSettings {
        val d = MotionSettings()
        return MotionSettings(
            speed = enumOr(KEY_ANIM_SPEED, d.speed),
            close = enumOr(KEY_CLOSE_EFFECT, d.close),
            minimize = enumOr(KEY_MINIMIZE_EFFECT, d.minimize),
            tab = enumOr(KEY_TAB_EFFECT, d.tab),
            wobbly = prefs.getBoolean(KEY_WOBBLY, d.wobbly),
        )
    }

    private inline fun <reified E : Enum<E>> enumOr(key: String, fallback: E): E =
        prefs.getString(key, null)?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: fallback

    fun setTheme(mode: ThemeMode) {
        _theme.value = mode
        prefs.edit().putString(KEY_THEME, mode.name).apply()
    }

    fun setNightPages(on: Boolean) {
        _nightPages.value = on
        prefs.edit().putBoolean(KEY_NIGHT_PAGES, on).apply()
    }

    fun setSepiaPages(on: Boolean) {
        _sepiaPages.value = on
        prefs.edit().putBoolean(KEY_SEPIA_PAGES, on).apply()
    }

    fun setReaderFontScale(scale: Float) {
        val s = scale.coerceIn(0.7f, 2f)
        _readerFontScale.value = s
        prefs.edit().putFloat(KEY_READER_FONT, s).apply()
    }

    fun setPalette(palette: AppPalette) {
        _palette.value = palette
        prefs.edit().putString(KEY_PALETTE, palette.name).apply()
    }

    fun setTextSize(size: TextSize) {
        _textSize.value = size
        prefs.edit().putString(KEY_TEXT_SIZE, size.name).apply()
    }

    /** Puts [doc] at the top of the recent list. */
    fun addRecent(doc: DocumentRef) = updateRecents { list ->
        (listOf(doc) + list.filterNot { it.uri == doc.uri }).take(MAX_RECENTS)
    }

    fun removeRecent(uri: String) = updateRecents { list -> list.filterNot { it.uri == uri } }

    fun moveRecent(fromIndex: Int, toIndex: Int) = updateRecents { list ->
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) {
            list
        } else {
            list.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
        }
    }

    fun clearRecents(): List<DocumentRef> {
        val old = _recents.value
        updateRecents { emptyList() }
        return old
    }

    fun restoreRecents(list: List<DocumentRef>) {
        updateRecents { list.take(MAX_RECENTS) }
    }

    fun addLibraryBook(book: LibraryBook) = updateLibrary { list ->
        listOf(book) + list.filterNot { it.doc.uri == book.doc.uri }
    }

    fun removeLibraryBook(uri: String) {
        updateLibrary { list -> list.filterNot { it.doc.uri == uri } }
        updateCollections { cols -> cols.map { it.copy(bookUris = it.bookUris.filterNot { u -> u == uri }) } }
    }

    fun updateBookMetadata(uri: String, title: String, author: String, readingMode: Boolean) = updateLibrary { list ->
        list.map { book ->
            if (book.doc.uri == uri) {
                val updatedDoc = book.doc.copy(name = title.ifBlank { book.doc.name }, readingMode = readingMode)
                book.copy(doc = updatedDoc, author = author, readingMode = readingMode)
            } else book
        }
    }

    fun moveLibraryBook(fromIndex: Int, toIndex: Int) = updateLibrary { list ->
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) {
            list
        } else {
            list.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
        }
    }

    fun sortLibrary(comparator: Comparator<LibraryBook>) = updateLibrary { it.sortedWith(comparator) }

    fun saveCollection(collection: BookCollection) = updateCollections { list ->
        listOf(collection) + list.filterNot { it.id == collection.id }
    }

    fun addBookToCollection(collectionId: String, uri: String) = updateCollections { list ->
        list.map { col ->
            if (col.id == collectionId && uri !in col.bookUris) col.copy(bookUris = col.bookUris + uri) else col
        }
    }

    fun removeBookFromCollection(collectionId: String, uri: String) = updateCollections { list ->
        list.map { col ->
            if (col.id == collectionId) col.copy(bookUris = col.bookUris.filterNot { it == uri }) else col
        }
    }

    fun addLinkedFolder(uri: String) {
        val next = (_linkedFolders.value + uri).distinct()
        _linkedFolders.value = next
        prefs.edit().putString(KEY_LINKED_FOLDERS, JSONArray(next).toString()).apply()
    }

    fun removeLinkedFolder(uri: String) {
        val next = _linkedFolders.value.filterNot { it == uri }
        _linkedFolders.value = next
        prefs.edit().putString(KEY_LINKED_FOLDERS, JSONArray(next).toString()).apply()
    }

    fun markFolderPickerHintShown() {
        _folderPickerHintShown.value = true
        prefs.edit().putBoolean(KEY_FOLDER_HINT_SHOWN, true).apply()
    }

    fun dismissAllFilesPrompt(nowMs: Long = System.currentTimeMillis()) {
        _allFilesPromptDismissedAt.value = nowMs
        prefs.edit().putLong(KEY_ALL_FILES_DISMISSED_AT, nowMs).apply()
    }

    fun recordPickerPdfOpen(): Int {
        val next = prefs.getInt(KEY_PDF_PICKER_OPENS, 0) + 1
        prefs.edit().putInt(KEY_PDF_PICKER_OPENS, next).apply()
        return next
    }

    fun markDefaultPdfTipShown() {
        _defaultPdfTipShown.value = true
        prefs.edit().putBoolean(KEY_DEFAULT_PDF_TIP_SHOWN, true).apply()
    }

    private fun readLinkedFolders(): List<String> {
        val raw = prefs.getString(KEY_LINKED_FOLDERS, null)
        if (!raw.isNullOrBlank()) {
            return runCatching {
                val arr = JSONArray(raw)
                List(arr.length()) { arr.getString(it) }.filter { it.isNotBlank() }
            }.getOrDefault(emptyList())
        }
        val legacy = prefs.getString(KEY_DOWNLOADS_TREE, null)
        if (!legacy.isNullOrBlank()) {
            val migrated = listOf(legacy)
            prefs.edit()
                .putString(KEY_LINKED_FOLDERS, JSONArray(migrated).toString())
                .remove(KEY_DOWNLOADS_TREE)
                .apply()
            return migrated
        }
        return emptyList()
    }

    fun deleteCollection(collectionId: String) = updateCollections { list ->
        list.filterNot { it.id == collectionId }
    }

    private fun updateCollections(change: (List<BookCollection>) -> List<BookCollection>) {
        _collections.update(change)
        val json = JSONArray()
        _collections.value.forEach { col ->
            json.put(
                JSONObject()
                    .put("id", col.id)
                    .put("name", col.name)
                    .put("author", col.author)
                    .put("bookUris", JSONArray(col.bookUris)),
            )
        }
        prefs.edit().putString(KEY_COLLECTIONS, json.toString()).apply()
    }

    private fun readCollections(): List<BookCollection> {
        val raw = prefs.getString(KEY_COLLECTIONS, null) ?: return emptyList()
        return runCatching {
            val json = JSONArray(raw)
            List(json.length()) { i ->
                val o = json.getJSONObject(i)
                val urisArr = o.optJSONArray("bookUris")
                val uris = if (urisArr != null) List(urisArr.length()) { idx -> urisArr.getString(idx) } else emptyList()
                BookCollection(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    author = o.optString("author"),
                    bookUris = uris,
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun updateLibrary(change: (List<LibraryBook>) -> List<LibraryBook>) {
        _library.update(change)
        val json = JSONArray()
        _library.value.forEach { book ->
            json.put(
                JSONObject()
                    .put("uri", book.doc.uri)
                    .put("name", book.doc.name)
                    .put("kind", book.doc.kind.name)
                    .put("detail", book.doc.detail)
                    .put("coverPath", book.coverPath ?: "")
                    .put("readingMode", book.readingMode)
                    .put("author", book.author)
                    .put("series", book.series),
            )
        }
        prefs.edit().putString(KEY_LIBRARY, json.toString()).apply()
    }

    private fun readLibrary(): List<LibraryBook> {
        val raw = prefs.getString(KEY_LIBRARY, null) ?: return emptyList()
        return runCatching {
            val json = JSONArray(raw)
            List(json.length()) { i ->
                val o = json.getJSONObject(i)
                val readingMode = o.optBoolean("readingMode", true)
                LibraryBook(
                    doc = DocumentRef(
                        uri = o.getString("uri"),
                        name = o.getString("name"),
                        kind = runCatching { FileKind.valueOf(o.getString("kind")) }.getOrDefault(FileKind.Other),
                        detail = o.optString("detail"),
                        readingMode = readingMode,
                    ),
                    coverPath = o.optString("coverPath").takeIf { it.isNotEmpty() },
                    readingMode = readingMode,
                    author = o.optString("author"),
                    series = o.optString("series"),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun updateRecents(change: (List<DocumentRef>) -> List<DocumentRef>) {
        _recents.update(change)
        val json = JSONArray()
        _recents.value.forEach { doc ->
            json.put(
                JSONObject()
                    .put("uri", doc.uri)
                    .put("name", doc.name)
                    .put("kind", doc.kind.name)
                    .put("detail", doc.detail)
                    .put("folder", doc.folder)
                    .put("readOnlyCopy", doc.readOnlyCopy),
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
                    folder = o.optString("folder"),
                    readOnlyCopy = o.optBoolean("readOnlyCopy", false) ||
                        // Entries saved before the flag existed.
                        o.optString("detail").startsWith("Read-only copy"),
                )
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val KEY_THEME = "theme"
        private const val KEY_NIGHT_PAGES = "night_pages"
        private const val KEY_SEPIA_PAGES = "sepia_pages"
        private const val KEY_READER_FONT = "reader_font_scale"
        private const val KEY_PALETTE = "palette"
        private const val KEY_TEXT_SIZE = "text_size"
        private const val KEY_RECENTS = "recents"
        private const val KEY_LIBRARY = "library"
        private const val KEY_COLLECTIONS = "collections"
        private const val KEY_DOWNLOADS_TREE = "downloads_tree"
        private const val KEY_LINKED_FOLDERS = "linked_folders"
        private const val KEY_FOLDER_HINT_SHOWN = "folder_hint_shown"
        private const val KEY_ALL_FILES_DISMISSED_AT = "all_files_dismissed_at"
        private const val KEY_PDF_PICKER_OPENS = "pdf_picker_opens"
        private const val KEY_DEFAULT_PDF_TIP_SHOWN = "default_pdf_tip_shown"
        private const val KEY_ANIM_SPEED = "anim_speed"
        private const val KEY_CLOSE_EFFECT = "close_effect"
        private const val KEY_MINIMIZE_EFFECT = "minimize_effect"
        private const val KEY_TAB_EFFECT = "tab_effect"
        private const val KEY_WOBBLY = "wobbly"
        private const val MAX_RECENTS = 30

        @Volatile
        private var instance: LeafData? = null

        fun get(context: Context): LeafData =
            instance ?: synchronized(this) { instance ?: LeafData(context).also { instance = it } }
    }
}
