package org.leafoffice.feature.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import org.leafoffice.core.ai.AiRuntimeHolder
import org.leafoffice.core.ai.DeviceCapability
import org.leafoffice.core.ai.GenerationEvent
import org.leafoffice.core.ai.ModelCatalog
import org.leafoffice.core.ai.ModelManager
import org.leafoffice.core.ai.ModelSpec
import org.leafoffice.core.engine.AiCache
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.leafoffice.core.data.AppPalette
import org.leafoffice.core.data.LeafData
import org.leafoffice.core.data.TextSize
import org.leafoffice.core.data.ThemeMode
import org.leafoffice.core.designsystem.effect.closeEffect
import org.leafoffice.core.designsystem.effect.durationMillis
import org.leafoffice.core.designsystem.effect.windowTransition
import org.leafoffice.core.designsystem.theme.LeafMotion
import org.leafoffice.core.designsystem.theme.LeafPalette
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.core.model.AnimSpeed
import org.leafoffice.core.model.CloseEffect
import org.leafoffice.core.model.MinimizeEffect
import org.leafoffice.core.model.MotionSettings
import org.leafoffice.core.model.TabEffect

/**
 * Everything the user can change, in one place: appearance, reading, animations (with a live
 * preview), folders and file access, and what the app is.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsContent(
    state: HomeUiState,
    onThemeChange: (ThemeMode) -> Unit,
    onPaletteChange: (AppPalette) -> Unit,
    onTextSizeChange: (TextSize) -> Unit,
    onAllowAllFiles: () -> Unit,
    onLinkFolder: () -> Unit,
    onUnlinkFolder: (String) -> Unit,
    contentPadding: PaddingValues,
) {
    val context = LocalContext.current
    val data = remember(context) { LeafData.get(context) }
    val motion by data.motion.collectAsState()
    val night by data.nightPages.collectAsState()
    val sepia by data.sepiaPages.collectAsState()

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(horizontal = LeafSpacing.pageCompact, vertical = LeafSpacing.l),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.widthIn(max = 760.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LeafSpacing.l),
        ) {
            Text("Settings", style = MaterialTheme.typography.headlineMedium)

            Section("Appearance") {
                Label("Theme")
                ChoiceRow(ThemeMode.entries, state.theme, { it.label() }, onSelect = onThemeChange)
                Label("Colour")
                Row(horizontalArrangement = Arrangement.spacedBy(LeafSpacing.s)) {
                    AppPalette.entries.forEachIndexed { i, p ->
                        Surface(
                            shape = CircleShape,
                            color = LeafPalette.entries[i].swatch,
                            border = if (p == state.palette) BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface) else null,
                            modifier = Modifier.size(36.dp).clip(CircleShape).clickable { onPaletteChange(p) },
                        ) {}
                    }
                }
                Label("Text size")
                ChoiceRow(TextSize.entries, state.textSize, { it.label() }, onSelect = onTextSizeChange)
            }

            Section("Reading") {
                SwitchRow("Night pages", "PDF pages light-on-dark, easy on the eyes at night.", night, onChange = data::setNightPages)
                SwitchRow("Sepia paper", "Warm paper in reading mode when night pages are off.", sepia, onChange = data::setSepiaPages)
            }

            Section("Animations") {
                Label("Speed")
                ChoiceRow(AnimSpeed.entries, motion.speed, { it.label }) { data.setMotion(motion.copy(speed = it)) }
                val on = motion.enabled
                Column(Modifier.alpha(if (on) 1f else 0.45f), verticalArrangement = Arrangement.spacedBy(LeafSpacing.s)) {
                    Label("Closing a document")
                    ChoiceRow(CloseEffect.entries, motion.close, { it.label }, enabled = on) { data.setMotion(motion.copy(close = it)) }
                    Label("Minimizing to the dock")
                    ChoiceRow(MinimizeEffect.entries, motion.minimize, { it.label }, enabled = on) { data.setMotion(motion.copy(minimize = it)) }
                    Label("Switching tabs")
                    ChoiceRow(TabEffect.entries, motion.tab, { it.label }, enabled = on) { data.setMotion(motion.copy(tab = it)) }
                    SwitchRow(
                        "Wobbly windows",
                        "Documents land with a jelly wobble when they open or come back from the dock.",
                        motion.wobbly,
                        enabled = on,
                    ) { data.setMotion(motion.copy(wobbly = it)) }
                }
                if (on) EffectPreview(motion)
                if (!on) {
                    Text(
                        "Animations are off: windows and tabs change instantly.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Section("Files and folders") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("All files access", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (state.hasAllFilesAccess) "On: Leaf Office lists documents across your storage."
                            else "Off: only files and folders you pick are visible.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(onClick = onAllowAllFiles) { Text(if (state.hasAllFilesAccess) "Manage" else "Allow") }
                }
                Label("Linked folders")
                if (state.linkedFolders.isEmpty()) {
                    Text(
                        "None yet. Link Downloads or any folder (subfolders included) to see its documents on Home.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                state.linkedFolders.forEach { uri ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(LeafSpacing.s))
                        Text(
                            folderLabel(uri),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { onUnlinkFolder(uri) }) { Text("Unlink") }
                    }
                }
                FilledTonalButton(onClick = onLinkFolder) { Text("Link a folder") }
                DefaultAppHelpSection()
            }

            Section("AI & Privacy") {
                AiAndPrivacySection()
            }

            Section("About") {
                val version = remember(context) {
                    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""
                }
                Text("Leaf Office $version", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Free and open source under the GNU GPL v3. No ads, no accounts, no tracking, and no " +
                        "internet permission: your documents never leave this device.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                state.engineVersion?.let {
                    Text("Document engine $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(96.dp))
        }
    }
}

@Composable
private fun AiAndPrivacySection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember(context) { ModelManager(context) }
    val caps = remember(context) { DeviceCapability.inspect(context) }
    var refresh by remember { mutableIntStateOf(0) }
    var pendingImport by remember { mutableStateOf<ModelSpec?>(null) }
    var progress by remember { mutableFloatStateOf(-1f) }
    var notice by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val spec = pendingImport ?: return@rememberLauncherForActivityResult
        pendingImport = null
        if (uri == null) return@rememberLauncherForActivityResult
        progress = 0f
        notice = "Importing ${spec.name}…"
        scope.launch {
            val result = manager.importModel(spec, uri) { progress = it }
            progress = -1f
            notice = if (result.isSuccess) "${spec.name} imported and set as active."
            else result.exceptionOrNull()?.message ?: "Import failed."
            refresh++
        }
    }

    val active = remember(refresh) { manager.activeModel() }
    val usedMb = remember(refresh) { manager.usedStorageMb() }

    Text(
        "Everything runs 100% locally on this device. No internet permission, and your documents never leave your phone.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
        "%.1f GB RAM · ${caps.tier.label} · $usedMb MB models".format(caps.totalRamGb),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
    if (progress >= 0f) {
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
    }
    notice?.let {
        Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    }

    ModelCatalog.models.forEach { spec ->
        val installed = remember(refresh, spec.id) { manager.isInstalled(spec) }
        val isActive = active?.id == spec.id
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(LeafSpacing.m), verticalArrangement = Arrangement.spacedBy(LeafSpacing.xs)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(spec.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(LeafSpacing.s))
                    Text(
                        "~${spec.sizeMb} MB · ${spec.minRamGb} GB+",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                    if (isActive) {
                        Icon(
                            Icons.Rounded.CheckCircle,
                            contentDescription = "Active",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Text(spec.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(LeafSpacing.s)) {
                    if (installed) {
                        if (!isActive) {
                            Button(onClick = {
                                manager.setActiveModel(spec)
                                refresh++
                            }) { Text("Use") }
                        }
                        OutlinedButton(onClick = {
                            AiRuntimeHolder.unloadIfActiveAsync(spec.id)
                            manager.deleteModel(spec)
                            refresh++
                        }) {
                            Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Delete")
                        }
                    } else {
                        OutlinedButton(onClick = {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(spec.downloadPageUrl))
                            runCatching { context.startActivity(intent) }
                        }) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Get file")
                        }
                        Button(onClick = {
                            pendingImport = spec
                            picker.launch(arrayOf("*/*"))
                        }) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Import")
                        }
                    }
                }
            }
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(LeafSpacing.s)) {
        OutlinedButton(onClick = {
            scope.launch {
                val cleared = withContext(Dispatchers.IO) { runCatching { AiCache(context).use { it.clearAll() } }.isSuccess }
                notice = if (cleared) {
                    "Cleared all AI indexes and chat history."
                } else {
                    "Couldn't clear the AI cache and chat history. Close any open documents and try again."
                }
            }
        }) { Text("Clear AI cache & chat history") }
        OutlinedButton(
            enabled = active != null,
            onClick = {
                val model = active ?: return@OutlinedButton
                notice = "Benchmarking ${model.name}…"
                scope.launch {
                    val runtime = AiRuntimeHolder.runtime
                    val t0 = System.currentTimeMillis()
                    val loadRes = runtime.load(model, manager.fileFor(model))
                    if (loadRes.isFailure) {
                        notice = loadRes.exceptionOrNull()?.message ?: "Benchmark load failed."
                        return@launch
                    }
                    val loadMs = System.currentTimeMillis() - t0
                    var ttftMs = -1L
                    var chars = 0
                    val genStart = System.currentTimeMillis()
                    runtime.generate("Reply with one sentence: Leaf Office runs offline.").collect { ev ->
                        when (ev) {
                            is GenerationEvent.Token -> {
                                if (ttftMs < 0) ttftMs = System.currentTimeMillis() - genStart
                                chars += ev.text.length
                            }
                            is GenerationEvent.Done -> {
                                val usedHeapMb = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024)
                                notice = "${model.name}: load ${loadMs} ms · TTFT ${ttftMs} ms · ${ev.durationMs} ms (${chars} chars) · heap ${usedHeapMb} MB"
                            }
                            is GenerationEvent.Error -> notice = ev.message
                        }
                    }
                    AiRuntimeHolder.unloadAsync()
                }
            },
        ) { Text("Benchmark model") }
    }
}

