package dev.tessera.music

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** What plays, with the name of the package that plays it. [length] is in milliseconds, and 0 for a radio. */
class Playing(val title: String, val artist: String?, val album: String?, val app: String, val length: Long, val pace: Pace, val cover: ByteArray?) {
    /** Whether nobody would notice a difference, now that some time has passed. */
    fun goesOnFrom(before: Playing?) = before != null && title == before.title && artist == before.artist && album == before.album && app == before.app &&
        length == before.length && pace.goesOnFrom(before.pace) && cover.contentEquals(before.cover)

    companion object {
        private const val LARGEST_COVER = 600f

        /** The one that plays, or else the last one that did, which Android puts first. One without a title has nothing to show. */
        fun of(sessions: List<MediaController>): Playing? {
            val named = sessions.mapNotNull { session -> session.metadata?.let { data -> data.title?.let { Triple(session, data, it) } } }
            val (session, data, title) = named.firstOrNull { (session) -> Pace(session.playbackState).isPlaying } ?: named.firstOrNull() ?: return null
            return Playing(
                title,
                data.text(MediaMetadata.METADATA_KEY_ARTIST) ?: data.text(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
                data.text(MediaMetadata.METADATA_KEY_ALBUM),
                session.packageName,
                data.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0),
                Pace(session.playbackState),
                (data.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: data.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART))?.let(::pack),
            )
        }

        private val MediaMetadata.title get() = text(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: text(MediaMetadata.METADATA_KEY_TITLE)

        private fun MediaMetadata.text(key: String) = getString(key)?.trim()?.ifEmpty { null }

        private fun pack(cover: Bitmap): ByteArray {
            val scale = (LARGEST_COVER / max(cover.width, cover.height)).coerceAtMost(1f)
            fun pixels(length: Int) = (length * scale).roundToInt().coerceAtLeast(1)
            val small = Bitmap.createScaledBitmap(cover, pixels(cover.width), pixels(cover.height), true)
            return ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        }
    }
}

/** Whether something plays, where in it, in milliseconds, and how fast. */
class Pace(state: PlaybackState?) {
    private val now = SystemClock.elapsedRealtime()

    /** An app that loads, or is on its way to the next song, is about to play. */
    val isPlaying = state != null && state.state in STATES

    val speed = state?.playbackSpeed?.takeIf { isPlaying && it > 0 } ?: 1f

    /** An app says where it was at some moment, and nothing more while it simply goes on. */
    val position = state?.run {
        val since = if (this.state == PlaybackState.STATE_PLAYING && lastPositionUpdateTime > 0) now - lastPositionUpdateTime else 0
        (position + (since * playbackSpeed).toLong()).coerceAtLeast(0)
    } ?: 0

    /** When it would have begun, which stays the same while it plays. */
    private val beginning = now - (position / speed).toLong()

    fun goesOnFrom(before: Pace) = isPlaying == before.isPlaying && speed == before.speed &&
        abs(if (isPlaying) beginning - before.beginning else position - before.position) < JUMP

    private companion object {
        /** In milliseconds. Apps are not exact. */
        const val JUMP = 2_000

        val STATES = setOf(
            PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING, PlaybackState.STATE_FAST_FORWARDING, PlaybackState.STATE_REWINDING,
            PlaybackState.STATE_SKIPPING_TO_NEXT, PlaybackState.STATE_SKIPPING_TO_PREVIOUS, PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM,
        )
    }
}

/** Every app that has something to play, or null while this app may not know. */
fun Context.sessions(): List<MediaController>? = try {
    getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(this, SessionListener::class.java))
} catch (_: SecurityException) {
    null
}
