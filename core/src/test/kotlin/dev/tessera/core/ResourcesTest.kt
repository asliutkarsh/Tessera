package dev.tessera.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The app that people install has other names and packages for its classes, so a path that begins at a class leads nowhere there. */
class ResourcesTest {
    @Test fun `files are asked for by their whole path`() {
        val calls = File("src/main/kotlin").walk().filter { it.extension == "kt" }
            .flatMap { file -> CALL.findAll(file.readText()).map { file.name to it.groupValues[1] } }.toList()
        assertTrue("Nothing asks for a file", calls.isNotEmpty())
        assertEquals(emptyList<Pair<String, String>>(), calls.filter { (_, path) -> !path.startsWith("/") || ResourcesTest::class.java.getResource(path) == null })
    }

    private companion object {
        val CALL = Regex("""getResource(?:AsStream)?\("([^"]*)"""")
    }
}
