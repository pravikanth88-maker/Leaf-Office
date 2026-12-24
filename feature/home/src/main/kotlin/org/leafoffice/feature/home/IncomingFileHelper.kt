package org.leafoffice.feature.home

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import org.leafoffice.core.engine.ffi.DocumentKind

/** Pure URI extraction from Android VIEW / SEND / SEND_MULTIPLE intent fields. */
fun extractIncomingUriStrings(
    action: String?,
    dataUri: String?,
    streamUri: String?,
    streamUris: List<String>,
    clipUris: List<String>,
    ownPackage: String = "",
): List<String> {
    val raw = when (action) {
        Intent.ACTION_VIEW -> listOfNotNull(dataUri)
        Intent.ACTION_SEND -> listOfNotNull(streamUri).ifEmpty { clipUris.take(1) }
        Intent.ACTION_SEND_MULTIPLE -> streamUris.ifEmpty { clipUris }
        else -> emptyList()
    }
    return raw.map { it.trim() }.filter { it.isNotEmpty() && isAcceptableIncoming(it, ownPackage) }.distinct()
}

/**
 * Links from other apps must be `content://` URIs owned by someone else. A `file://` link (which
 * no Android 7+ app can legitimately send) or one on our own provider could point Leaf Office at
 * its own private files, which it would then open and save over with its own permissions.
 */
internal fun isAcceptableIncoming(uri: String, ownPackage: String): Boolean {
    val schemeEnd = uri.indexOf(':')
    if (schemeEnd <= 0) return false
    if (!uri.substring(0, schemeEnd).equals("content", ignoreCase = true)) return false
    val authority = uri.substring(schemeEnd + 1).removePrefix("//").substringBefore('/').substringAfterLast('@')
    if (authority.isEmpty()) return false
    if (ownPackage.isNotEmpty() && (authority == ownPackage || authority.startsWith("$ownPackage."))) return false
    return true
}

fun extractIncomingUris(intent: Intent?, ownPackage: String): List<Uri> {
    if (intent == null) return emptyList()
    val streamUri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.toString()
    val streamUris = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        ?.mapNotNull { it?.toString() }
        .orEmpty()
    val clipUris = buildList {
        val clip = intent.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.toString()?.let(::add)
            }
        }
    }
    return extractIncomingUriStrings(
        action = intent.action,
        dataUri = intent.data?.toString(),
        streamUri = streamUri,
        streamUris = streamUris,
        clipUris = clipUris,
        ownPackage = ownPackage,
    ).map(Uri::parse)
}

internal sealed interface IncomingFormatVerdict {
    data class Supported(val label: String, val isEpub: Boolean = false) : IncomingFormatVerdict
    data class Unsupported(val message: String) : IncomingFormatVerdict
}

/** Comics are plain ZIP or RAR archives, so only the name tells them apart from other archives. */
internal fun isComicName(name: String?): Boolean =
    name != null && (name.endsWith(".cbz", ignoreCase = true) || name.endsWith(".cbr", ignoreCase = true))

internal fun classifyIncomingDocument(
    kind: DocumentKind,
    engineDetail: String,
    fileName: String?,
): IncomingFormatVerdict {
    if (fileName?.endsWith(".epub", ignoreCase = true) == true) {
        return IncomingFormatVerdict.Supported(label = "EPUB book", isEpub = true)
    }
    if (isComicName(fileName)) return IncomingFormatVerdict.Supported(label = "Comic book")
    return when (kind) {
        DocumentKind.LEGACY_DOC -> IncomingFormatVerdict.Unsupported(
            "Old .doc files aren't supported yet. Re-save as .docx to open.",
        )
        DocumentKind.LEGACY_XLS -> IncomingFormatVerdict.Unsupported(
            "Old .xls files aren't supported yet. Re-save as .xlsx or .csv to open.",
        )
        DocumentKind.LEGACY_PPT -> IncomingFormatVerdict.Unsupported(
            "Old .ppt files aren't supported yet.",
        )
        DocumentKind.UNKNOWN -> IncomingFormatVerdict.Unsupported(
            "This file format isn't supported by Leaf Office.",
        )
        else -> IncomingFormatVerdict.Supported(label = engineDetail)
    }
}

internal fun sanitizeIncomingFileName(raw: String?): String {
    val base = raw?.substringAfterLast('/')?.substringAfterLast('\\')?.trim().orEmpty()
    val cleaned = base.replace(Regex("[^A-Za-z0-9._-]"), "_")
    return cleaned.ifBlank { "document" }
}
