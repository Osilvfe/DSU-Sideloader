package io.github.osilvfe.dsusideloader.ui.screen.home

import android.content.Intent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import kotlin.system.exitProcess
import kotlinx.coroutines.flow.collectLatest
import io.github.osilvfe.dsusideloader.R
import io.github.osilvfe.dsusideloader.ui.cards.DsuInfoCard
import io.github.osilvfe.dsusideloader.ui.cards.ImageSizeCard
import io.github.osilvfe.dsusideloader.ui.cards.SlotCard
import io.github.osilvfe.dsusideloader.ui.cards.UserdataCard
import io.github.osilvfe.dsusideloader.ui.cards.installation.InstallationCard
import io.github.osilvfe.dsusideloader.ui.cards.warnings.GrantingPermissionCard
import io.github.osilvfe.dsusideloader.ui.cards.warnings.RequiresLogPermissionCard
import io.github.osilvfe.dsusideloader.ui.cards.warnings.SetupStorage
import io.github.osilvfe.dsusideloader.ui.cards.warnings.StorageWarningCard
import io.github.osilvfe.dsusideloader.ui.cards.warnings.UnlockedBootloaderCard
import io.github.osilvfe.dsusideloader.ui.cards.warnings.UnsupportedCard
import io.github.osilvfe.dsusideloader.ui.components.ApplicationScreen
import io.github.osilvfe.dsusideloader.ui.components.TopBar
import io.github.osilvfe.dsusideloader.ui.screen.Destinations
import io.github.osilvfe.dsusideloader.ui.sdialogs.CancelSheet
import io.github.osilvfe.dsusideloader.ui.sdialogs.ConfirmInstallationSheet
import io.github.osilvfe.dsusideloader.ui.sdialogs.DiscardDSUSheet
import io.github.osilvfe.dsusideloader.ui.sdialogs.ImageSizeWarningSheet
import io.github.osilvfe.dsusideloader.ui.sdialogs.ViewLogsBottomSheet
import io.github.osilvfe.dsusideloader.ui.util.KeepScreenOn
import io.github.osilvfe.dsusideloader.ui.util.launcherAcResult

