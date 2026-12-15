package org.leafoffice.feature.workspace

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import android.graphics.Bitmap
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import org.leafoffice.feature.workspace.capture.CaptureOverlay
import org.leafoffice.feature.workspace.capture.CaptureSession
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import org.leafoffice.core.data.LeafData
import kotlinx.coroutines.launch
import androidx.compose.runtime.CompositionLocalProvider
import org.leafoffice.feature.workspace.doc.WordSession
import org.leafoffice.feature.workspace.editor.EditorSession
import org.leafoffice.feature.workspace.editor.FileRequest
import org.leafoffice.feature.workspace.epub.EpubSession
import org.leafoffice.feature.workspace.pdf.OpenDocuments
import org.leafoffice.feature.workspace.reader.BookPager
import org.leafoffice.feature.workspace.pdf.PdfViewerState
import org.leafoffice.feature.workspace.sheet.SheetSession
import org.leafoffice.feature.workspace.text.TextSession
import org.leafoffice.core.designsystem.effect.burnAway
import org.leafoffice.core.designsystem.effect.rememberReducedMotion
import org.leafoffice.core.designsystem.theme.LeafMotion

internal const val MIN_ZOOM = 0.5f
internal const val MAX_ZOOM = 3f
private const val BURN_WINDOW_MS = 1400
private const val BURN_TAB_MS = 1100

/** UI-only workspace state: animations in flight and per-tab view settings. */
@Stable
internal class WorkspaceUi {
    val burn = Animatable(0f)
    var closing by mutableStateOf<Closing?>(null)
    var skipNextSwitch by mutableStateOf(false)
    var burnOrigin by mutableStateOf(Offset.Unspecified)
    var ribbonTab by mutableIntStateOf(0)
    private val zoom = mutableStateMapOf<Long, Float>()
    private val pdfViewers = mutableStateMapOf<Long, PdfViewerState>()

    /** Reader preference: PDF pages shown light-on-dark. */
    var nightPages by mutableStateOf(false)
    var sepiaPages by mutableStateOf(false)
    var readerFontScale by mutableStateOf(1f)

    fun zoomOf(id: Long): Float = zoom[id] ?: 1f

    /** Every zoom change goes through here, so a PDF can keep [focal] (or its centre) still. */
    fun setZoom(id: Long, value: Float, focal: Offset? = null) {
        val z = value.coerceIn(MIN_ZOOM, MAX_ZOOM)
        pdfViewers[id]?.rezoom(z, focal)
        zoom[id] = z
    }

    fun pdfViewer(id: Long): PdfViewerState = pdfViewers.getOrPut(id) { PdfViewerState() }
    fun pdfViewerOrNull(id: Long): PdfViewerState? = pdfViewers[id]

    /** Editable documents, kept here so edits survive minimize, tab switches and split view. */
    private val editors = mutableStateMapOf<Long, EditorSession>()
    private val epubs = HashMap<Long, EpubSession>()

    /** Page and turn state of book-mode PDFs, per tab. */
    private val bookPagers = HashMap<Long, BookPager>()
    fun bookPager(id: Long): BookPager = bookPagers.getOrPut(id) { BookPager() }

    /** Book-mode PDFs the reader switched to continuous scrolling. */
    val readerScroll = mutableStateSetOf<Long>()

    fun word(window: DocWindow): WordSession = editors.getOrPut(window.id) { WordSession(window.id, window.doc) } as WordSession
    fun sheet(window: DocWindow): SheetSession = editors.getOrPut(window.id) { SheetSession(window.id, window.doc) } as SheetSession
    fun text(window: DocWindow): TextSession = editors.getOrPut(window.id) { TextSession(window.id, window.doc) } as TextSession
    fun epub(window: DocWindow): EpubSession = epubs.getOrPut(window.id) { EpubSession() }
    fun editor(id: Long): EditorSession? = editors[id]

    /** A system "create file" dialog waiting to be shown. */
    var fileRequest by mutableStateOf<FileRequest?>(null)

    /** The request the system dialog is open for, matched with its result. */
    var launchedRequest: FileRequest? = null

