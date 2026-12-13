package org.leafoffice.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.graphics.Color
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
import org.leafoffice.core.designsystem.theme.LeafPalette
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import org.leafoffice.core.designsystem.theme.LeafTheme

class MainActivity : ComponentActivity() {

    /** A file handed to us through "Open with", waiting to be picked up by the UI. */
    private val incomingUri = mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) incomingUri.value = intent.viewUri()

        val data = LeafData.get(this)
        setContent {
            val theme by data.theme.collectAsState()
            val appPalette by data.palette.collectAsState()
            val textSize by data.textSize.collectAsState()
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
            ) {
                LeafTheme(darkTheme = dark, palette = leafPalette) {
                    LeafApp(
                        incomingUri = incomingUri.value,
                        onIncomingHandled = { incomingUri.value = null },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.viewUri()?.let { incomingUri.value = it }
    }
}

private fun Intent?.viewUri(): Uri? = this?.takeIf { it.action == Intent.ACTION_VIEW }?.data