object HomeLinks {
    const val DSU_LEARN_MORE = "https://developer.android.com/topic/dsu"
    const val DSU_DOCS = "https://source.android.com/devices/tech/ota/dynamic-system-updates"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Home(
    navigate: (String) -> Unit,
    homeViewModel: HomeViewModel = hiltViewModel(),
) {
    val uiState by homeViewModel.uiState.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current

    if (uiState.shouldKeepScreenOn) {
        KeepScreenOn()
    }

    // The file that a new installation or a slot update is made from. It belongs to the screen
    // because both the installation card and the slot card ask for it.
    val chooseFile = remember {
        Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "*/*"
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf(
                    "application/gzip",
                    "application/x-gzip",
                    "application/x-xz",
                    "application/zip",
                    "application/octet-stream",
                ),
            )
        }
    }
    val launcherSelectFile = launcherAcResult { homeViewModel.onFileSelectionResult(it) }
    // An update picks its own file: only when the pick was accepted does the confirmation open.
    val launcherUpdateFile = launcherAcResult {
        if (homeViewModel.onFileSelectionResult(it)) {
            homeViewModel.onClickUpdateSlot()
        }
    }
    val onClickSelectFile = { launcherSelectFile.launch(Intent.createChooser(chooseFile, "")) }

    LaunchedEffect(Unit) {
        homeViewModel.setupUserPreferences()
        homeViewModel.session.operationMode.collectLatest {
            homeViewModel.initialChecks()
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        homeViewModel.refreshDsuInstallationState()
    }

    ApplicationScreen(
        modifier = Modifier.padding(start = 10.dp, end = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        topBar = {
            TopBar(
                barTitle = stringResource(id = R.string.app_name),
                icon = Icons.Outlined.Settings,
                scrollBehavior = it,
                onClickIcon = { navigate(Destinations.Preferences) },
            )
        },
        content = {
            Box(modifier = Modifier.animateContentSize()) {
                when (uiState.additionalCard) {
                    AdditionalCardState.NO_DYNAMIC_PARTITIONS ->
                        UnsupportedCard(
                            onClickClose = { exitProcess(0) },
                            onClickContinueAnyway = { homeViewModel.overrideDynamicPartitionCheck() },
                        )

                    AdditionalCardState.SETUP_STORAGE ->
                        SetupStorage { homeViewModel.takeUriPermission(it) }

                    AdditionalCardState.UNAVAIABLE_STORAGE ->
                        StorageWarningCard(
                            minPercentageFreeStorage = homeViewModel.allocPercentageInt.toString(),
                            onClick = { homeViewModel.overrideUnavaiableStorage() },
                        )

                    AdditionalCardState.MISSING_READ_LOGS_PERMISSION ->
                        RequiresLogPermissionCard(
                            onClickGrant = { homeViewModel.grantReadLogs() },
                            onClickRefuse = { homeViewModel.refuseReadLogs() },
                        )

                    AdditionalCardState.READ_LOGS_PERMISSION_DENIED ->
                        RequiresLogPermissionCard(
                            onClickGrant = { homeViewModel.grantReadLogs() },
                            onClickRefuse = { homeViewModel.refuseReadLogs() },
                            failureMessage = stringResource(id = R.string.missing_permission_failed),
                        )

                    AdditionalCardState.READ_LOGS_PERMISSION_DENIED_BY_PERMISSION_MONITOR ->
                        RequiresLogPermissionCard(
                            onClickGrant = { homeViewModel.grantReadLogs() },
                            onClickRefuse = { homeViewModel.refuseReadLogs() },
                            failureMessage =
                                stringResource(id = R.string.missing_permission_failed_permission_monitor),
                        )

                    AdditionalCardState.GRANTING_READ_LOGS_PERMISSION ->
                        GrantingPermissionCard()

                    AdditionalCardState.BOOTLOADER_UNLOCKED_WARNING ->
                        UnlockedBootloaderCard { homeViewModel.onClickBootloaderUnlockedWarning() }

                    AdditionalCardState.NONE -> {}
                }
            }
            if (uiState.passedInitialChecks && uiState.additionalCard == AdditionalCardState.NONE) {
                InstallationCard(
                    uiState = uiState.installationCard,
                    onClickInstall = { homeViewModel.onClickInstall() },
                    onClickUpdateSlot = {
                        launcherUpdateFile.launch(Intent.createChooser(chooseFile, ""))
                    },
                    onClickUnmountSdCardAndRetry = { homeViewModel.onClickUnmountSdCardAndRetry() },
                    onClickSetSeLinuxPermissive = { homeViewModel.onClickSetSeLinuxPermissive() },
                    onClickRetryInstallation = { homeViewModel.onClickRetryInstallation() },
                    onClickClear = { homeViewModel.resetInstallationCard() },
                    onClickSelectFile = { onClickSelectFile() },
                    onClickCancelInstallation = { homeViewModel.onClickCancel() },
                    onClickDiscardInstalledGsiAndInstall = { homeViewModel.onClickDiscardGsiAndStartInstallation() },
                    onClickDiscardDsu = { homeViewModel.showDiscardSheet() },
                    onClickRebootToDynOS = { homeViewModel.onClickRebootToDynOS() },
                    onClickViewLogs = { homeViewModel.showLogsWarning() },
                    onClickViewCommands = { navigate(Destinations.ADBInstallation) },
                    minPercentageOfFreeStorage = homeViewModel.allocPercentageInt.toString(),
                )
                if (uiState.slotCard.isAvailable) {
                    SlotCard(
                        uiState = uiState.slotCard,
                        isInstalling = uiState.isInstallationRunning(),
                        onSelectSlot = { homeViewModel.onSelectSlot(it) },
                        onActivateSlot = { homeViewModel.onClickActivateSlot() },
                    )
                }
                UserdataCard(
                    isEnabled = uiState.isInstalling(),
                    uiState = uiState.userDataCard,
                    onCheckedChange = { homeViewModel.onCheckUserdataCard() },
                    onValueChange = { homeViewModel.updateUserdataSize(it) },
                )
                ImageSizeCard(
                    isEnabled = uiState.isInstalling(),
                    uiState = uiState.imageSizeCard,
                    onCheckedChange = { homeViewModel.onCheckImageSizeCard() },
                    onValueChange = { homeViewModel.updateImageSize(it) },
                )
                DsuInfoCard(
                    onClickViewDocs = { uriHandler.openUri(HomeLinks.DSU_DOCS) },
                    onClickLearnMore = { uriHandler.openUri(HomeLinks.DSU_LEARN_MORE) },
                )
            }
        },
    )

    when (uiState.sheetDisplay) {
        SheetDisplayState.CONFIRM_INSTALLATION ->
            ConfirmInstallationSheet(
                filename = homeViewModel.obtainSelectedFilename(),
                userdata = homeViewModel.session.userSelection.getUserDataSizeAsGB(),
                fileSize = homeViewModel.session.userSelection.userSelectedImageSize,
                updateTarget = homeViewModel.session.updateTarget?.id ?: "",
                onClickConfirm = { homeViewModel.onConfirmInstallationSheet() },
                onClickCancel = { homeViewModel.dismissSheet() },
            )

        SheetDisplayState.CANCEL_INSTALLATION ->
            CancelSheet(
                onClickConfirm = { homeViewModel.onClickCancelInstallationButton() },
                onClickCancel = { homeViewModel.dismissSheet() },
            )

        SheetDisplayState.IMAGESIZE_WARNING ->
            ImageSizeWarningSheet(
                onClickConfirm = { homeViewModel.dismissSheet() },
                onClickCancel = { homeViewModel.onCheckImageSizeCard() },
            )

        SheetDisplayState.DISCARD_DSU ->
            DiscardDSUSheet(
                onClickConfirm = { homeViewModel.onClickDiscardGsi() },
                onClickCancel = { homeViewModel.dismissSheet() },
            )

        SheetDisplayState.VIEW_LOGS ->
            ViewLogsBottomSheet(
                logs = uiState.installationLogs,
                onClickSaveLogs = { homeViewModel.saveLogs(it) },
                onDismiss = { homeViewModel.dismissSheet() },
            )

        SheetDisplayState.NONE -> {}
    }
}
