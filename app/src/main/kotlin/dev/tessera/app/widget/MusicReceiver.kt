package dev.tessera.app.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.tessera.app.graph
import dev.tessera.core.MusicSource

/** The add-on says that something else plays, or nothing. Android lets nobody without the signature of Tessera send this. */
class MusicReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = work {
        val graph = context.graph
        graph.store.refresh(listOf(MusicSource), force = true)
        graph.store.placed { it is MusicSource }.forEach { graph.home.updateAll(it) }
    }
}
