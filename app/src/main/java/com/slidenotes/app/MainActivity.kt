package com.slidenotes.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import com.slidenotes.app.ui.SlideNotesApp

data class IncomingDocumentRequest(
    val requestId: Long,
    val uris: List<Uri>
)

class MainActivity : ComponentActivity() {

    private var nextRequestId = 1L
    private var incomingRequest by mutableStateOf<IncomingDocumentRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        dispatchIncomingIntent(intent)

        setContent {
            SlideNotesApp(
                incomingRequest = incomingRequest,
                onConsumeIncomingRequest = { consumedId ->
                    if (incomingRequest?.requestId == consumedId) {
                        incomingRequest = null
                    }
                }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        dispatchIncomingIntent(intent)
    }

    private fun dispatchIncomingIntent(intent: Intent?) {
        val uris = extractUris(intent)
        if (uris.isEmpty()) return
        incomingRequest = IncomingDocumentRequest(
            requestId = nextRequestId++,
            uris = uris
        )
    }

    private fun extractUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        val clipUris = buildList {
            val clip = intent.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let { add(it) }
                }
            }
        }
        return when (intent.action) {
            Intent.ACTION_VIEW -> {
                val single = intent.data ?: clipUris.firstOrNull()
                if (single != null) listOf(single) else emptyList()
            }
            Intent.ACTION_SEND -> {
                val single = IntentCompat.getParcelableExtra(
                    intent,
                    Intent.EXTRA_STREAM,
                    Uri::class.java
                ) ?: clipUris.firstOrNull()
                if (single != null) listOf(single) else emptyList()
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val streamUris = IntentCompat.getParcelableArrayListExtra(
                    intent,
                    Intent.EXTRA_STREAM,
                    Uri::class.java
                ).orEmpty()
                (streamUris + clipUris).distinct()
            }
            else -> emptyList()
        }
    }
}
