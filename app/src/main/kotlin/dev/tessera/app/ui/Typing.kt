package dev.tessera.app.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow

/**
 * The text of a field, which the field keeps itself. A field whose text goes away and comes back with every letter loses letters
 * while the phone is busy. This one only takes a text from outside that did not come from the field, such as a suggestion.
 *
 * It is not saved with the screen: what [text] says counts, and a key must not be written down.
 */
@Composable
fun rememberTyped(text: () -> String, onChange: (String) -> Unit): TextFieldState {
    val field = remember { TextFieldState(text()) }
    val outside by rememberUpdatedState(text)
    val change by rememberUpdatedState(onChange)
    LaunchedEffect(field) {
        // What both had last.
        var known = field.text.toString()
        snapshotFlow { field.text.toString() to outside() }.collect { (typed, given) ->
            if (given == known && typed != known) {
                change(typed)
                known = outside()
                // It may have been cut.
                if (known != typed) field.setTextAndPlaceCursorAtEnd(known)
            } else if (given != known) {
                known = given
                field.setTextAndPlaceCursorAtEnd(given)
            }
        }
    }
    return field
}
