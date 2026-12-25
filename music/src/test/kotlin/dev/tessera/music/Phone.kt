package dev.tessera.music

import android.app.Application
import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowApplicationPackageManager
import org.robolectric.shadows.ShadowMediaController
import org.robolectric.shadows.ShadowMediaSessionManager

@Implements(MediaController::class)
class ShadowPlayer : ShadowMediaController() {
    var name = ""

    @Implementation fun getPackageName() = name
}

/** Says no to an app without access to notifications, as Android does. */
@Implements(MediaSessionManager::class)
class ShadowSessions : ShadowMediaSessionManager() {
    var isAllowed = true

    @Implementation override fun getActiveSessions(listener: ComponentName?): List<MediaController> =
        if (isAllowed) super.getActiveSessions(listener) else throw SecurityException("Missing permission to control media.")
}

/** Every other app was signed by somebody else. */
@Implements(className = "android.app.ApplicationPackageManager", isInAndroidSdk = false)
class ShadowSignatures : ShadowApplicationPackageManager() {
    @Implementation override fun checkSignatures(uid1: Int, uid2: Int) = if (uid1 == uid2) PackageManager.SIGNATURE_MATCH else PackageManager.SIGNATURE_NO_MATCH
}

val app: Application get() = RuntimeEnvironment.getApplication()

val sessions: ShadowSessions get() = Shadow.extract(app.getSystemService(MediaSessionManager::class.java))

/** An app that plays something. */
class Player(name: String) {
    val controller = MediaController(app, MediaSession(app, name).sessionToken)
    private val shadow = Shadow.extract<ShadowPlayer>(controller).also { it.name = name }

    fun song(title: String?, artist: String? = null, album: String? = null, length: Long = 200_000, cover: Bitmap? = null) = apply {
        val data = MediaMetadata.Builder().putLong(MediaMetadata.METADATA_KEY_DURATION, length)
        title?.let { data.putString(MediaMetadata.METADATA_KEY_TITLE, it) }
        artist?.let { data.putString(MediaMetadata.METADATA_KEY_ARTIST, it) }
        album?.let { data.putString(MediaMetadata.METADATA_KEY_ALBUM, it) }
        cover?.let { data.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
        data.build().let { shadow.setMetadata(it); shadow.executeOnMetadataChanged(it) }
    }

    fun state(state: Int, position: Long = 0, speed: Float = 1f) = apply {
        PlaybackState.Builder().setState(state, position, speed).build().let { shadow.setPlaybackState(it); shadow.executeOnPlaybackStateChanged(it) }
    }

    fun plays(position: Long = 0, speed: Float = 1f) = state(PlaybackState.STATE_PLAYING, position, speed)
    fun pauses(position: Long = 0) = state(PlaybackState.STATE_PAUSED, position, 0f)
}

/** What Tessera has been told so far. */
val news: Int get() = shadowOf(app).broadcastIntents.count { it.action == "dev.tessera.action.MUSIC_CHANGED" && it.`package` == "dev.tessera.app" }
