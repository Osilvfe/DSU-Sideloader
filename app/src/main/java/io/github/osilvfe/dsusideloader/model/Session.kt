package io.github.osilvfe.dsusideloader.model

import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import io.github.osilvfe.dsusideloader.util.FilenameUtils
import io.github.osilvfe.dsusideloader.util.OperationMode

data class InstallationPreferences(
    var isUnmountSdCard: Boolean = false,
    var useBuiltinInstaller: Boolean = false,
)

class UserSelection(
    var userSelectedUserdata: Long = DSUConstants.DEFAULT_USERDATA,
    var userSelectedImageSize: Long = DSUConstants.DEFAULT_IMAGE_SIZE,
    var selectedFileUri: Uri = Uri.EMPTY,
    var selectedFileName: String = "",
) {

    fun getUserDataSizeAsGB(): String = "${(this.userSelectedUserdata / 1024L / 1024L / 1024L)}"

    fun setUserDataSize(size: String) {
        userSelectedUserdata =
            if (size.isNotEmpty()) {
                (FilenameUtils.getDigits(size).toLong()) * 1024L * 1024L * 1024L
            } else {
                DSUConstants.DEFAULT_USERDATA
            }
    }

    fun setImageSize(size: String) {
        userSelectedImageSize =
            if (size.isNotEmpty()) {
                FilenameUtils.getDigits(size).toLong()
            } else {
                DSUConstants.DEFAULT_IMAGE_SIZE
            }
    }

    fun isCustomImageSize(): Boolean {
        return userSelectedImageSize != DSUConstants.DEFAULT_IMAGE_SIZE
    }

    override fun toString(): String {
        return "UserSelection(userSelectedUserdata=$userSelectedUserdata, " +
            "userSelectedImageSize=$userSelectedImageSize, " +
            "selectedFileUri=$selectedFileUri, " +
            "selectedFileName=$selectedFileName)"
    }
}

class Session(
    var userSelection: UserSelection = UserSelection(),
    /**
     * Slot the next installation targets. Always "dsu" unless a root-backed service is in use,
     * since only uid 0 is allowed to install into or even list the other slots.
     */
    var targetDsuSlot: String = DsuSlots.DEFAULT,
    /**
     * Slot the current installation belongs to, as read back from gsid on every refresh: the
     * selected target when it holds a DSU, otherwise the active slot. Empty when nothing is
     * installed, or when the service cannot tell installations apart. Nothing here is persisted,
     * so it cannot go stale.
     */
    var installedDsuSlot: String = "",
    /**
     * True when gsid lets this service address installations individually (uid 0 on Android 12+),
     * which is what makes [installedDsuSlot] and the slot queries authoritative. Installing into a
     * chosen slot needs more than this - see [canUseBuiltinInstaller].
     */
    var canAddressSlots: Boolean = false,
    /**
     * True when gsid reports an installation at [targetDsuSlot], i.e. at the place the next
     * installation would go. Such a place is updated in place instead of installed into.
     */
    var isTargetInstalled: Boolean = false,
    var dsuInstallation: DSUInstallationSource = DSUInstallationSource(),
    var preferences: InstallationPreferences = InstallationPreferences(),
    var operationMode: MutableStateFlow<OperationMode> = MutableStateFlow(OperationMode.ADB),
) {

    /** UID reported by the privileged service; 0 when Shizuku/Sui runs as root. */
    @Volatile
    var privilegedUid: Int = -1

    /**
     * The installation a picked package replaces in place, or null when the package installs into
     * an empty place.
     *
     * This is all an update needs to know: one set of backing images, addressed the way gsid's
     * image service knows it. Which installation that is only involves slots because gsid names
     * the images after the slot they belong to; a device without slots has a single installation,
     * which gsid addresses as [DsuSlots.DEFAULT].
     */
    val updateTarget: DsuTarget?
        get() = when {
            !isTargetInstalled -> null
            // The installation gsid reported: the picked slot when it holds one, the single
            // legacy one when this service cannot tell installations apart.
            canAddressSlots -> DsuTarget.of(installedDsuSlot)
            else -> DsuTarget(DsuSlots.DEFAULT)
        }

    fun isRoot(): Boolean {
        return (
            operationMode.value == OperationMode.SYSTEM_AND_ROOT ||
                operationMode.value == OperationMode.ROOT
            )
    }

    /**
     * True when the privileged service itself runs as root, which is the case for native root
     * and for a root-backed Shizuku/Sui. Such a service can run privileged commands (logcat,
     * MANAGE_DYNAMIC_SYSTEM, ...) even though [isRoot] reports false, because the app process
     * itself is not root and libsu falls back to the Shizuku user service.
     */
    fun isPrivilegedRoot(): Boolean = isRoot() || privilegedUid == 0

    /**
     * The built-in installer needs MANAGE_DYNAMIC_SYSTEM. Native root and a root-backed
     * Shizuku/Sui both have it; a shell-backed Shizuku does not.
     */
    fun canUseBuiltinInstaller(): Boolean = isPrivilegedRoot()

    fun getOperationMode() = operationMode.value
    fun setOperationMode(newOpMode: OperationMode) {
        operationMode.value = newOpMode
    }

    // Only populated on UNROOTED mode
    var installationScriptPath = ""

    fun getInstallationParameters(): Triple<Long, String, Long> {
        val userdataSize = userSelection.userSelectedUserdata
        val absoluteFilePath = FilenameUtils.getFilePath(dsuInstallation.uri, true)

        var imageSize = dsuInstallation.fileSize
        if (userSelection.isCustomImageSize()) {
            imageSize = userSelection.userSelectedImageSize
        }
        return Triple(userdataSize, absoluteFilePath, imageSize)
    }

    override fun toString(): String {
        return "$userSelection\n$dsuInstallation\n$preferences\noperationMode: ${operationMode.value}"
    }
}