/** A small mock document that plays the chosen close and minimize effects on demand. */
@Composable
private fun EffectPreview(motion: MotionSettings) {
    val scope = rememberCoroutineScope()
    val close = remember { Animatable(0f) }
    val presence = remember { Animatable(1f) }
    val density = LocalDensity.current
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(LeafSpacing.m), verticalArrangement = Arrangement.spacedBy(LeafSpacing.s)) {
            BoxWithConstraints(Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(14.dp))) {
                val w = with(density) { maxWidth.toPx() }
                val h = with(density) { maxHeight.toPx() }
                val dock = with(density) { Rect(w / 2 - 40.dp.toPx(), h - 22.dp.toPx(), w / 2 + 40.dp.toPx(), h - 6.dp.toPx()) }
                // The "dock" the preview minimizes into.
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 6.dp)
                        .size(80.dp, 16.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer),
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .windowTransition(motion.minimize, { presence.value }, dock, with(density) { 14.dp.toPx() })
                        .closeEffect(motion.close, { close.value }, { Offset(w - 12f, 12f) }),
                ) { MockDocument() }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(LeafSpacing.s)) {
                OutlinedButton(
                    enabled = motion.close != CloseEffect.None,
                    onClick = {
                        scope.launch {
                            close.snapTo(0f)
                            close.animateTo(1f, LeafMotion.timed(motion.close.durationMillis(wholeWindow = true), LinearEasing))
                            delay(350)
                            close.snapTo(0f)
                        }
                    },
                ) { Text("Play close") }
                OutlinedButton(onClick = {
                    scope.launch {
                        presence.animateTo(0f, LeafMotion.timed(620, FastOutSlowInEasing))
                        delay(250)
                        presence.animateTo(1f, LeafMotion.timed(620, FastOutSlowInEasing))
                    }
                }) { Text("Play minimize") }
            }
        }
    }
}

