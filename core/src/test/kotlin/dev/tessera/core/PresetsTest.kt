package dev.tessera.core

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.util.Locale

/** The presets and the gallery are what most templates start from, so they have to be right by themselves. */
class PresetsTest {
    private val presets = File("../app/src/main/assets/presets").listFiles()!!.sorted()
    private val gallery = File("../gallery/widgets").listFiles()!!.sorted()
    private val format = FormatContext(Locale.US, ZoneId.systemDefault(), System.currentTimeMillis())

    @Test fun `every preset is valid and complete before anything is fetched`() {
        assertTrue(presets.isNotEmpty())
        for (preset in presets) check(preset.name, preset.readText())
    }

    @Test fun `every widget in the gallery is as well, and says who made it`() {
        for (file in gallery) {
            val entry = TemplateParser.json.parseToJsonElement(file.readText()).jsonObject
            assertEquals(file.name, setOf("author", "template"), entry.keys)
            val json = entry.getValue("template").toString()
            assertEquals("${file.name} has something in it that sharing takes out", emptyList<Any>(), Sharing.export(json).removed)
            check(file.name, json)
        }
    }

    @Test fun `the gallery that the app downloads is up to date`() {
        val index = File("../gallery/index.json").readText()
        val expected = gallery.map { TemplateParser.json.parseToJsonElement(it.readText()) }
        assertEquals("Run ./gradlew galleryIndex", expected, TemplateParser.json.parseToJsonElement(index).jsonObject["widgets"]!!.jsonArray.toList())
        assertEquals(expected.size, GalleryIndex.parse(index)?.size)
    }

    private fun check(name: String, json: String) {
        val parsed = TemplateParser.parse(json)
        assertTrue("$name: $parsed", parsed is ParseResult.Valid)
        parsed as ParseResult.Valid
        assertEquals(name, emptyList<Any>(), parsed.warnings)

        val shown = Renderer.render(parsed.template, emptyMap(), format, useSamples = true).toString()
        assertTrue("$name: $shown", BoundText.MISSING !in shown)
        val samples = parsed.template.sources.mapNotNull { (source, it) -> it.sampleData?.let { source to SourceSnapshot(it, format.now) } }
        for (alert in Alerts.check("", parsed.template, samples.toMap(), format)) {
            assertTrue("$name: $alert", alert.active != null && BoundText.MISSING !in alert.message)
        }
    }
}
