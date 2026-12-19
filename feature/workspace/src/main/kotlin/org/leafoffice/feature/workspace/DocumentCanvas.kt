package org.leafoffice.feature.workspace

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.leafoffice.core.designsystem.component.FileKindBadge
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind
import org.leafoffice.feature.workspace.comic.ComicViewer
import org.leafoffice.feature.workspace.doc.WordViewer
import org.leafoffice.feature.workspace.epub.EpubViewer
import org.leafoffice.feature.workspace.pdf.BookPdfReader
import org.leafoffice.feature.workspace.pdf.PdfViewer
import org.leafoffice.feature.workspace.sheet.SheetViewer
import org.leafoffice.feature.workspace.text.TextViewer

/** One document on its "desk": the viewer for its kind, or an honest note when there is none. */
@Composable
internal fun DocumentView(window: DocWindow, ui: WorkspaceUi, modifier: Modifier = Modifier) {
    if (window.doc.name.endsWith(".epub", ignoreCase = true)) {
        EpubViewer(window, ui, modifier)
        return
    }
    if (window.doc.name.endsWith(".cbr", ignoreCase = true) || window.doc.name.endsWith(".cbz", ignoreCase = true)) {
        ComicViewer(window, modifier)
        return
    }
    when (window.doc.kind) {
        FileKind.Pdf ->
            if (window.doc.readingMode) BookPdfReader(window, ui, modifier) else PdfViewer(window, ui, modifier)
        FileKind.Text -> TextViewer(window, ui, modifier)
        FileKind.Spreadsheet -> SheetViewer(window, ui, modifier)
        FileKind.Document -> WordViewer(window, ui, modifier)
        else -> UnsupportedFile(window.doc, modifier)
    }
}

/** A file Leaf Office can't show yet (slides, for one): say so and offer another app. */
@Composable
private fun UnsupportedFile(doc: DocumentRef, modifier: Modifier) {
    val context = LocalContext.current
    var noApp by remember(doc.uri) { mutableStateOf(false) }
    Column(
        modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(LeafSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        FileKindBadge(doc.kind, size = 56.dp)
        Spacer(Modifier.height(LeafSpacing.l))
        Text(doc.name, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(LeafSpacing.s))
        Text(
            if (doc.kind == FileKind.Presentation) {
                "Leaf Office can't show presentations yet."
            } else {
                "Leaf Office can't show this kind of file."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 380.dp),
        )
        Spacer(Modifier.height(LeafSpacing.l))
        FilledTonalButton(onClick = {
            val ext = doc.name.substringAfterLast('.', "").lowercase()
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(Uri.parse(doc.uri), mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                context.startActivity(Intent.createChooser(intent, "Open with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: ActivityNotFoundException) {
                noApp = true
            }
        }) {
            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null)
            Spacer(Modifier.width(LeafSpacing.s))
            Text("Open with another app")
        }
        if (noApp) {
            Spacer(Modifier.height(LeafSpacing.s))
            Text(
                "No other app on this device can open it.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
