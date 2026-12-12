package org.leafoffice.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import org.leafoffice.core.designsystem.theme.LeafTheme
import org.leafoffice.feature.home.HomeRoute

class MainActivity : ComponentActivity() {

    /** A file handed to us through "Open with", waiting to be picked up by the UI. */
    private val incomingUri = mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) incomingUri.value = intent.viewUri()

        setContent {
            LeafTheme {
                HomeRoute(
                    incomingUri = incomingUri.value,
                    onIncomingHandled = { incomingUri.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.viewUri()?.let { incomingUri.value = it }
    }
}

private fun Intent?.viewUri(): Uri? = this?.takeIf { it.action == Intent.ACTION_VIEW }?.data
