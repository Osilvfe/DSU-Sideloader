package io.github.osilvfe.dsusideloader.ui.sdialogs

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.osilvfe.dsusideloader.R
import io.github.osilvfe.dsusideloader.model.DSUConstants
import io.github.osilvfe.dsusideloader.ui.components.DialogItem
import io.github.osilvfe.dsusideloader.ui.components.DialogLikeBottomSheet

@Composable
fun ConfirmInstallationSheet(
    filename: String,
    userdata: String,
    fileSize: Long,
    /**
     * The installation the package updates in place and keeps the data of, as the id gsid knows
     * it by; empty when the package is installed instead.
     */
    updateTarget: String = "",
    onClickConfirm: () -> Unit,
    onClickCancel: () -> Unit,
) {
    DialogLikeBottomSheet(
        title = stringResource(id = R.string.proceed_installation),
        icon = Icons.Outlined.InstallMobile,
        text = if (updateTarget.isEmpty()) {
            stringResource(id = R.string.proceed_installation_description)
        } else {
            stringResource(id = R.string.dsu_update_notice, updateTarget)
        },
        content = {
            Spacer(modifier = Modifier.padding(4.dp))
            if (updateTarget.isNotEmpty()) {
                DialogItem(
                    icon = Icons.Outlined.Storage,
                    title = "${stringResource(id = R.string.dsu_update)}:",
                    text = updateTarget,
                    textColor = MaterialTheme.colorScheme.onBackground,
                )
            }
            DialogItem(
                icon = Icons.AutoMirrored.Outlined.InsertDriveFile,
                title = "${stringResource(id = R.string.selected_file)}:",
                text = filename,
                textColor = MaterialTheme.colorScheme.onBackground,
            )
            // An update keeps the userdata of the installation, so the size below does not apply.
            if (updateTarget.isEmpty()) {
                DialogItem(
                    icon = Icons.Outlined.Storage,
                    title = "${stringResource(id = R.string.userdata_size)}:",
                    text = "${userdata}GB",
                    textColor = MaterialTheme.colorScheme.onBackground,
                )
            }
            if (fileSize != DSUConstants.DEFAULT_IMAGE_SIZE) {
                DialogItem(
                    icon = Icons.AutoMirrored.Outlined.Article,
                    title = "${stringResource(id = R.string.image_size)}:",
                    text = "${fileSize}b",
                    textColor = MaterialTheme.colorScheme.onBackground,
                )
            }
        },
        confirmText = stringResource(id = R.string.proceed),
        cancelText = stringResource(id = R.string.cancel),
        onClickConfirm = { onClickConfirm() },
        onClickCancel = { onClickCancel() },
    )
}
