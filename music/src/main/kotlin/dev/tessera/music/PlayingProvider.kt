package dev.tessera.music

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Process

/**
 * Tells Tessera what plays, as one row. There is none while nothing plays, and no answer at all while this app may not know.
 * The two apps are updated one by one, so a column can be added, but none may change or go.
 */
class PlayingProvider : ContentProvider() {
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor? {
        val context = context!!
        // The permission is gone for as long as the app that declared it is, and then another app could declare a weaker one.
        if (context.packageManager.checkSignatures(Binder.getCallingUid(), Process.myUid()) != PackageManager.SIGNATURE_MATCH) throw SecurityException("Only for Tessera")
        val sessions = context.sessions() ?: return null
        return MatrixCursor(arrayOf("title", "artist", "album", "app", "playing", "position", "length", "speed", "cover")).apply {
            Playing.of(sessions)?.run {
                addRow(arrayOf(title, artist, album, app, if (pace.isPlaying) 1 else 0, pace.position, length, pace.speed, cover))
            }
        }
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
}
