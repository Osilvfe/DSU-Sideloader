package io.github.osilvfe.dsusideloader.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileSelectionBox(
    modifier: Modifier = Modifier,
    isReadOnly: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions(),
    isEnabled: Boolean,
    isError: Boolean,
    textFieldTitle: String,
    textFieldValue: String,
    onValueChange: (String) -> Unit = {},
    /**
     * Turns the whole field into one button. A read-only text field only reports presses for as
     * long as the finger is down, so a plain tap on it does not open anything unless the tap
     * lands on a clickable surface on top of it.
     */
    onClick: (() -> Unit)? = null,
) {
    Box(modifier = modifier) {
        OutlinedTextField(
            modifier = Modifier.fillMaxWidth(),
            value = textFieldValue,
            placeholder = { Text(text = "") },
            onValueChange = onValueChange,
            enabled = isEnabled,
            isError = isError,
            singleLine = true,
            readOnly = isReadOnly,
            keyboardOptions = keyboardOptions,
            label = { Text(text = textFieldTitle) },
        )
        if (onClick != null) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clickable(
                        enabled = isEnabled,
                        onClick = onClick,
                    ),
            )
        }
    }
}
