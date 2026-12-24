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

    private fun exportOf(sources: String, layout: String = """{ "type": "text", "text": "x" }"""): Pair<WidgetTemplate, List<String>> {
        val export = Sharing.export("""{ "name": "T", "sources": { $sources }, "layout": $layout }""")
        return (TemplateParser.parse(export.json) as ParseResult.Valid).template to export.removed
    }

    @Test fun referencesToKeysAreSafeToShare() {
        val headers = mapOf("Authorization" to "Bearer {{ secret.github }}", "X-Api-Key" to "{{secret.other}}", "X-Mixed" to "abc{{ secret.github }}", "X-Word" to "hunter2 {{ secret.github }}")
        val json = headers.entries.joinToString { (name, value) -> "\"$name\": \"$value\"" }
        val (template, removed) = exportOf(""""a": { "type": "rest", "url": "https://a.example/?api_key={{ secret.k }}&token=abc", "headers": { $json } }""")
        val source = template.sources["a"] as RestSource
        assertEquals("https://a.example/?api_key={{ secret.k }}&token=YOUR_VALUE", source.url)
        assertEquals(headers + mapOf("X-Mixed" to "YOUR_VALUE", "X-Word" to "YOUR_VALUE"), source.headers)
        assertEquals(listOf("a: token in the URL", "a: X-Mixed header", "a: X-Word header"), removed)
    }

    @Test fun samplesFromPrivateSourcesStayBehind() {
        val (template, removed) = exportOf(
            """"open": { "type": "rest", "url": "https://a.example", "sample": { "x": 1 } },
               "bank": { "type": "rest", "url": "https://b.example", "headers": { "Authorization": "Bearer {{ secret.bank }}" }, "sample": { "balance": 1234 } },
               "news": { "type": "feed", "url": "https://me:pw@c.example/feed?token=abc" }""",
        )
        assertEquals(listOf(true, false), listOf("open", "bank").map { (template.sources[it] as RestSource).sample != null })
        assertEquals("https://c.example/feed?token=YOUR_VALUE", (template.sources["news"] as FeedSource).url)
        assertEquals(listOf("bank: sample", "news: sign-in in the URL", "news: token in the URL"), removed)
    }

    @Test fun picturesAndLinksCanHoldCredentialsToo() {
        val (template, removed) = exportOf(
            """"a": { "type": "static", "data": {} }""",
            """{ "type": "deck", "cards": [
                { "type": "photo", "image": "https://i.example/1.jpg?w=2&X-Amz-Signature=abc", "tap": "https://i.example/?id={{ $.a=='x' ? 1 : 2 }}&key={{ $.key }}" },
                { "type": "metric", "label": "L", "value": "?token=abc", "buttons": [{ "label": "Go", "tap": "https://i.example/?auth=abc" }] } ] }""",
        )
        val (photo, metric) = template.cards
        assertEquals("https://i.example/1.jpg?w=2&X-Amz-Signature=YOUR_VALUE", (photo as PhotoCard).image)
        assertEquals("https://i.example/?id={{ $.a=='x' ? 1 : 2 }}&key={{ $.key }}", photo.tap)
        assertEquals("https://i.example/?auth=YOUR_VALUE", (metric as MetricCard).buttons.single().tap)
        assertEquals("?token=abc", metric.value)
        assertEquals(listOf("photo: X-Amz-Signature in the URL", "link: auth in the URL"), removed)
    }

    @Test fun keysInThePathAreFoundToo() {
        fun shared(url: String) = exportOf(""""a": { "type": "rest", "url": "$url" }""").let { (template, removed) ->
            (template.sources["a"] as RestSource).url to removed
        }
        assertEquals("https://api.telegram.org/YOUR_VALUE/getMe?x=1" to listOf("a: key in the URL"), shared("https://api.telegram.org/bot123456789:AAF-example_Example0Example1/getMe?x=1"))
        listOf(
            "https://raw.githubusercontent.com/someone/widgets/main/MyFavouriteWidgets2026.json",
            "https://api.example.com/v1/users/6b1b36cbb04b41490bfc0ab2bfa26f86/prices",
            "https://api.telegram.org/bot{{ secret.telegram }}/getMe",
        ).forEach { assertEquals(it to emptyList<String>(), shared(it)) }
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
