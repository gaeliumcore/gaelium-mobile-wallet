package io.gaelium.wallet.ui.common

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import io.gaelium.wallet.ui.theme.GaeliumGrey
import kotlinx.coroutines.delay

/**
 * Password field with toggle-eye icon and peek-last-character behavior.
 *
 * **Peek**: when the user types a single character, it stays visible for
 * [PEEK_DURATION_MS] ms before turning into a dot. If a new character is
 * typed before the timeout, the previous one becomes a dot immediately and
 * the new one takes over. Pasting multiple characters at once does NOT
 * trigger peek (all chars go straight to dots).
 *
 * **Toggle eye**: an [IconButton] in [trailingIcon] lets the user reveal
 * or hide the full password. While revealed, peek is effectively bypassed.
 */
private const val PEEK_DURATION_MS = 1500L

@Composable
fun PasswordTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: TextFieldColors,
) {
    var showPassword by remember { mutableStateOf(false) }
    var peekIndex by remember { mutableIntStateOf(-1) }
    var peekTrigger by remember { mutableLongStateOf(0L) }

    // Hide peek after timeout.
    LaunchedEffect(peekTrigger) {
        if (peekTrigger > 0L) {
            delay(PEEK_DURATION_MS)
            peekIndex = -1
        }
    }

    val transformation = when {
        showPassword -> VisualTransformation.None
        peekIndex >= 0 -> PeekPasswordTransformation(peekIndex)
        else -> PasswordVisualTransformation()
    }

    OutlinedTextField(
        value = value,
        onValueChange = { newValue ->
            // Peek only on single-character append (typing, not paste).
            if (newValue.length == value.length + 1) {
                peekIndex = newValue.length - 1
                peekTrigger = System.nanoTime()
            } else {
                peekIndex = -1
            }
            onValueChange(newValue)
        },
        label = label,
        singleLine = true,
        enabled = enabled,
        visualTransformation = transformation,
        trailingIcon = {
            IconButton(onClick = { showPassword = !showPassword }) {
                Icon(
                    imageVector = if (showPassword) Icons.Filled.VisibilityOff
                        else Icons.Filled.Visibility,
                    contentDescription = if (showPassword) "Hide password"
                        else "Show password",
                    tint = GaeliumGrey,
                )
            }
        },
        modifier = modifier,
        colors = colors,
    )
}

/**
 * [VisualTransformation] that masks all characters as dots except the
 * character at [peekIndex], which remains in clear text.
 */
private class PeekPasswordTransformation(
    private val peekIndex: Int,
) : VisualTransformation {

    override fun filter(text: AnnotatedString): TransformedText {
        val masked = AnnotatedString(
            buildString {
                text.forEachIndexed { i, c ->
                    append(if (i == peekIndex) c else '\u2022')
                }
            },
        )
        return TransformedText(masked, OffsetMapping.Identity)
    }
}
