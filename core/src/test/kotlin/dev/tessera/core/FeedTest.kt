package dev.tessera.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedTest {
    private fun rss(item: String, before: String = "", prolog: String = "") =
        """$prolog<rss version="2.0" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:content="http://purl.org/rss/1.0/modules/content/"
            xmlns:media="http://search.yahoo.com/mrss/" xmlns:atom="http://www.w3.org/2005/Atom"><channel>$before<item>$item</item></channel></rss>"""

    private fun items(xml: String) = (Feed.toJson(xml)!!["items"] as JsonArray).map { it as JsonObject }
    private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.content
    private fun title(markup: String) = items(rss("<title>$markup</title>")).single().text("title")
    private fun date(text: String) = items(rss("<title>x</title><pubDate>$text</pubDate>")).single().text("date")

    @Test fun `reads RSS 2`() {
        val feed = Feed.toJson(
            """<?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:atom="http://www.w3.org/2005/Atom" xmlns:media="http://search.yahoo.com/mrss/" xmlns:dc="http://purl.org/dc/elements/1.1/">
            <channel>
              <atom:link href="https://news.example/rss" rel="self"/>
              <title>News &amp; views</title><link>https://news.example/</link>
              <image><title>Logo</title><link>https://img.example</link></image>
              <item>
                <media:title>Not this</media:title>
                <title><![CDATA[Tom & Jerry: "back"]]></title>
                <link>http://news.example/1</link>
                <description>&lt;p&gt;First&amp;nbsp;line.&lt;/p&gt;&lt;p&gt;Second &lt;b&gt;li&lt;/b&gt;ne.&lt;/p&gt;</description>
                <pubDate>Thu, 24 Dec 2026 10:05:00 +0530</pubDate>
                <dc:creator>Ada</dc:creator>
              </item>
              <item><guid>https://news.example/2</guid><description>Only words</description><author>sam@news.example (Sam)</author></item>
            </channel></rss>""",
        )
        assertEquals(
            Json.parseToJsonElement(
                """{"title":"News & views","link":"https://news.example/","items":[
                {"title":"Tom & Jerry: \"back\"","link":"https://news.example/1","date":"2026-12-24T10:05:00+05:30","summary":"First line. Second line.","author":"Ada"},
                {"title":"Only words","link":"https://news.example/2","summary":"Only words","author":"Sam"}]}""",
            ),
            feed,
        )
    }

    @Test fun `reads Atom`() {
        val feed = Feed.toJson(
            """<feed xmlns="http://www.w3.org/2005/Atom">
              <title>Releases</title><link rel="self" href="https://x.example/atom"/><link href="https://x.example"/>
              <author><name>Everyone</name></author>
              <entry>
                <source><title>Elsewhere</title><updated>2001-01-01T00:00:00Z</updated></source>
                <id>tag:x.example,2026:1</id><title type="html">v1 &amp;amp; v2</title>
                <link rel="enclosure" href="https://x.example/file.zip"/><link rel="alternate" type="text/html" href="https://x.example/1"/>
                <updated>2026-12-24T01:02:03.456Z</updated>
                <content type="xhtml"><div xmlns="http://www.w3.org/1999/xhtml"><p>One &amp;lt; two</p><p>a &lt; b</p><title>x</title></div></content>
                <author><name>Grace</name><email>g@x.example</email></author>
              </entry></feed>""",
        )
        assertEquals(
            Json.parseToJsonElement(
                """{"title":"Releases","link":"https://x.example","items":[{"title":"v1 & v2","link":"https://x.example/1",
                "date":"2026-12-24T01:02:03.456Z","summary":"One &lt; two a < b x","author":"Grace"}]}""",
            ),
            feed,
        )
    }

    @Test fun `reads RSS 1, where items stand next to the channel`() {
        val feed = Feed.toJson(
            """<rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#" xmlns="http://purl.org/rss/1.0/" xmlns:dc="http://purl.org/dc/elements/1.1/">
              <channel rdf:about="https://r.example"><title>R</title><link>https://r.example</link></channel>
              <item rdf:about="https://r.example/1"><title>One</title><link>https://r.example/1</link><dc:date>2026-12-24</dc:date></item></rdf:RDF>""",
        )
        assertEquals(Json.parseToJsonElement("""{"title":"R","link":"https://r.example","items":[{"title":"One","link":"https://r.example/1","date":"2026-12-24"}]}"""), feed)
    }

    @Test fun `never expands entities or opens other files`() {
        val bomb = """<!DOCTYPE rss [<!ENTITY a "ha"><!ENTITY b "&a;&a;&a;">]>"""
        assertNull(Feed.toJson(rss("<title>&b;</title>", prolog = bomb)))
        assertNull(Feed.toJson(rss("<title>&f;</title>", prolog = """<!DOCTYPE rss [<!ENTITY f SYSTEM "file:///etc/hostname">]>""")))
        assertNull(Feed.toJson(rss("<title>x</title>", prolog = """<!DOCTYPE rss [<!-- <rss> --><!ENTITY % p SYSTEM "file:///etc/hostname">%p;]>""")))
        val harmless = rss("<title>caf&eacute;</title>", prolog = """<!DOCTYPE rss PUBLIC "-//Netscape//DTD RSS 0.91//EN" "file:///no/such/file.dtd">""")
        assertEquals("café", items(harmless).single().text("title"))
        assertEquals("An article about them is fine", "Use <!ENTITY a> with care", title("<![CDATA[Use <!ENTITY a> with care]]>"))
    }

    @Test fun `other documents are not feeds`() {
        listOf("", "   ", "{}", "<html><body>Hi</body></html>", "<rss><channel>", "<svg xmlns='http://www.w3.org/2000/svg'/>", "plain").forEach { assertNull(it, Feed.toJson(it)) }
        assertNotNull(Feed.toJson("\n\n<rss><channel><title>\u0008Empty</title></channel></rss>"))
    }

    @Test fun `respects the encoding`() {
        fun title(bytes: ByteArray) = ((Feed.toJson(bytes)!!["items"] as JsonArray).single() as JsonObject).text("title")
        val item = rss("<title>Žluťoučký kůň €5</title>")
        assertEquals("Žluťoučký kůň €5", title(item.toByteArray()))
        assertEquals("Žluťoučký kůň €5", title(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + item.toByteArray()))
        assertEquals("Žluťoučký kůň €5", title("<?xml version='1.0' encoding='windows-1250'?>$item".toByteArray(charset("windows-1250"))))
        assertEquals("Žluťoučký kůň €5", title("""<?xml version="1.0" encoding="UTF-16"?>$item""".toByteArray(Charsets.UTF_16)))
        assertEquals("Žluťoučký kůň €5", title("""<?xml version="1.0" encoding="UTF-16"?>$item""".toByteArray(Charsets.UTF_16LE)))
        assertEquals("a wrong declaration", "Žluťoučký kůň €5", title("""<?xml version="1.0" encoding="utf-16"?>$item""".toByteArray()))
        assertEquals("é", title("""<?xml version="1.0" encoding="ISO-8859-1"?>${rss("<title>é</title>")}""".toByteArray(Charsets.ISO_8859_1)))
    }

    @Test fun `text is plain, whatever markup it came in`() {
        assertEquals("How List<String> works, 1 < 2", title("<![CDATA[How List<String> works, 1 < 2]]>"))
        assertEquals("a b", title("<![CDATA[<script>if (a<b) x()</script><!-- no --><div class='x'>a</div><br/>b<g-emoji alias=\"x\"></g-emoji>]]>"))
        assertEquals("It’s “it” é & … €", title("<![CDATA[It&#146;s &ldquo;it&rdquo; &eacute; &amp; &hellip; &#x20AC;]]>"))
        assertEquals("a &unknown; b", title("<![CDATA[a &unknown; b&#0;&#xD800;]]>"))
        val long = items(rss("<title>x</title><description>${"word ".repeat(400)}</description>")).single().text("summary")!!
        assertTrue(long, long.length in 280..300 && long.endsWith("word…"))
        val emoji = items(rss("<title>x</title><description>a${"😀".repeat(400)}</description>")).single().text("summary")!!
        assertEquals("a" + "😀".repeat(149) + "…", emoji)
    }

    @Test fun `reads the dates feeds really use`() {
        mapOf(
            "Thu, 24 Dec 2026 10:05:09 GMT" to "2026-12-24T10:05:09Z",
            "24 Dec 26 10:05 EST" to "2026-12-24T10:05:00-05:00",
            "Thursday, 3 December 2026 9:05:00 -0800" to "2026-12-03T09:05:00-08:00",
            "Mon, 24 Dec 2026 10:05:00 +00:00" to "2026-12-24T10:05:00Z",
            "2026-12-24T10:05:00+0530" to "2026-12-24T10:05:00+05:30",
            "2026-12-24 10:05:00" to "2026-12-24T10:05:00Z",
            "2026-12-24 10:05:00 +0100" to "2026-12-24T10:05:00+01:00",
            "2026-12-24" to "2026-12-24",
            "Thu, 32 Dec 2026 10:05:00 GMT" to null,
            "Thu, 24 Dez 2026 10:05:00 GMT" to null,
            "yesterday" to null,
        ).forEach { (text, expected) -> assertEquals(text, expected, date(text)) }
    }

    @Test fun `stops after 30 items`() {
        val many = "<rss><channel>" + (1..50).joinToString("") { "<item><title>$it</title></item>" } + "<broken"
        assertEquals((1..30).map { "$it" }, items(many).map { it.text("title") })
    }
}