    /** A close the user is being asked about, because it would throw away unsaved work. */
    var pendingClose by mutableStateOf<PendingClose?>(null)

    /** A one-line message for the snackbar; set it and the workspace shows it once. */
    var notice by mutableStateOf<String?>(null)

    var captureRequestWindowId by mutableStateOf<Long?>(null)
    var captureSession by mutableStateOf<CaptureSession?>(null)

    /** True when closing tab [id] would lose edits or PDF markup. */
    fun hasUnsavedWork(id: Long): Boolean =
        editors[id]?.dirty == true || pdfViewers[id]?.hasMarkup == true

    /** Forgets view settings and editors of closed tabs. */
    fun retain(ids: Set<Long>) {
        zoom.keys.retainAll(ids)
        pdfViewers.keys.retainAll(ids)
        editors.keys.retainAll(ids)
        epubs.keys.retainAll(ids)
        bookPagers.keys.retainAll(ids)
        readerScroll.retainAll(ids)
    }

    fun isTabBurning(id: Long): Boolean = closing?.let { it.id == id && !it.wholeWindow } == true
}

internal data class Closing(val id: Long, val wholeWindow: Boolean)

internal data class PendingClose(val id: Long, val origin: Offset)

internal class WorkspaceActions(
    val activate: (Long) -> Unit,
    val toggleSplit: (Long) -> Unit,
    val closeSplit: () -> Unit,
    val close: (id: Long, origin: Offset) -> Unit,
    val minimize: () -> Unit,
    val toggleMaximize: () -> Unit,
    val command: (id: Long, cmd: Cmd) -> Unit,
    val cmdState: (id: Long) -> CmdState,
    val hasUnsavedWork: (Long) -> Boolean,
)

/**
 * The document workspace, drawn over the home screen.
 *
 * Motion:
 * - **Open / restore**: the window grows out of [originRect] (the tapped file or the dock).
 * - **Minimize**: it shrinks back into [originRect], leaving the documents open in the dock.
 * - **Close**: the document burns away from the close button. Closing the last tab burns the
 *   whole window down to the home screen; closing one of several reveals the next tab underneath.
 * - **Switch tab**: the new tab slides over the old one like a card dealt from a deck.
 *
 * All of it respects the system "remove animations" setting.
 */
