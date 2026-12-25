package dev.tessera.core.share

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class BackupTest {
    @get:Rule val folder = TemporaryFolder()

    private val drawing = """{ "name": "Tea \u2615", "size": [170, 170], "draw": [] }"""
    private val id = "6f9619ff-8b86-4d01-b42d-00cf4fc964ff"
    private val photo = "11111111-2222-4333-8444-555555555555.jpg"
    private val bytes = ByteArray(200_000) { (it * 31 % 251).toByte() }
    private val copy = SavedCopy(
        id, drawing, 1_760_000_000_123, listOf(drawing.replace("Tea", "Milk")), mapOf("0/cups" to mapOf("2026-06-10" to 3.3000000000000003, "1970-01-01" to 1e9)),
        mapOf("pics" to """["photo:$photo","photo:gone.jpg","photo:../../databases/tessera.db"]""", "todo" to """[{"text":"Milk 🦊","done":true}]"""),
    )

    private fun file(write: (File) -> Unit) = folder.newFile().also(write)
    private fun zip(vararg entries: Pair<String, ByteArray>) = file { file ->
        ZipOutputStream(file.outputStream()).use { zip -> entries.forEach { (name, content) -> zip.putNextEntry(ZipEntry(name)); zip.write(content); zip.closeEntry() } }
    }

    private fun backup(vararg widgets: SavedCopy) = file { file -> Backup(widgets.asList(), mapOf("2026-06-10" to 8000.0)).write(file.outputStream()) { name -> bytes.inputStream().takeIf { name == photo } } }

    private fun problem(file: File, keep: (String, ByteArray) -> Unit = { _, _ -> }) = assertThrows(Backup.UnreadableException::class.java) { Backup.read(file, keep) }.problem

    @Test fun `everything comes back exactly`() {
        val photos = mutableMapOf<String, ByteArray>()
        val file = backup(copy)
        val read = Backup.read(file) { name, photo -> photos[name] = photo }
        val back = read.widgets.single().checked()!!
        assertEquals(copy.json to copy.versions, back.json to back.versions)
        assertEquals(copy.id to copy.updatedAt, back.id to back.updatedAt)
        assertEquals(copy.counts, back.counts)
        assertEquals(copy.answers, back.answers)
        assertEquals(mapOf("2026-06-10" to 8000.0), read.steps)
        assertEquals("only what is a photo of the app was looked for", setOf(photo), photos.keys)
        assertArrayEquals(bytes, photos[photo])
        assertEquals(listOf("backup.json", "photos/$photo"), ZipFile(file).use { zip -> zip.entries().toList().map { it.name } })
    }

    @Test fun `half a file, a damaged one and something else are told apart`() {
        val whole = backup(copy).readBytes()
        listOf(whole.size - 1, whole.size - 40, whole.size / 2, 100, 3).forEach { length -> assertEquals("$length", Backup.Problem.DAMAGED, problem(file { it.writeBytes(whole.copyOf(length)) })) }
        val changed = whole.copyOf().also { it[whole.size / 2] = (it[whole.size / 2] + 1).toByte() }
        assertEquals("one byte of a photo is different", Backup.Problem.DAMAGED, problem(file { it.writeBytes(changed) }))
        assertEquals(Backup.Problem.DAMAGED, problem(zip("backup.json" to "{ \"widgets\": [".toByteArray())))
        assertEquals(Backup.Problem.DAMAGED, problem(zip("backup.json" to "[".repeat(1_000_000).toByteArray())))
        assertEquals(Backup.Problem.NO_BACKUP, problem(zip("word/document.xml" to byteArrayOf(1))))
        assertEquals(Backup.Problem.NO_BACKUP, problem(file { it.writeText(drawing) }))
        assertEquals(Backup.Problem.NO_BACKUP, problem(file { }))
        assertEquals("whatever else it says", Backup.Problem.TOO_NEW, problem(zip("backup.json" to """{ "widgets": { "a": 1 }, "version": 2 }""".toByteArray())))
    }

    @Test fun `it does not fill the memory or leave the folder`() {
        fun pictures(name: String) = """{ "version": 1, "widgets": [ { "id": "$id", "json": "{}", "updatedAt": 1, "answers": { "a": "[\"photo:$name\"]" } } ] }""".toByteArray()
        assertEquals(Backup.Problem.DAMAGED, problem(zip("backup.json" to pictures("a.jpg"), "photos/a.jpg" to ByteArray(30_000_000))))
        assertEquals(Backup.Problem.DAMAGED, problem(zip("backup.json" to """{ "version": 1, "widgets": [], "x": "${" ".repeat(60_000_000)}" }""".toByteArray())))
        listOf("../a.jpg", "a/../../a.jpg", "/a.jpg", "a.jpg/", "..", "a.dex").forEach { name ->
            Backup.read(zip("backup.json" to pictures(name), "photos/a.jpg" to bytes, "../a.jpg" to bytes, "photos/../../a.jpg" to bytes)) { kept, _ -> throw AssertionError("$kept for $name") }
        }
    }

    @Test fun `what the app could not work with is left out`() {
        fun copy(id: String = this.id, json: String = drawing) = SavedCopy(id, json, 1)
        listOf(copy(id = "%"), copy(id = "a/b"), copy(id = "@steps"), copy(json = "{}"), copy(json = drawing.replace("\"draw\"", "\"data\": { \"a\": { \"type\": \"smell\" } }, \"draw\""))).forEach { assertNull(it.id, it.checked()) }
        val odd = SavedCopy(
            id, drawing, 1, listOf("{}", drawing), mapOf("cups" to mapOf("yesterday" to 1.0, "2026-13-01" to 1.0, "+2026-06-10" to 1.0, "2026-06-10" to 2.0)),
            mapOf("deep" to "[".repeat(5_000) + "]".repeat(5_000), "broken" to "[", "fine" to "\"yes\"", "large" to "\"${"x".repeat(300_000)}\""),
        ).checked()!!
        assertEquals(listOf(drawing), odd.versions)
        assertEquals(mapOf("cups" to mapOf("2026-06-10" to 2.0)), odd.counts)
        assertEquals(setOf("fine"), odd.answers.keys)
        assertFalse(SavedCopy.checked(mapOf("2026-06-10" to Double.NaN)).isNotEmpty())
        assertTrue(SavedCopy.checked(mapOf("2026-06-10" to 0.0)).isNotEmpty())
    }
}
