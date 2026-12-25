package dev.tessera.app.ui

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.tessera.app.data.addressOfWidget
import dev.tessera.app.graph
import dev.tessera.app.work.RefreshWorker

class MainActivity : ComponentActivity() {
    private val model: MakerModel by viewModels {
        viewModelFactory {
            initializer { app.graph.run { MakerModel(app, store, writer, aiAccounts, home, createSavedStateHandle()) } }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Before Android 9, something always has the focus. That would be the description, and the keyboard would open with the app.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) window.decorView.run {
            isFocusableInTouchMode = true
            requestFocus()
        }
        if (savedInstanceState == null) receive(intent)
        setContent { TesseraTheme { Screens(model) } }
    }

    /** Older versions of Android only count steps for an app that is open, so this is when those widgets catch up. */
    override fun onStart() {
        super.onStart()
        RefreshWorker.refreshDue(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    private fun receive(intent: Intent) {
        intent.data?.takeIf { it.scheme == WIDGET }?.let { return model.arrive(Subject(id = it.schemeSpecificPart)) }
        val address = addressOfWidget(intent) ?: return
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("image/") == true) model.receivePicture(address) else model.receive(address)
    }

    companion object {
        private const val WIDGET = "widget"

        /** Opens the app with one widget. */
        fun open(context: Context, widgetId: String): PendingIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).setData(Uri.fromParts(WIDGET, widgetId, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
