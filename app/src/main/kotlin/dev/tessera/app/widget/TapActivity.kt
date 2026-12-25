package dev.tessera.app.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import dev.tessera.app.ui.AnswerEditor
import dev.tessera.app.ui.TesseraTheme
import dev.tessera.core.motion.Tap
import dev.tessera.core.motion.readTaps
import dev.tessera.core.motion.writeTaps
import kotlinx.coroutines.launch

/** Lies unseen over the home screen while it opens what was tapped, or asks for what a widget needs to know. */
class TapActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widgetId = intent.data?.host ?: return finish()
        val tap = intent.data?.getQueryParameter(TAP)?.let(::readTaps)?.singleOrNull() as? Tap.Opens ?: return finish()
        lifecycleScope.launch {
            if (open(this@TapActivity, widgetId, tap)) return@launch finish()
            val source = tap.source ?: return@launch finish()
            setContent { TesseraTheme { AnswerEditor(widgetId, source, onDone = ::finish) } }
        }
    }

    companion object {
        private const val TAP = "do"

        fun intent(context: Context, widgetId: String, tap: Tap.Opens): PendingIntent {
            // PendingIntents that differ only in their extras are the same one, so everything goes in the address.
            val address = Uri.Builder().scheme("open").authority(widgetId).appendQueryParameter(TAP, writeTaps(listOf(tap))).build()
            val intent = Intent(context, TapActivity::class.java).setData(address).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        }
    }
}

/** What has to be filled in before this can open something. */
val Tap.Opens.source: String?
    get() = when (this) {
        is Tap.Edit -> source
        is Tap.App -> source
        is Tap.Call -> source
        is Tap.Message -> source
        is Tap.Open, is Tap.Go -> null
    }