@Composable
fun WorkspaceLayer(
    state: WorkspaceState,
    originRect: Rect?,
    onActivate: (Long) -> Unit,
    onToggleSplit: (Long) -> Unit,
    onCloseSplit: () -> Unit,
    onClose: (Long) -> Unit,
    onMinimize: () -> Unit,
    onToggleMaximize: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui = remember { WorkspaceUi() }
    val presence = remember { Animatable(if (state.visible) 1f else 0f) }
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotion()
    val snackbar = remember { SnackbarHostState() }
    val currentState by rememberUpdatedState(state)

    // Messages posted by viewers (exports finished, etc.).
    LaunchedEffect(ui.notice) {
        val msg = ui.notice ?: return@LaunchedEffect
        ui.notice = null
        snackbar.currentSnackbarData?.dismiss()
        snackbar.showSnackbar(msg)
    }

    LaunchedEffect(state.visible) {
        val target = if (state.visible) 1f else 0f
        if (reducedMotion) presence.snapTo(target) else presence.animateTo(target, LeafMotion.emphasized())
    }
    // Reader mode is remembered between launches.
    val data = LeafData.get(LocalContext.current)
    LaunchedEffect(data) { data.nightPages.collect { ui.nightPages = it } }
    LaunchedEffect(data) { data.sepiaPages.collect { ui.sepiaPages = it } }
    LaunchedEffect(data) { data.readerFontScale.collect { ui.readerFontScale = it } }
    // Closed tabs release their files and view settings.
    val docs: OpenDocuments = viewModel()
    LaunchedEffect(state.windows) {
        val ids = state.windows.mapTo(HashSet()) { it.id }
        docs.retain(ids)
        ui.retain(ids)
    }
    // Once a burnt window has left the state, reset the effect for the next close.
    LaunchedEffect(state.windows) {
        val closing = ui.closing ?: return@LaunchedEffect
        if (state.windows.none { it.id == closing.id }) {
            ui.closing = null
            ui.burn.snapTo(0f)
        }
    }
    SystemBarsEffect(hidden = state.visible && state.maximized)

    val present by remember { derivedStateOf { presence.value > 0.001f } }
    if (state.windows.isEmpty() || (!present && !state.visible)) return

    val context = LocalContext.current
    val currentOnClose by rememberUpdatedState(onClose)
    val commander = remember(ui) {
        WorkspaceCommander(
            ui = ui,
            context = context.applicationContext,
            data = data,
            scope = scope,
            snackbar = snackbar,
            windows = { currentState.windows },
            forceClose = { id -> currentOnClose(id) },
        )
    }
    FileRequestHost(ui, commander) {
        scope.launch { snackbar.showSnackbar("No app on this device can create files.") }
    }

    val actions = remember(onActivate, onToggleSplit, onCloseSplit, onClose, onMinimize, onToggleMaximize, reducedMotion) {
        WorkspaceActions(
            activate = onActivate,
            toggleSplit = onToggleSplit,
            closeSplit = onCloseSplit,
            close = close@{ id, origin ->
                val s = currentState
                if (ui.closing != null) return@close
                // Unsaved work: ask first. The dialog's Discard comes back through performClose.
                if (ui.hasUnsavedWork(id)) {
                    ui.pendingClose = PendingClose(id, origin)
                    return@close
                }
                if (id != s.activeId || reducedMotion) {
                    onClose(id)
                    return@close
                }
                val whole = s.windows.size == 1
                ui.closing = Closing(id, whole)
                ui.burnOrigin = origin
                scope.launch {
                    ui.burn.snapTo(0f)
                    // Linear progress already reads as "catching, then spreading": the burnt area
                    // grows with the square of the distance the front has travelled.
                    ui.burn.animateTo(1f, tween(if (whole) BURN_WINDOW_MS else BURN_TAB_MS, easing = LinearEasing))
                    if (whole) presence.snapTo(0f) else ui.skipNextSwitch = true
                    onClose(id)
                }
            },
            minimize = onMinimize,
            toggleMaximize = onToggleMaximize,
            command = commander::run,
            cmdState = commander::state,
            hasUnsavedWork = ui::hasUnsavedWork,
        )
    }

    ClosePrompt(ui, commander, state.windows) { pending ->
        // Discard: forget the edits first so the close goes straight through.
        ui.editor(pending.id)?.dirty = false
        ui.pdfViewerOrNull(pending.id)?.markupSaved()
        actions.close(pending.id, pending.origin)
    }

    val cornerPx = with(LocalDensity.current) { 28.dp.toPx() }
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .graphicsLayer { genie(presence.value, originRect, cornerPx) }
            .burnAway(
                progress = { if (ui.closing?.wholeWindow == true) ui.burn.value else 0f },
                origin = { ui.burnOrigin },
            ),
    ) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalWorkspaceCommands provides actions.command) {
                // Same breakpoint as Home, so a tablet in portrait gets the tablet suite on both screens.
                if (maxWidth >= 600.dp) TabletSuite(state, ui, actions) else PhoneWorkspace(state, ui, actions)
            }
        }
        ui.captureSession?.let { capSession ->
            CaptureOverlay(
                session = capSession,
                onMessage = { msg -> scope.launch { snackbar.showSnackbar(msg) } },
                onClose = { ui.captureSession = null },
            )
        }
        SnackbarHost(
            snackbar,
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 112.dp),
        )
    }
}

/** Grows from (p = 0) or shrinks into the [origin] rectangle; scales up from the centre without one. */
private fun GraphicsLayerScope.genie(p: Float, origin: Rect?, cornerPx: Float) {
    alpha = (p * 3f).coerceIn(0f, 1f)
    if (origin != null && size.width > 0f && size.height > 0f) {
        transformOrigin = TransformOrigin(0f, 0f)
        scaleX = lerp(origin.width / size.width, 1f, p)
        scaleY = lerp(origin.height / size.height, 1f, p)
        translationX = lerp(origin.left, 0f, p)
        translationY = lerp(origin.top, 0f, p)
    } else {
        transformOrigin = TransformOrigin.Center
        val s = lerp(0.88f, 1f, p)
        scaleX = s
        scaleY = s
        translationY = lerp(size.height * 0.06f, 0f, p)
    }
    // Rounded while in flight; divide by the scale so corners look the same size on screen.
    val radius = (cornerPx * (1f - p)).coerceAtLeast(0f) / minOf(scaleX, scaleY).coerceAtLeast(0.05f)
    shape = if (radius > 0.5f) RoundedCornerShape(radius) else RectangleShape
    clip = radius > 0.5f
}

