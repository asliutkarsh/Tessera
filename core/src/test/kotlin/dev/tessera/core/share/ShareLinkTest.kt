package dev.tessera.core.share

import dev.tessera.core.motion.Motion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

class ShareLinkTest {
    private fun resource(name: String) = ShareLinkTest::class.java.getResource("/share/$name")!!.readText().trim()

    private fun packed(bytes: ByteArray, header: Boolean = false, times: Int = 1): String {
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out, Deflater(9, !header)).use { zip -> repeat(times) { zip.write(bytes) } }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
    }

    /** The page reads the same two files, so that both sides agree. Not every zlib packs to the same bytes, so only reading is compared. */
    @Test fun `the page and the app read the same link`() {
        val packed = resource("widget.packed.txt")
        assertEquals(resource("widget.json"), ShareLink.unpack(packed))
        assertTrue("it has the two letters in which base64url differs", '-' in packed && '_' in packed)
    }

    @Test fun `every widget survives the way there and back`() {
        listOf("cat", "mumbai", "scoreboard", "water").forEach { name ->
            val json = (SharedWidget.open(ShareLinkTest::class.java.getResource("/motions/$name.json")!!.readText()) as SharedWidget).json
            val packed = ShareLink.pack(json)
            assertTrue(Regex("[A-Za-z0-9_-]+").matches(packed))
            assertEquals(json, ShareLink.unpack(packed))
        }
        val large = "{" + "🦊é".repeat(Motion.MAX_LENGTH / 3 - 2) + "}"
        assertEquals("the largest that may be", large, ShareLink.unpack(ShareLink.pack(large)))
    }

    @Test fun `what is damaged is no widget`() {
        val packed = ShareLink.pack("""{"size":[170,170],"draw":[{"type":"circle","r":40,"fill":"#FFCC00"}]}""")
        (0 until packed.length - 1).forEach { assertNull("only $it characters of it", ShareLink.unpack(packed.take(it))) }
        listOf("", "?", "a b", "%7B%7D", "//////", "{}", packed + "AAAAAAAA", packed.replaceRange(3, 6, "___")).forEach { assertNull(it, ShareLink.unpack(it)) }
        assertNull("with the header of zlib", ShareLink.unpack(packed("{}".toByteArray(), header = true)))
        assertNull("not UTF-8", ShareLink.unpack(packed(byteArrayOf('{'.code.toByte(), 0xC3.toByte(), 0x28, '}'.code.toByte()))))
    }

    @Test fun `a small link does not become a huge text`() {
        // More than the memory of this test, if all of it were written down.
        assertNull(ShareLink.unpack(packed(ByteArray(1_000_000) { ' '.code.toByte() }, times = 700).also { assertTrue(it.length < 1_000_000) }))
        assertNull("one character more than a drawing may have", ShareLink.unpack(ShareLink.pack("x".repeat(Motion.MAX_LENGTH + 1))))
        assertNull(ShareLink.unpack("A".repeat(5_000_000)))
    }
}
