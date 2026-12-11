package io.github.osilvfe.dsusideloader.ui.screen.home

import io.github.osilvfe.dsusideloader.model.DsuSlots
import io.github.osilvfe.dsusideloader.preparation.InstallationStep

data class InstallationCardState(
    val installationStep: InstallationStep = InstallationStep.NOT_INSTALLING,
    val isTextFieldEnabled: Boolean = true,
    val isInstallable: Boolean = false,
    val isError: Boolean = false,
    val text: String = "",
    val errorText: String = "",
    val isProgressBarIndeterminate: Boolean = false,
    val installationProgress: Float = 0F,
    val currentPartitionText: String = "",
    /**
     * True when the installation that is there can be updated in place: gsid only hands out the
     * image service an update goes through to root.
     */
    val isUpdateAvailable: Boolean = false,
)

data class SlotCardState(
    /** Slots are a root-only feature: gsid only lists the installations for uid 0. */
    val isAvailable: Boolean = false,
    val activeSlot: String = "",
    /** Slots gsid reports as holding an installation. */
    val installedSlots: List<String> = emptyList(),
    val slots: List<String> = emptyList(),
    val selectedSlot: String = DsuSlots.DEFAULT,
)

data class UserDataCardState(
    val isSelected: Boolean = false,
    val isError: Boolean = false,
    val text: String = "",
    val maximumAllowed: Int = 0,
)

data class ImageSizeCardState(
    val isSelected: Boolean = false,
    val text: String = "",
)

enum class AdditionalCardState {
    NONE,
    SETUP_STORAGE,
    UNAVAIABLE_STORAGE,
    NO_DYNAMIC_PARTITIONS,
    MISSING_READ_LOGS_PERMISSION,
    GRANTING_READ_LOGS_PERMISSION,
    READ_LOGS_PERMISSION_DENIED,
    READ_LOGS_PERMISSION_DENIED_BY_PERMISSION_MONITOR,
    BOOTLOADER_UNLOCKED_WARNING,
}

enum class SheetDisplayState {
    NONE,
    IMAGESIZE_WARNING,
    CONFIRM_INSTALLATION,
    CANCEL_INSTALLATION,
    DISCARD_DSU,
    VIEW_LOGS,
}

data class HomeUiState(
    val installationCard: InstallationCardState = InstallationCardState(),
    val slotCard: SlotCardState = SlotCardState(),
    val userDataCard: UserDataCardState = UserDataCardState(),
    val imageSizeCard: ImageSizeCardState = ImageSizeCardState(),
    val additionalCard: AdditionalCardState = AdditionalCardState.NONE,
    val sheetDisplay: SheetDisplayState = SheetDisplayState.NONE,
    val installationLogs: String = "",
    val passedInitialChecks: Boolean = false,
    val shouldKeepScreenOn: Boolean = false,
) {
    fun isInstalling(): Boolean {
        return installationCard.installationStep != InstallationStep.NOT_INSTALLING
    }

    /**
     * True only while an installation is really running. [isInstalling] also covers the "installed",
     * "success" and error states, which must not lock the slot picker: choosing another slot is how
     * a second installation is started.
     */
    fun isInstallationRunning(): Boolean {
        return when (installationCard.installationStep) {
            InstallationStep.NOT_INSTALLING,
            InstallationStep.DSU_ALREADY_INSTALLED,
            InstallationStep.DSU_ALREADY_RUNNING_DYN_OS,
            InstallationStep.INSTALL_SUCCESS,
            InstallationStep.INSTALL_SUCCESS_REBOOT_DYN_OS,
            InstallationStep.ERROR,
            InstallationStep.ERROR_CANCELED,
            InstallationStep.ERROR_REQUIRES_DISCARD_DSU,
            InstallationStep.ERROR_ALREADY_RUNNING_DYN_OS,
            InstallationStep.ERROR_CREATE_PARTITION,
            InstallationStep.ERROR_EXTERNAL_SDCARD_ALLOC,
            InstallationStep.ERROR_NO_AVAIL_STORAGE,
            InstallationStep.ERROR_F2FS_WRONG_PATH,
            InstallationStep.ERROR_EXTENTS,
            InstallationStep.ERROR_SELINUX,
            InstallationStep.ERROR_SELINUX_ROOTLESS,
            -> false
            else -> true
        }
    }
}
