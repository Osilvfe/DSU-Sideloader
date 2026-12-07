package io.github.osilvfe.dsusideloader.ui.components.buttons

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
fun SecondaryButton(
    modifier: Modifier = Modifier,
    text: String,
    onClick: () -> Unit,
    isEnabled: Boolean = true,
) {
    ActionButton(
        modifier = modifier,
        text = text,
        onClick = onClick,
        role = ActionButtonRole.Outlined,
        isEnabled = isEnabled,
    )
}
