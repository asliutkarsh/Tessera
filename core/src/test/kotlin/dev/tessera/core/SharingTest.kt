package dev.tessera.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.DeflaterOutputStream

class SharingTest {
    private val json = """{
      "name": "Private",
      "sources": {
        "api": {
          "type": "rest",
          "url": "https://me:hunter2@example.com/v1?api_key=abc123&keyword=gold&accessToken=zzz#top",
          "headers": { "Authorization": "Bearer s3cret", "x-custom": "s3cret2", "Accept": "application/json" }
        }
      },
      "layout": { "type": "text", "text": "{{ $.x }}" }
    }"""

    @Test fun exportRemovesCredentials() {
        val export = Sharing.export(json)
        listOf("hunter2", "abc123", "zzz", "s3cret").forEach { assertFalse(it, it in export.json) }
        assertTrue("https://example.com/v1?api_key=YOUR_VALUE&keyword=gold&accessToken=YOUR_VALUE#top" in export.json)
        assertTrue("application/json" in export.json)
        assertEquals(5, export.removed.size)

        val imported = TemplateParser.parse(export.json) as ParseResult.Valid
        assertEquals(3, imported.warnings.size)
    }

    @Test fun exportLeavesOthersAlone() {
        val plain = """{ "name": "T", "layout": { "type": "text", "text": "x" } }"""
        assertTrue(Sharing.export(plain).removed.isEmpty())
    }

    @Test fun themeEditsKeepTheRest() {
        val edited = Sharing.withTheme(json, Theme(mode = ThemeMode.OLED, radius = 8))
        val before = (TemplateParser.parse(json) as ParseResult.Valid).template
        val after = (TemplateParser.parse(edited) as ParseResult.Valid).template
        assertEquals(before.copy(theme = Theme(mode = ThemeMode.OLED, radius = 8)), after)
    }

    @Test fun photoEditsChangeTheFirstPhotoOnly() {
        val deck = """{ "name": "T", "layout": { "type": "deck", "cards": [
            { "type": "text", "text": "x" }, { "type": "photo", "image": "https://a.b/1" }, { "type": "photo", "image": "https://a.b/2" } ] } }"""
        val edited = (TemplateParser.parse(Sharing.withPhoto(deck, "local:me")) as ParseResult.Valid).template
        assertEquals(listOf("local:me", "https://a.b/2"), edited.cards.filterIsInstance<PhotoCard>().map { it.image })
    }

    @Test fun linksRoundTrip() {
        assertEquals(ImportLink.Inline(json), ImportLink.parse(ImportLink.create(json)))
        assertEquals(ImportLink.Remote("https://example.com/w.json?a=b"), ImportLink.parse("tessera://import?url=https%3A%2F%2Fexample.com%2Fw.json%3Fa%3Db"))
        assertEquals(ImportLink.Remote("https://example.com/w.json"), ImportLink.parse(" https://example.com/w.json "))
    }

    @Test fun badLinksAreRefused() {
        listOf("", "http://example.com", "tessera://other?url=https://a.b", "tessera://import", "tessera://import?url=http://a.b", "tessera://import?url=file:///x", "tessera://import?data=!!!")
            .forEach { assertNull(it, ImportLink.parse(it)) }
    }

    @Test fun linksCannotUnpackIntoHugeDocuments() {
        val bytes = ByteArrayOutputStream()
        DeflaterOutputStream(bytes).use { out -> repeat(1000) { out.write(ByteArray(10_000)) } }
        assertNull(ImportLink.parse("tessera://import?data=" + Base64.getUrlEncoder().encodeToString(bytes.toByteArray())))
    }
}
