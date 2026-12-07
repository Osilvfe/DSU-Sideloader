package io.github.osilvfe.dsusideloader.ui.components.buttons

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Material 3 button hierarchy.
 */
enum class ActionButtonRole {
    Filled,
    Tonal,
    Outlined,
    Text,
    Error,
}

@Composable
fun ActionButton(
    modifier: Modifier = Modifier,
    text: String,
    onClick: () -> Unit,
    role: ActionButtonRole = ActionButtonRole.Filled,
    isEnabled: Boolean = true,
    content: @Composable RowScope.() -> Unit = {},
) {
    val label: @Composable RowScope.() -> Unit = {
        Text(text = text)
        content()
    }

    when (role) {
        ActionButtonRole.Filled -> Button(
            modifier = modifier,
            onClick = onClick,
            enabled = isEnabled,
            content = label,
        )

        ActionButtonRole.Tonal -> FilledTonalButton(
            modifier = modifier,
            onClick = onClick,
            enabled = isEnabled,
            content = label,
        )

        ActionButtonRole.Outlined -> OutlinedButton(
            modifier = modifier,
            onClick = onClick,
            enabled = isEnabled,
            content = label,
        )

        ActionButtonRole.Text -> TextButton(
            modifier = modifier,
            onClick = onClick,
            enabled = isEnabled,
            content = label,
        )

        ActionButtonRole.Error -> Button(
            modifier = modifier,
            onClick = onClick,
            enabled = isEnabled,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
            ),
            content = label,
        )
    }
}
