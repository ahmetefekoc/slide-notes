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
    val uri: Uri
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
        val uri = extractUri(intent) ?: return
        incomingRequest = IncomingDocumentRequest(
            requestId = nextRequestId++,
            uri = uri
        )
    }

    private fun extractUri(intent: Intent?): Uri? {
        if (intent == null) return null
        val clipUri = intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        return when (intent.action) {
            Intent.ACTION_VIEW -> intent.data ?: clipUri
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(
                intent,
                Intent.EXTRA_STREAM,
                Uri::class.java
            ) ?: clipUri
            else -> null
        }
    }
}
