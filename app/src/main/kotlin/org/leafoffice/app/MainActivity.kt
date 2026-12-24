package org.leafoffice.app

import android.content.ComponentCallbacks2
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.graphics.Color
import org.leafoffice.core.ai.AiRuntimeHolder
import java.io.File
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import org.leafoffice.core.data.AppPalette
import org.leafoffice.core.data.LeafData
import org.leafoffice.core.data.ThemeMode
import org.leafoffice.core.designsystem.theme.LeafMotion
import org.leafoffice.core.designsystem.theme.LeafPalette
import org.leafoffice.core.designsystem.theme.LocalMotionSettings
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import org.leafoffice.core.designsystem.theme.LeafTheme
import org.leafoffice.feature.home.extractIncomingUris
import org.leafoffice.feature.workspace.capture.cleanupSharedCache

class MainActivity : ComponentActivity() {

    /** Files handed to us through "Open with" or "Share", waiting to be picked up by the UI. */
    private val incomingUris = mutableStateOf<List<Uri>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        cleanupSharedCache(this)
        runCatching { File(cacheDir, "pdf-search").deleteRecursively() }
        runCatching { File(cacheDir, "comics").deleteRecursively() }
        if (savedInstanceState == null) incomingUris.value = extractIncomingUris(intent, packageName)

        val data = LeafData.get(this)
        setContent {
            val theme by data.theme.collectAsState()
            val appPalette by data.palette.collectAsState()
            val textSize by data.textSize.collectAsState()
            val motion by data.motion.collectAsState()
            // Every LeafMotion spec reads this, so the speed setting reaches all animations.
            LeafMotion.speed = motion.speed.scale
            val dark = when (theme) {
                ThemeMode.System -> isSystemInDarkTheme()
                ThemeMode.Light -> false
                ThemeMode.Dark -> true
            }
            val leafPalette = when (appPalette) {
                AppPalette.Leaf -> LeafPalette.Leaf
                AppPalette.Ocean -> LeafPalette.Ocean
                AppPalette.Sunset -> LeafPalette.Sunset
                AppPalette.Slate -> LeafPalette.Slate
            }
            // Status and navigation bar icons follow the app's theme, not just the system's.
            LaunchedEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, baseDensity.fontScale * textSize.scale),
                LocalMotionSettings provides motion,
            ) {
                LeafTheme(darkTheme = dark, palette = leafPalette) {
                    LeafApp(
                        incomingUris = incomingUris.value,
                        onIncomingHandled = { incomingUris.value = emptyList() },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val uris = extractIncomingUris(intent, packageName)
        if (uris.isNotEmpty()) incomingUris.value = uris
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
        ) {
            AiRuntimeHolder.unloadAsync()
        }
    }
}
