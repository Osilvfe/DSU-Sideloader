package io.github.osilvfe.dsusideloader.ui.cards.warnings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.osilvfe.dsusideloader.R
import io.github.osilvfe.dsusideloader.ui.components.SimpleCard
import io.github.osilvfe.dsusideloader.ui.components.buttons.PrimaryButton
import io.github.osilvfe.dsusideloader.ui.components.buttons.SecondaryButton

@Composable
fun RequiresLogPermissionCard(
    onClickGrant: () -> Unit,
    onClickRefuse: () -> Unit,
    failureMessage: String? = null,
) {
    SimpleCard(
        modifier = Modifier.fillMaxWidth(),
        cardTitle = stringResource(id = R.string.missing_permission),
        text = stringResource(id = R.string.missing_permission_description),
    ) {
        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            if (failureMessage != null) {
                Text(
                    text = failureMessage,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
            }
            Row {
                SecondaryButton(text = stringResource(id = R.string.refuse), onClick = onClickRefuse)
                Spacer(modifier = Modifier.padding(end = 8.dp))
                PrimaryButton(text = stringResource(id = R.string.grant), onClick = onClickGrant)
            }
        }
    }
}
