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
)