/** The document area: the active tab (plus optional split-screen pane), tab-switch motion, and per-tab burn. */
@Composable
internal fun DocumentStage(state: WorkspaceState, ui: WorkspaceUi, modifier: Modifier = Modifier, onCloseSplit: (() -> Unit)? = null) {
    val active = state.active ?: return
    val split = state.split
    val order = state.windows.map { it.id }
    val stageLayer = rememberGraphicsLayer()
    LaunchedEffect(ui.captureRequestWindowId) {
        if (ui.captureRequestWindowId != null) {
            try {
                val bmp = stageLayer.toImageBitmap().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
                ui.captureSession = CaptureSession(bmp)
            } catch (_: Exception) {
            }
            ui.captureRequestWindowId = null
        }
    }

    BoxWithConstraints(
        modifier
            .clipToBounds()
            .drawWithContent {
                stageLayer.record {
                    this@drawWithContent.drawContent()
                }
                drawLayer(stageLayer)
            },
    ) {
        val splitPane = if (maxWidth >= 600.dp) split else null
        if (splitPane != null) {
            Row(Modifier.fillMaxSize()) {
                DocumentView(
                    active,
                    ui,
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .burnAway(progress = { if (ui.isTabBurning(active.id)) ui.burn.value else 0f }),
                )
                Box(Modifier.fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    if (onCloseSplit != null) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            shadowElevation = 4.dp,
                            modifier = Modifier.padding(top = 8.dp),
                        ) {
                            IconButton(onClick = onCloseSplit, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Rounded.Close, contentDescription = "Close split view", modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
                // The ribbon acts on the active document, so the second pane keeps its own toolbar.
                CompositionLocalProvider(LocalRibbonVisible provides false) {
                    DocumentView(
                        splitPane,
                        ui,
                        Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            }
        } else {
            // While a tab burns, the tab that replaces it is already underneath.
            val closing = ui.closing
            if (closing != null && !closing.wholeWindow) {
                state.neighborOf(closing.id)?.let { DocumentView(it, ui, Modifier.fillMaxSize()) }
            }
            AnimatedContent(
                targetState = active,
                contentKey = { it.id },
                transitionSpec = {
                    if (ui.skipNextSwitch) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        val dir = if (order.indexOf(targetState.id) >= order.indexOf(initialState.id)) 1 else -1
                        (
                            slideInHorizontally(LeafMotion.emphasized()) { it * dir } +
                                scaleIn(LeafMotion.emphasized(), initialScale = 0.9f) +
                                fadeIn(LeafMotion.standard())
                            ) togetherWith (
                            slideOutHorizontally(LeafMotion.emphasized()) { -it * dir / 4 } +
                                scaleOut(LeafMotion.emphasized(), targetScale = 0.86f) +
                                fadeOut(LeafMotion.standard())
                            )
                    }
                },
                label = "documentTabs",
                modifier = Modifier.fillMaxSize(),
            ) { window ->
                DocumentView(
                    window,
                    ui,
                    Modifier
                        .fillMaxSize()
                        .burnAway(progress = { if (ui.isTabBurning(window.id)) ui.burn.value else 0f }),
                )
            }
        }
    }
    LaunchedEffect(active.id) { ui.skipNextSwitch = false }
}

/** Focus mode hides the status and navigation bars; a swipe from the edge shows them briefly. */
@Composable
private fun SystemBarsEffect(hidden: Boolean) {
    val activity = LocalActivity.current ?: return
    LaunchedEffect(hidden) {
        val window = activity.window
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (hidden) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}
