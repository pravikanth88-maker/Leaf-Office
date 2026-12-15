package org.leafoffice.feature.home

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import org.leafoffice.core.designsystem.theme.LeafSpacing
import java.io.File

enum class DefaultHandlerState {
    WeAreDefault,
    NoDefault,
    OtherApp,
}

data class DefaultAppStatus(
    val label: String,
    val mimeType: String,
    val state: DefaultHandlerState,
    val otherAppName: String?,
    val otherAppPackage: String?,
)

internal fun classifyResolveResult(
    ourPackage: String,
    resolvedPackage: String?,
    resolvedClassName: String?,
    resolvedLabel: String?,
): Pair<DefaultHandlerState, String?> {
    if (resolvedPackage.isNullOrBlank() ||
        resolvedPackage == "android" ||
        resolvedClassName?.contains("ResolverActivity", ignoreCase = true) == true
    ) {
        return DefaultHandlerState.NoDefault to null
    }
    if (resolvedPackage == ourPackage) {
        return DefaultHandlerState.WeAreDefault to null
    }
    return DefaultHandlerState.OtherApp to (resolvedLabel?.takeIf { it.isNotBlank() } ?: resolvedPackage)
}

fun detectDefaultHandlers(context: Context): List<DefaultAppStatus> {
    val pm = context.packageManager
    val sampleUri = ensureSamplePdfUri(context)
    val targets = listOf(
        "PDF" to "application/pdf",
        "Word" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "Excel" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    )
    return targets.map { (label, mime) ->
        val intent = Intent(Intent.ACTION_VIEW).apply {
            if (mime == "application/pdf" && sampleUri != null) {
                setDataAndType(sampleUri, mime)
            } else {
                type = mime
            }
        }
        val info = try {
            pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        } catch (_: Exception) {
            null
        }
        val pkg = info?.activityInfo?.packageName
        val cls = info?.activityInfo?.name
        val appLabel = try {
            info?.loadLabel(pm)?.toString()
        } catch (_: Exception) {
            null
        }
        val (state, otherName) = classifyResolveResult(context.packageName, pkg, cls, appLabel)
        DefaultAppStatus(
            label = label,
            mimeType = mime,
            state = state,
            otherAppName = otherName,
            otherAppPackage = if (state == DefaultHandlerState.OtherApp) pkg else null,
        )
    }
}

private fun ensureSamplePdfUri(context: Context): Uri? = try {
    val dir = File(context.cacheDir, "sample").apply { mkdirs() }
    val outFile = File(dir, "Leaf-Office-Sample.pdf")
    if (!outFile.exists() || outFile.length() == 0L) {
        context.assets.open("sample.pdf").use { input ->
            outFile.outputStream().use { output -> input.copyTo(output) }
        }
    }
    FileProvider.getUriForFile(context, "${context.packageName}.files", outFile)
} catch (_: Exception) {
    null
}

fun openSamplePdfWithSystemChooser(context: Context) {
    val uri = ensureSamplePdfUri(context) ?: return
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "application/pdf")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(intent)
    } catch (_: Exception) {
    }
}

fun openAppSettings(context: Context, packageName: String) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:$packageName"),
    )
    try {
        context.startActivity(intent)
    } catch (_: Exception) {
    }
}

@Composable
fun DefaultAppHelpSection(
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val statuses = remember { detectDefaultHandlers(context) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(LeafSpacing.m)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Open files with Leaf Office",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                if (onDismiss != null) {
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                    }
                }
            }
            Spacer(Modifier.height(LeafSpacing.xs))
            statuses.forEachIndexed { index, status ->
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = LeafSpacing.s),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    )
                }
                DefaultAppStatusRow(
                    status = status,
                    onTryItNow = { openSamplePdfWithSystemChooser(context) },
                    onOpenOtherSettings = { pkg -> openAppSettings(context, pkg) },
                )
            }
        }
    }
}

@Composable
private fun DefaultAppStatusRow(
    status: DefaultAppStatus,
    onTryItNow: () -> Unit,
    onOpenOtherSettings: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LeafSpacing.s),
        ) {
            Text(
                status.label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            when (status.state) {
                DefaultHandlerState.WeAreDefault -> {
                    Icon(
                        Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        if (status.label == "PDF") "Leaf Office opens your PDFs."
                        else "Leaf Office opens your ${status.label} files.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                DefaultHandlerState.NoDefault -> {
                    Text(
                        "No default set",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DefaultHandlerState.OtherApp -> {
                    Text(
                        "Default: ${status.otherAppName ?: "Another app"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        when (status.state) {
            DefaultHandlerState.WeAreDefault -> Unit
            DefaultHandlerState.NoDefault -> {
                Spacer(Modifier.height(4.dp))
                Text(
                    "Next time you open ${if (status.label.first().uppercaseChar() in "AEIOU") "an" else "a"} ${status.label} file " +
                        "from Files, Gmail or WhatsApp, choose Leaf Office and tap Always.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (status.label == "PDF") {
                    Spacer(Modifier.height(LeafSpacing.xs))
                    FilledTonalButton(onClick = onTryItNow) {
                        Text("Try it now")
                    }
                }
            }
            DefaultHandlerState.OtherApp -> {
                val appName = status.otherAppName ?: "that app"
                Spacer(Modifier.height(4.dp))
                Text(
                    "To switch: open Settings → Apps → $appName → Set as default → Clear defaults, then open a ${status.label} and choose Leaf Office → Always.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                status.otherAppPackage?.let { pkg ->
                    Spacer(Modifier.height(LeafSpacing.xs))
                    OutlinedButton(onClick = { onOpenOtherSettings(pkg) }) {
                        Text("Open $appName settings")
                    }
                }
            }
        }
    }
}
