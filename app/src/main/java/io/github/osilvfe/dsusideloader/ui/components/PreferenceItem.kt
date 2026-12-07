package io.github.osilvfe.dsusideloader.ui.components

import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

@Composable
fun PreferenceItem(
    title: String,
    description: String = "",
    icon: ImageVector? = null,
    onClick: (Boolean) -> Unit = {},
    isChecked: Boolean = false,
    showToggle: Boolean = false,
    isEnabled: Boolean = true,
) {
    ListItem(
        modifier = Modifier,
        onClick = { onClick(isChecked) },
        enabled = isEnabled,
        content = { Text(text = title) },
        supportingContent = if (description.isNotEmpty()) {
            { Text(text = description) }
        } else {
            null
        },
        leadingContent = if (icon != null) {
            {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                )
            }
        } else {
            null
        },
        trailingContent = if (showToggle) {
            {
                Switch(
                    checked = isChecked,
                    enabled = isEnabled,
                    onCheckedChange = { onClick(isChecked) },
                )
            }
        } else {
            null
        },
        colors = ListItemDefaults.colors(
            containerColor = Color.Transparent,
            disabledContainerColor = Color.Transparent,
        ),
    )
}
