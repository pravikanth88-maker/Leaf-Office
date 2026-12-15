package org.leafoffice.core.model

/** The kinds of file the app distinguishes. */
enum class FileKind(val label: String) {
    Pdf("PDF"),
    Document("DOC"),
    Spreadsheet("XLS"),
    Presentation("PPT"),
    Text("TXT"),
    Other("FILE"),
}

/** A file the user has opened: where it is, what it is, and a short description. */
data class DocumentRef(
    val uri: String,
    val name: String,
    val kind: FileKind,
    val detail: String,
    val readingMode: Boolean = false,
    val folder: String = "",
    /**
     * A private copy of a file another app shared for one use only. It can't be saved back to the
     * source, so Save always asks where to put a copy.
     */
    val readOnlyCopy: Boolean = false,
)

/** A book (EPUB or PDF) saved in the user's Library catalogue with an extracted cover thumbnail. */
data class LibraryBook(
    val doc: DocumentRef,
    val coverPath: String? = null,
    val readingMode: Boolean = true,
    val author: String = "",
    val series: String = "",
)

/** A curated group or series of books (e.g. a folder import or user-created shelf). */
data class BookCollection(
    val id: String,
    val name: String,
    val author: String = "",
    val bookUris: List<String> = emptyList(),
)
