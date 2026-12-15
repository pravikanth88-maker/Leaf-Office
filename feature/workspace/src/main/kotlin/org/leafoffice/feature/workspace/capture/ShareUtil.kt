package org.leafoffice.feature.workspace.capture

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

private const val ONE_DAY_MS = 24L * 60 * 60 * 1000

fun cleanupSharedCache(context: Context) {
    val dir = File(context.cacheDir, "shared")
    if (!dir.exists()) return
    val cutoff = System.currentTimeMillis() - ONE_DAY_MS
    dir.listFiles()?.forEach { f ->
        if (f.isFile && f.lastModified() < cutoff) {
            f.delete()
        }
    }
}

internal fun saveBitmapToSharedCache(context: Context, bitmap: Bitmap): Uri {
    val dir = File(context.cacheDir, "shared").apply { mkdirs() }
    val file = File(dir, "capture_${System.currentTimeMillis()}.png")
    file.outputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
    }
    return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}

internal fun copyCaptureToClipboard(context: Context, bitmap: Bitmap) {
    val uri = saveBitmapToSharedCache(context, bitmap)
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newUri(context.contentResolver, "Leaf Capture", uri))
}

internal fun shareCaptureBitmap(context: Context, bitmap: Bitmap) {
    val uri = saveBitmapToSharedCache(context, bitmap)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(Intent.createChooser(send, "Share capture"))
    } catch (_: Exception) {
    }
}
