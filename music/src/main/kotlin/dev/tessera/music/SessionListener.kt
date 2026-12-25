package dev.tessera.music

import android.content.ComponentName
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService

/**
 * Tells Tessera when something else plays. Android lets only an app with access to notifications know, so this is one, and
 * it does nothing with them. Android remembers by the name of this class who was given access, so it has to stay.
 */
class SessionListener : NotificationListenerService() {
    private val manager by lazy { getSystemService(MediaSessionManager::class.java) }
    private val handler = Handler(Looper.getMainLooper()) { look(); true }
    private val onSessions = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }
    private var followed = emptyList<Follower>()

    /** What Tessera knows. */
    private var told: Playing? = null
    private var hasTold = false

    override fun onListenerConnected() {
        hasTold = false
        manager.addOnActiveSessionsChangedListener(onSessions, ComponentName(this, SessionListener::class.java), handler)
        follow(sessions().orEmpty())
    }

    /** Also when access is taken away, and then nothing is left to show. */
    override fun onListenerDisconnected() {
        manager.removeOnActiveSessionsChangedListener(onSessions)
        follow(emptyList())
        handler.removeMessages(CHANGED)
        tell()
    }

    private fun follow(sessions: List<MediaController>) {
        followed.forEach { it.session.unregisterCallback(it) }
        followed = sessions.map(::Follower)
        followed.forEach { it.session.registerCallback(it, handler) }
        changed()
    }

    private inner class Follower(val session: MediaController) : MediaController.Callback() {
        private var pace = Pace(session.playbackState)

        override fun onMetadataChanged(metadata: MediaMetadata?) = changed()

        /** Many apps say every second where they are, which is no news. */
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            val new = Pace(state)
            if (new.goesOnFrom(pace)) return
            pace = new
            changed()
        }
    }

    /** An app says the title, the cover and that it plays one after the other, so they are gathered for a moment. */
    private fun changed() {
        if (!handler.hasMessages(CHANGED)) handler.sendEmptyMessageDelayed(CHANGED, GATHER_MILLIS)
    }

    private fun look() {
        val playing = Playing.of(sessions().orEmpty())
        if (hasTold && (playing?.goesOnFrom(told) ?: (told == null))) return
        told = playing
        hasTold = true
        tell()
    }

    /** Tessera asks for the rest itself, so there is nothing in this that another app could learn or make up. */
    private fun tell() {
        val news = Intent("dev.tessera.action.MUSIC_CHANGED").setPackage("dev.tessera.app")
        // This makes it quicker, and leaves Tessera ten seconds. The pictures that older phones need can take longer.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) news.addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        sendBroadcast(news)
    }

    private companion object {
        const val CHANGED = 1
        const val GATHER_MILLIS = 400L
    }
}
