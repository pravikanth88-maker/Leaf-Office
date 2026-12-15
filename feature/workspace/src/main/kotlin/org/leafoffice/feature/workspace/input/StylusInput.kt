package org.leafoffice.feature.workspace.input

import android.os.Build
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView

internal val PointerInputChange.isStylus: Boolean
    get() = type == PointerType.Stylus || type == PointerType.Eraser

internal val PointerInputChange.isEraser: Boolean
    get() = type == PointerType.Eraser

internal fun PointerEvent.isSideButtonPressed(): Boolean =
    buttons.isSecondaryPressed || buttons.isTertiaryPressed

internal fun pressureToScale(pressure: Float): Float =
    (0.6f + pressure.coerceIn(0f, 1f) * 0.8f).coerceIn(0.6f, 1.4f)

@Stable
internal class PalmRejectionTracker(private val windowMs: Long = 300L) {
    private var lastStylusMs by mutableLongStateOf(0L)

    fun recordStylus(nowMs: Long = System.currentTimeMillis()) {
        lastStylusMs = nowMs
    }

    fun shouldRejectTouch(nowMs: Long = System.currentTimeMillis()): Boolean =
        lastStylusMs > 0L && (nowMs - lastStylusMs) < windowMs
}

internal fun Modifier.stylusHover(onHover: (Offset?) -> Unit): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            val first = event.changes.firstOrNull()
            if (first != null && first.isStylus && !first.pressed) {
                when (event.type) {
                    PointerEventType.Enter, PointerEventType.Move -> onHover(first.position)
                    PointerEventType.Exit -> onHover(null)
                    else -> Unit
                }
            } else if (event.type == PointerEventType.Exit) {
                onHover(null)
            }
        }
    }
}

/** Triggers Android 14+ (API 34) stylus handwriting on the underlying View when requested. */
internal fun Modifier.leafStylusHandwriting(onStart: () -> Unit): Modifier =
    if (Build.VERSION.SDK_INT >= 34) {
        composed {
            val view = LocalView.current
            pointerInput(view) {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull()
                        if (ch != null && ch.isStylus && ch.pressed && ev.type == PointerEventType.Press) {
                            onStart()
                            view.post {
                                view.context.getSystemService(InputMethodManager::class.java)
                                    ?.startStylusHandwriting(view)
                            }
                        }
                    }
                }
            }
        }
    } else {
        this
    }