@Composable
private fun MockDocument() {
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.padding(LeafSpacing.m), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.fillMaxWidth(0.55f).height(14.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.primary))
            repeat(6) { i ->
                Box(
                    Modifier
                        .fillMaxWidth(if (i % 3 == 2) 0.6f else 0.95f)
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.outlineVariant),
                )
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(LeafSpacing.l), verticalArrangement = Arrangement.spacedBy(LeafSpacing.s)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = LeafSpacing.xs))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceRow(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    enabled: Boolean = true,
    onSelect: (T) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(LeafSpacing.s)) {
        options.forEach { option ->
            FilterChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                enabled = enabled,
                label = { Text(label(option)) },
            )
        }
    }
}

@Composable
private fun SwitchRow(title: String, detail: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled) { onChange(!checked) }
            .padding(vertical = LeafSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(LeafSpacing.s))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

private fun ThemeMode.label() = when (this) {
    ThemeMode.System -> "Follow system"
    ThemeMode.Light -> "Light"
    ThemeMode.Dark -> "Dark"
}

private fun TextSize.label() = when (this) {
    TextSize.Small -> "Small"
    TextSize.Default -> "Default"
    TextSize.Large -> "Large"
}

/** "primary:Download/Work" from a tree URI reads as "Download/Work". */
internal fun folderLabel(treeUri: String): String {
    val path = runCatching { treeUri.toUri().lastPathSegment }.getOrNull() ?: return treeUri
    return path.substringAfter(':').ifBlank { "Internal storage" }
}
