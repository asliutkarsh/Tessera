package dev.tessera.music

import android.content.ContentResolver
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Looper
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBinder
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(shadows = [ShadowPlayer::class, ShadowSessions::class, ShadowSignatures::class], sdk = [26, 33, 36])
class PlayingTest {
    private fun playing(vararg players: Player) = Playing.of(players.map { it.controller })

    private fun pass(seconds: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))
    }

    private fun picture(color: Int, width: Int = 900, height: Int = 900) = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    @Test fun `the one that plays is shown, or else the last one that did`() {
        val last = Player("a.last").song("Last").pauses()
        val earlier = Player("b.earlier").song("Earlier").pauses()
        assertEquals("Last", playing(last, earlier)?.title)
        assertEquals("Earlier", playing(last, earlier.plays())?.title)
        val silent = Player("c.silent").song(null).plays()
        assertEquals("Without a title there is nothing to show", "Last", playing(silent, last)?.title)
        assertNull(playing(silent, Player("d.new")))
        assertNull(playing())
    }

    @Test fun `it goes on from where the app said it was, as fast as it plays`() {
        val podcast = Player("a.podcast").song("Talk", length = 3_600_000).plays(60_000, speed = 1.5f)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(10))
        playing(podcast)!!.pace.run {
            assertEquals(75_000, position)
            assertEquals(1.5f, speed)
        }
        podcast.pauses(75_000)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(10))
        playing(podcast)!!.pace.run {
            assertEquals(75_000, position)
            assertEquals("Some say that what stands still has no speed", 1f, speed)
        }
    }

    @Test fun `a radio has no length, and may not know where it is`() {
        val radio = playing(Player("a.radio").song("News", length = -1).state(PlaybackState.STATE_BUFFERING, PlaybackState.PLAYBACK_POSITION_UNKNOWN))!!
        assertEquals(listOf<Any>(0L, 0L, true), listOf(radio.length, radio.pace.position, radio.pace.isPlaying))
    }

    private fun query(): Cursor? = app.contentResolver.query(Uri.parse("${ContentResolver.SCHEME_CONTENT}://dev.tessera.music"), null, null, null, null)

    @Test fun `Tessera gets one row with a small cover`() {
        Robolectric.setupContentProvider(PlayingProvider::class.java, "dev.tessera.music")
        assertEquals("Nothing plays", 0, query()!!.count)
        sessions.addController(Player("a.player").song("Song", "Artist", "Album", 180_000, picture(Color.RED, 1200, 800)).plays(5_000).controller)
        query()!!.use { row ->
            assertTrue(row.moveToFirst())
            fun text(name: String) = row.getString(row.getColumnIndexOrThrow(name))
            assertEquals(listOf("Song", "Artist", "Album", "a.player", "1", "5000", "180000"), listOf("title", "artist", "album", "app", "playing", "position", "length").map(::text))
            assertEquals(1f, row.getFloat(row.getColumnIndexOrThrow("speed")))
            val cover = row.getBlob(row.getColumnIndexOrThrow("cover"))
            val picture = BitmapFactory.decodeByteArray(cover, 0, cover.size)
            assertEquals(600 to 400, picture.width to picture.height)
            assertTrue(Color.red(picture.getPixel(300, 200)) > 200)
        }
    }

    @Test fun `there is no answer without access, and none for another app`() {
        Robolectric.setupContentProvider(PlayingProvider::class.java, "dev.tessera.music")
        sessions.isAllowed = false
        assertNull(query())
        sessions.isAllowed = true
        assertEquals(0, query()!!.count)
        ShadowBinder.setCallingUid(4321)
        assertThrows(SecurityException::class.java) { query() }
    }

    private fun listen() = Robolectric.buildService(SessionListener::class.java).create().get().apply { onListenerConnected() }

    @Test fun `many changes at once are told once, and the time that passes is not told`() {
        val player = Player("a.player")
        sessions.addController(player.controller)
        listen()
        pass(1)
        assertEquals("Whoever was told something before the restart hears that nothing plays", 1, news)
        player.state(PlaybackState.STATE_CONNECTING).song("One").state(PlaybackState.STATE_BUFFERING).song("One", "Artist").plays()
        pass(1)
        assertEquals(2, news)
        repeat(30) { second -> player.plays(1_000L + second * 1_000); pass(1) }
        assertEquals("An app that says every second where it is", 2, news)
        player.song("One", "Artist")
        pass(1)
        assertEquals("An app that repeats itself", 2, news)
    }

    @Test fun `a jump, a pause and a new cover are told`() {
        val player = Player("a.player").song("One", cover = picture(Color.RED)).plays(1_000)
        sessions.addController(player.controller)
        val listener = listen()
        pass(1)
        player.plays(90_000)
        pass(1)
        assertEquals("a jump", 2, news)
        player.pauses(91_000)
        pass(1)
        assertEquals("a pause", 3, news)
        player.song("One", cover = picture(Color.BLUE))
        pass(1)
        assertEquals("a cover that comes later than the title", 4, news)
        val other = Player("b.other").song("Other").plays()
        sessions.addController(other.controller)
        pass(1)
        assertEquals("another app", 5, news)
        player.song("Two")
        pass(1)
        assertEquals("nobody sees the first one now", 5, news)
        sessions.isAllowed = false
        listener.onListenerDisconnected()
        assertEquals("access is taken away", 6, news)
        other.pauses(5_000)
        pass(1)
        assertEquals("it has stopped listening", 6, news)
    }
}
