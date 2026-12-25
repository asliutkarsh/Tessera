package dev.tessera.core.share

import dev.tessera.core.motion.Motion
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * A drawing inside an address, so that a widget can be sent without a server in between. A browser keeps what comes after
 * the `#` to itself. The page at that address and the button on it use the same text, which is raw DEFLATE as base64url.
 */
object ShareLink {
    private const val PAGE = "https://tessera-5hf.pages.dev/w/"

    /** No character takes more than three bytes in UTF-8. The four of an emoji count as two characters. */
    private const val MAX_BYTES = 3 * Motion.MAX_LENGTH

    /** What does not get any smaller is still a third longer in base64. */
    private const val MAX_PACKED = MAX_BYTES / 3 * 4 + 1_000

    fun address(packed: String) = "$PAGE#$packed"

    fun pack(json: String): String {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        try {
            deflater.setInput(json.toByteArray())
            deflater.finish()
            val packed = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            while (!deflater.finished()) packed.write(buffer, 0, deflater.deflate(buffer))
            return Base64.getUrlEncoder().withoutPadding().encodeToString(packed.toByteArray())
        } finally {
            deflater.end()
        }
    }

    /** The text that was packed, or null for something damaged. A few bytes can stand for gigabytes, so it stops at what a drawing may have. */
    fun unpack(packed: String): String? {
        if (packed.length > MAX_PACKED) return null
        val inflater = Inflater(true)
        try {
            val bytes = Base64.getUrlDecoder().decode(packed)
            // Without a header, some versions of zlib want to see one byte more than there is.
            inflater.setInput(bytes.copyOf(bytes.size + 1))
            val text = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                val isCutShort = count == 0 && !inflater.finished()
                if (isCutShort || text.size() + count > MAX_BYTES) return null
                text.write(buffer, 0, count)
            }
            // Nothing may follow, and if the extra byte was used up as well, the end is missing.
            if (inflater.remaining != 1) return null
            return text.toByteArray().decodeToString(throwOnInvalidSequence = true).takeIf { it.length <= Motion.MAX_LENGTH }
        } catch (_: IllegalArgumentException) {
            return null
        } catch (_: DataFormatException) {
            return null
        } catch (_: CharacterCodingException) {
            return null
        } finally {
            inflater.end()
        }
    }
}
