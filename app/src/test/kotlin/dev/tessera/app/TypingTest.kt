package dev.tessera.app

import androidx.activity.compose.setContent
import androidx.compose.material3.TextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performTextInput
import dev.tessera.app.ui.MainActivity
import dev.tessera.app.ui.rememberTyped
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TypingTest {
    @get:Rule(order = 0) val phone = PhoneRule()
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()

    private var text by mutableStateOf("")
    private val heard = mutableListOf<String>()
    private val field get() = rule.onNode(hasSetTextAction())

    @Before fun show() = rule.runOnUiThread {
        rule.activity.setContent { TextField(rememberTyped({ text }) { heard += it; text = it.take(12) }) }
    }

    @Test fun `what is typed arrives, letter by letter`() {
        "a cat".forEach { field.performTextInput("$it") }
        field.assertTextEquals("a cat")
        assertEquals("a cat", text)
        assertEquals(listOf("a", "a ", "a c", "a ca", "a cat"), heard)
    }

    @Test fun `a suggestion replaces it, and typing goes on behind it`() {
        field.performTextInput("a cat")
        rule.runOnIdle { text = "a clock" }
        field.assertTextEquals("a clock")
        field.performTextInput("!")
        field.assertTextEquals("a clock!")
        assertEquals("a clock!", text)
        assertEquals("The suggestion is not reported as typed", listOf("a cat", "a clock!"), heard)
    }

    @Test fun `it is empty again after sending`() {
        field.performTextInput("a cat")
        rule.runOnIdle { text = "" }
        field.assertTextEquals("")
        field.performTextInput("a cat")
        field.assertTextEquals("a cat")
        assertEquals("a cat", text)
    }

    @Test fun `what is too long is cut in the field too`() {
        field.performTextInput("a cat that sleeps")
        field.assertTextEquals("a cat that s")
        field.performTextInput("x")
        field.assertTextEquals("a cat that s")
        assertEquals("a cat that s", text)
    }
}
