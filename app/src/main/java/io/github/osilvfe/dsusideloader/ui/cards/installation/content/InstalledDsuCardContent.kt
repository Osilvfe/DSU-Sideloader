package io.github.osilvfe.dsusideloader.ui.cards.installation.content

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.osilvfe.dsusideloader.R
import io.github.osilvfe.dsusideloader.ui.components.buttons.ActionButton
import io.github.osilvfe.dsusideloader.ui.components.buttons.ActionButtonRole
import io.github.osilvfe.dsusideloader.ui.components.buttons.PrimaryButton
import io.github.osilvfe.dsusideloader.ui.components.buttons.SecondaryButton

/**
 * The installation card while an installation is there: what can be done with it belongs next to
 * the state that explains it. Which slot holds it, and whether it is the one that boots next, stays
 * on the slot card.
 *
 * The update is only offered when it can run: replacing the images of an installation goes through
 * gsid's image service, which it hands to root alone.
 */
@Composable
fun InstalledDsuCardContent(
    text: String,
    onClickRemove: () -> Unit,
    onClickUpdate: () -> Unit,
    onClickReboot: () -> Unit,
    isUpdateAvailable: Boolean = true,
) {
    Text(text = text)
    Spacer(modifier = Modifier.padding(top = 4.dp))
    Row {
        Spacer(modifier = Modifier.weight(1F))
        ActionButton(
            text = stringResource(id = R.string.discard),
            role = ActionButtonRole.Error,
            onClick = onClickRemove,
        )
        if (isUpdateAvailable) {
            Spacer(modifier = Modifier.padding(end = 6.dp))
            SecondaryButton(
                text = stringResource(id = R.string.dsu_update),
                onClick = onClickUpdate,
            )
        }
        Spacer(modifier = Modifier.padding(end = 6.dp))
        PrimaryButton(
            text = stringResource(id = R.string.reboot_into_dsu),
            onClick = onClickReboot,
        )
    }
}
