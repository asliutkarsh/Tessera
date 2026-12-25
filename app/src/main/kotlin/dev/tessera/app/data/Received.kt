package dev.tessera.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import dev.tessera.core.motion.Motion
import dev.tessera.core.share.ShareLink
import dev.tessera.core.share.SharedWidget
import dev.tessera.core.share.Unreadable
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What was in a link or a file that somebody sent: a [widget], or else the [problem] in words for the user. */
class Received(val widget: SharedWidget? = null, val problem: String? = null)

/** Where the widget is that this [intent] brings, if it brings one. */
fun addressOfWidget(intent: Intent): Uri? {
    // The list of recent apps sends the last one again.
    if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
    if (intent.action == Intent.ACTION_SEND) return intent.stream?.takeIf { it.scheme == "content" }
    return intent.data?.takeIf { it.scheme == "https" || it.scheme == "content" || it.scheme == "tessera" && it.host == "w" }
}

private val Intent.stream: Uri?
    get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
    else @Suppress("DEPRECATION") getParcelableExtra(Intent.EXTRA_STREAM)

/** Reads a widget from a link or a file. A link has everything in it, so nothing is asked of the network. */
suspend fun receive(context: Context, address: Uri): Received = withContext(Dispatchers.IO) {
    val isLink = address.scheme != "content"
    val text = if (isLink) unpack(address) else {
        val bytes = try {
            context.contentResolver.openInputStream(address)?.use { it.read(MAX_BYTES + 1) }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } ?: return@withContext Received(problem = "This file could not be opened. Save it on your phone first, and open it from there.")
        if (bytes.startsWith("PK")) return@withContext Received(problem = "This looks like a backup. To bring back what is in it, choose “Restore from a file” in the settings.")
        bytes.takeIf { it.size <= MAX_BYTES }?.decodeToString()
    }
    when (val opened = text?.let(SharedWidget::open) ?: Unreadable.DAMAGED) {
        is SharedWidget -> Received(opened)
        Unreadable.DAMAGED -> Received(
            problem = if (isLink) "The link is damaged or not complete. Copy all of it, or ask for it again." else "There is no widget in this file, or a part of it is missing.",
        )
        Unreadable.TOO_NEW -> Received(problem = "This widget needs a newer version of Tessera. Update the app and open it again.")
        Unreadable.TELLS_TOO_MUCH -> Received(problem = "A tap on this widget would pass on something from your phone to a web page, so Tessera does not open it.")
    }
}

private fun unpack(address: Uri): String? {
    val packed = if (address.scheme == "https") address.encodedFragment else address.takeIf(Uri::isHierarchical)?.getQueryParameter("d")
    // Some apps take the full stop after a link for a part of it.
    return packed?.let { PACKED.matchAt(it, 0) }?.let { ShareLink.unpack(it.value) }
}

private fun InputStream.read(limit: Int): ByteArray {
    val all = ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    while (all.size() < limit) {
        val count = read(buffer)
        if (count < 0) break
        all.write(buffer, 0, count)
    }
    return all.toByteArray()
}

private fun ByteArray.startsWith(text: String) = size >= text.length && text.indices.all { this[it] == text[it].code.toByte() }

/** A character takes up to three bytes. */
private const val MAX_BYTES = 3 * Motion.MAX_LENGTH
private val PACKED = Regex("[A-Za-z0-9_-]+")
