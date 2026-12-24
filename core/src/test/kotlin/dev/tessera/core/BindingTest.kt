package dev.tessera.core

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.ZoneId
import java.util.Locale

class BindingTest {
    private val now = 1_700_000_000_000L // 2023-11-14T22:13:20Z
    private val format = FormatContext(Locale.US, ZoneId.of("UTC"), now)
    private val data = Json.parseToJsonElement(
        """{"n":1234.567,"s":"98.10","neg":-2.345,"big":999950,"zero":0,"t":"hello world","iso":"2023-11-14T20:13:20Z",
           "sec":1700000000,"day":"2023-11-10","list":[1,2,"3.5"],"empty":[],"null":null,"multi":"first\nsecond","ok":true}""",
    )
    private val scope = Scope(mapOf("api" to SourceSnapshot(data, now - 5 * 60_000)), "api")

    private fun render(text: String) = BoundText.parse(text).render(scope, format)

    @Test fun literalAndMixedText() {
        assertEquals("plain", render("plain"))
        assertEquals("", render(""))
        assertEquals("a 1234.567 b true", render("a {{ \$api.n }} b {{\$.ok}}"))
    }

    @Test fun missingValues() {
        assertEquals("—", render("{{ \$api.nope }}"))
        assertEquals("—", render("{{ \$api.null }}"))
        assertEquals("—", render("{{ \$api.empty }}"))
        assertEquals("—", render("{{ \$api.t | number }}"))
        assertEquals("n/a | none", render("{{ \$api.nope | default:'n/a | none' }}"))
        assertNull(BoundText.parse("x {{ \$api.nope }}").renderOrNull(scope, format))
    }

    @Test fun numbers() {
        assertEquals("1,234.57", render("{{ \$api.n | number }}"))
        assertEquals("1,235", render("{{ \$api.n | number:0 }}"))
        assertEquals("98.10", render("{{ \$api.s | number:2 }}"))
        assertEquals("$98.10", render("{{ \$api.s | currency:USD }}"))
        assertEquals("+98.1", render("{{ \$api.s | signed:1 }}"))
        assertEquals("-2.35", render("{{ \$api.neg | signed }}"))
        assertEquals("0.00", render("{{ \$api.zero | signed }}"))
        assertEquals("98%", render("{{ \$api.s | percent }}"))
        assertEquals("-234.5", render("{{ \$api.neg | mul:100 }}"))
        assertEquals("1M", render("{{ \$api.big | compact }}"))
        assertEquals("1.2K", render("{{ \$api.n | compact }}"))
        assertEquals("0", render("{{ \$api.zero | compact }}"))
    }

    @Test fun lists() {
        assertEquals("1, 2, 3.5", render("{{ \$api.list }}"))
        assertEquals("3", render("{{ \$api.list | count }}"))
        assertEquals("3", render("{{ \$api.list[*] | count }}"))
        assertEquals("0", render("{{ \$api.empty | count }}"))
        assertEquals("6.5", render("{{ \$api.list | sum }}"))
    }

    @Test fun text() {
        assertEquals("HELLO WORLD", render("{{ \$api.t | upper }}"))
        assertEquals("hello…", render("{{ \$api.t | truncate:7 }}"))
        assertEquals("hello world", render("{{ \$api.t | truncate:11 }}"))
        assertEquals("first", render("{{ \$api.multi | line }}"))
    }

    @Test fun times() {
        assertEquals("20:13", render("{{ \$api.iso | date:HH:mm }}"))
        assertEquals("Tue, 14 Nov", render("{{ \$api.sec | date:EEE, d MMM }}"))
        assertEquals("10 Nov", render("{{ \$api.day | date:d MMM }}"))
        assertEquals("2h ago", render("{{ \$api.iso | ago }}"))
        assertEquals("4d ago", render("{{ \$api.day | ago }}"))
        assertEquals("5m ago", render("{{ \$api@updated | ago }}"))
        assertEquals("22:08", render("{{ \$@updated | date:HH:mm }}"))
        assertEquals("—", render("{{ \$api.t | date:HH:mm }}"))
    }

    @Test fun syntaxErrors() {
        listOf(
            "{{ \$api.n", "{{ }}", "{{ api.n }}", "{{ \$api.n | nope }}", "{{ \$api.n | currency }}", "{{ \$api.n | currency:RUPEES }}",
            "{{ \$api.n | number:x }}", "{{ \$api.n | date }}", "{{ \$api.n | date:bogus }}", "{{ \$api.n | upper:1 }}", "{{ \$api.n | truncate:0 }}",
        ).forEach { assertThrows(it, BindingSyntaxException::class.java) { BoundText.parse(it) } }
    }
}
