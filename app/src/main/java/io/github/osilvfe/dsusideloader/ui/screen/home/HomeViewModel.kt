package io.github.osilvfe.dsusideloader.ui.screen.home

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.viewModelScope
import com.topjohnwu.superuser.Shell
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import io.github.osilvfe.dsusideloader.BuildConfig
import io.github.osilvfe.dsusideloader.IPrivilegedService
import io.github.osilvfe.dsusideloader.R
import io.github.osilvfe.dsusideloader.core.BaseViewModel
import io.github.osilvfe.dsusideloader.core.StorageManager
import io.github.osilvfe.dsusideloader.installer.adb.AdbInstallationHandler
import io.github.osilvfe.dsusideloader.installer.privileged.DsuInstallationHandler
import io.github.osilvfe.dsusideloader.installer.privileged.LogcatDiagnostic
import io.github.osilvfe.dsusideloader.installer.root.DSUInstaller
import io.github.osilvfe.dsusideloader.installer.root.DsuUpdater
import io.github.osilvfe.dsusideloader.model.DSUInstallationSource
import io.github.osilvfe.dsusideloader.model.DsuSlots
import io.github.osilvfe.dsusideloader.model.DsuTarget
import io.github.osilvfe.dsusideloader.model.Session
import io.github.osilvfe.dsusideloader.preferences.AppPrefs
import io.github.osilvfe.dsusideloader.preparation.InstallationStep
import io.github.osilvfe.dsusideloader.preparation.Preparation
import io.github.osilvfe.dsusideloader.service.PrivilegedProvider
import io.github.osilvfe.dsusideloader.util.DevicePropUtils
import io.github.osilvfe.dsusideloader.util.FilenameUtils
import io.github.osilvfe.dsusideloader.util.OperationMode
import io.github.osilvfe.dsusideloader.util.OperationModeUtils
import io.github.osilvfe.dsusideloader.util.StorageUtils

private const val DSU_STATE_POLL_INTERVAL_MS = 2_000L
private const val DSU_INSTALL_TIMEOUT_MS = 20 * 60 * 1_000L

@HiltViewModel
class HomeViewModel @Inject constructor(
    val application: Application,
    override val dataStore: DataStore<Preferences>,
    private val storageManager: StorageManager,
    var session: Session,
) : BaseViewModel(dataStore) {

    private val tag = this.javaClass.simpleName

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    var checkDynamicPartitions = true
    var checkUnavaiableStorage = true
    var checkReadLogsPermission = true
    var disabledStorageCheck = false

    var installationJob: Job = Job()
    var logger: LogcatDiagnostic? = null
    private var selinuxSetPermissive = false

    private val allocPercentage = DevicePropUtils.getGsidBinaryAllowedPerc()
    val allocPercentageInt = String.format("%.0f", allocPercentage * 100).toInt()

    private val storageStats = StorageUtils.getAllocInfo(allocPercentage)
    private val hasAvailableStorage = storageStats.first
    private val maximumAllowedForAllocation = storageStats.second

    //
    // Helper methods used for controlling UI State
    //

    private fun updateAdditionalCardState(additionalCard: AdditionalCardState) =
        _uiState.update { it.copy(additionalCard = additionalCard) }

    private fun updateUserdataCard(update: (UserDataCardState) -> UserDataCardState) =
        _uiState.update { it.copy(userDataCard = update(it.userDataCard.copy())) }

    private fun updateInstallationCard(update: (InstallationCardState) -> InstallationCardState) =
        _uiState.update { it.copy(installationCard = update(it.installationCard.copy())) }

    private fun updateImageSizeCard(update: (ImageSizeCardState) -> ImageSizeCardState) =
        _uiState.update { it.copy(imageSizeCard = update(it.imageSizeCard.copy())) }

    private fun updateSlotCard(update: (SlotCardState) -> SlotCardState) =
        _uiState.update { it.copy(slotCard = update(it.slotCard.copy())) }

    private fun updateSheetState(sheetDisplay: SheetDisplayState) =
        _uiState.update { it.copy(sheetDisplay = sheetDisplay) }

    fun resetInstallationCard() {
        _uiState.update {
            it.copy(
                installationCard = InstallationCardState(),
                sheetDisplay = SheetDisplayState.NONE,
            )
        }
    }

    fun dismissSheet() = updateSheetState(SheetDisplayState.NONE)

    //
    // Home startup and checks
    //

    /**
     * Refreshes the DSU state after the operation mode is known and whenever Home resumes.
     *
     * This must not run from the ViewModel constructor: the session starts in ADB mode and is
     * switched to a privileged mode only after the activity has set up its service. Shizuku is
     * included because it may be running as root (MANAGE_DYNAMIC_SYSTEM); a shell-backed Shizuku
     * falls back to gsid for the queries.
     */
    fun refreshDsuInstallationState() {
        if (session.getOperationMode() == OperationMode.ADB) {
            return
        }

        PrivilegedProvider.run(
            onFail = { Log.w(tag, "Unable to query DSU state: privileged service unavailable") },
        ) {
            val privilegedUid = runCatching { uid }.getOrDefault(-1)
            val isDsuInUse = runCatching { isInUse }.getOrDefault(false)
            val isDsuInstalled = runCatching { isInstalled }.getOrDefault(false)
            Log.i(tag, "DSU state: uid=$privilegedUid, inUse=$isDsuInUse, installed=$isDsuInstalled")
            session.privilegedUid = privilegedUid

            // Telling installations apart is gsid's list of installed slots, which it only hands
            // to uid 0 (a shell, uid 2000, gets a SecurityException).
            val canAddressSlots = privilegedUid == 0 &&
                runCatching { isDsuSlotSupported() }.getOrDefault(false)
            // Installing into a chosen slot additionally needs the builtin installer:
            // com.android.dynsystem calls DynamicSystemService.remove() before every installation,
            // which deletes whichever DSU gsid considers active - that is the other slot. Only the
            // builtin installer talks to gsid directly and leaves the other slots alone.
            val useBuiltinInstaller = readBoolPref(AppPrefs.USE_BUILTIN_INSTALLER)
            val isSlotAware = canAddressSlots && useBuiltinInstaller
            // A target picked while slots were usable must not leak into a plain install, but an
            // unconnected service (uid -1) knows nothing yet: it would throw the picked slot away
            // on every resume, which is exactly what the next installation then installs into.
            if (privilegedUid >= 0 && !isSlotAware && session.targetDsuSlot != DsuSlots.DEFAULT) {
                session.targetDsuSlot = DsuSlots.DEFAULT
            }
            val activeSlot = if (canAddressSlots) {
                DsuSlots.normalize(runCatching { getActiveDsuSlot() }.getOrDefault(""))
            } else {
                ""
            }
            val installedSlots = if (canAddressSlots) {
                runCatching { getInstalledDsuSlots() }.getOrDefault(emptyList<String>())
                    .mapNotNull { DsuSlots.normalize(it).ifEmpty { null } }
                    .distinct()
            } else {
                emptyList()
            }
            session.canAddressSlots = canAddressSlots
            session.installedDsuSlot =
                resolveInstalledSlot(canAddressSlots, activeSlot, installedSlots)
            applySlotState(isSlotAware, activeSlot, installedSlots)

            // An installation in another slot must not block the next one - that is the whole
            // point of slots. Only an occupied target blocks it; without slot support nothing can
            // be told apart, so the single installation blocks as it always did.
            val targetOccupied = if (isSlotAware) {
                session.targetDsuSlot in installedSlots
            } else {
                isDsuInstalled
            }
            // What a picked package would update in place, which is what the card offers when the
            // place the next installation goes to is not empty. The update itself runs through
            // gsid's image service, which only root gets, so the card only offers it to root.
            session.isTargetInstalled = targetOccupied
            val isUpdateAvailable = session.updateTarget != null && session.isPrivilegedRoot()
            updateInstallationCard { it.copy(isUpdateAvailable = isUpdateAvailable) }
            when {
                isDsuInUse -> updateInstallationCardIfIdle(InstallationStep.DSU_ALREADY_RUNNING_DYN_OS)
                // The card reports whether the target slot holds a DSU, which is what makes a fresh
                // installation possible at all: an empty slot picks a file, an occupied one is
                // updated in place from the slot card.
                targetOccupied -> updateInstallationCardIfIdle(InstallationStep.DSU_ALREADY_INSTALLED)
                else -> clearStaleDsuState()
            }
        }
    }

    /**
     * Which installation the state reported by gsid belongs to. Only a service that gsid lets list
     * the installations can tell them apart; the selected target wins when it holds a DSU so that
     * the install, update, discard and reboot actions all talk about the one the user picked.
     */
    private fun resolveInstalledSlot(
        canAddressSlots: Boolean,
        activeSlot: String,
        installedSlots: List<String>,
    ): String {
        if (!canAddressSlots) {
            return ""
        }
        return when {
            session.targetDsuSlot in installedSlots -> session.targetDsuSlot
            activeSlot in installedSlots -> activeSlot
            installedSlots.isNotEmpty() -> installedSlots.first()
            else -> ""
        }
    }

    private fun applySlotState(
        isSlotAware: Boolean,
        activeSlot: String,
        installedSlots: List<String>,
    ) {
        val slots = (installedSlots + activeSlot + session.targetDsuSlot + DsuSlots.DEFAULT)
            .mapNotNull { DsuSlots.normalize(it).ifEmpty { null } }
            .distinct()
        _uiState.update {
            it.copy(
                slotCard = SlotCardState(
                    isAvailable = isSlotAware,
                    activeSlot = activeSlot,
                    installedSlots = installedSlots,
                    slots = slots,
                    selectedSlot = session.targetDsuSlot,
                ),
            )
        }
    }

    /**
     * A DSU can be discarded outside the app (system settings, another tool). The card must not
     * keep claiming that a DSU is installed after the privileged service reports it is gone.
     */
    private fun clearStaleDsuState() {
        updateInstallationCard { card ->
            if (card.installationStep == InstallationStep.DSU_ALREADY_INSTALLED ||
                card.installationStep == InstallationStep.DSU_ALREADY_RUNNING_DYN_OS
            ) {
                card.copy(installationStep = InstallationStep.NOT_INSTALLING)
            } else {
                card
            }
        }
    }

    private fun updateInstallationCardIfIdle(step: InstallationStep) {
        updateInstallationCard { card ->
            if (card.installationStep == InstallationStep.NOT_INSTALLING) {
                card.copy(installationStep = step)
            } else {
                card
            }
        }
    }

    /**
     * [Session.isPrivilegedRoot] plus one live query: the privileged uid is only known once the
     * service is connected, which may happen after the first initial check.
     */
    private suspend fun hasPrivilegedRoot(): Boolean {
        if (session.isPrivilegedRoot()) {
            return true
        }
        val isRootService = withContext(Dispatchers.IO) {
            runCatching { PrivilegedProvider.isRoot() }.getOrDefault(false)
        }
        if (isRootService) {
            session.privilegedUid = 0
        }
        return isRootService
    }

    fun initialChecks() {
        refreshDsuInstallationState()

        if (checkDynamicPartitions && !DevicePropUtils.hasDynamicPartitions()) {
            updateAdditionalCardState(AdditionalCardState.NO_DYNAMIC_PARTITIONS)
            return
        }

        if (checkUnavaiableStorage && !hasAvailableStorage) {
            updateAdditionalCardState(AdditionalCardState.UNAVAIABLE_STORAGE)
            return
        }

        viewModelScope.launch {
            val result = readStringPref(AppPrefs.SAF_PATH)
            if (!storageManager.arePermissionsGrantedToFolder(result)) {
                updateAdditionalCardState(AdditionalCardState.SETUP_STORAGE)
                return@launch
            }

            if (session.getOperationMode() == OperationMode.SHIZUKU && checkReadLogsPermission &&
                !OperationModeUtils.isReadLogsPermissionGranted(application) &&
                !hasPrivilegedRoot()
            ) {
                _uiState.update { it.copy(passedInitialChecks = false) }
                updateAdditionalCardState(AdditionalCardState.MISSING_READ_LOGS_PERMISSION)
                return@launch
            }

            val seenUnlockedBootloaderWarning = readBoolPref(AppPrefs.BOOTLOADER_UNLOCKED_WARNING)
            if (!seenUnlockedBootloaderWarning) {
                _uiState.update { it.copy(passedInitialChecks = false) }
                updateAdditionalCardState(AdditionalCardState.BOOTLOADER_UNLOCKED_WARNING)
                return@launch
            }

            updateAdditionalCardState(AdditionalCardState.NONE)
            _uiState.update { it.copy(passedInitialChecks = true) }
        }
    }

    suspend fun setupUserPreferences() {
        val shouldKeepScreenOn = readBoolPref(AppPrefs.KEEP_SCREEN_ON)
        Log.d(tag, "shouldKeepScreenOn: $shouldKeepScreenOn")
        _uiState.update { it.copy(shouldKeepScreenOn = shouldKeepScreenOn) }

        disabledStorageCheck = readBoolPref(AppPrefs.DISABLE_STORAGE_CHECK)
        Log.d(tag, "disabledStorageCheck: $shouldKeepScreenOn")

        val storedSlot = DsuSlots.sanitize(readStringPref(AppPrefs.DSU_SLOT))
        session.targetDsuSlot = storedSlot
        // Only the picked target is remembered; what is installed is read back from gsid on every
        // refresh, so there is no remembered state that could go stale.
        updateSlotCard {
            it.copy(selectedSlot = storedSlot, slots = (it.slots + storedSlot).distinct())
        }
    }

    fun overrideDynamicPartitionCheck() {
        checkDynamicPartitions = false
        Log.d(tag, "checkDynamicPartitions: $checkDynamicPartitions")
        initialChecks()
    }

    fun overrideUnavaiableStorage() {
        checkUnavaiableStorage = false
        Log.d(tag, "checkUnavaiableStorage: $checkUnavaiableStorage")
        initialChecks()
    }

    fun onClickBootloaderUnlockedWarning() {
        viewModelScope.launch {
            updateBoolPref(AppPrefs.BOOTLOADER_UNLOCKED_WARNING, true)
            initialChecks()
        }
    }

    //
    // Installation
    //

    fun obtainSelectedFilename(): String = session.userSelection.selectedFileName

    fun onClickCancel() {
        if (uiState.value.isInstalling()) {
            updateSheetState(SheetDisplayState.CANCEL_INSTALLATION)
        }
    }

    fun onClickInstall() {
        session.userSelection.setUserDataSize(uiState.value.userDataCard.text)
        session.userSelection.setImageSize(uiState.value.imageSizeCard.text)
        updateSheetState(SheetDisplayState.CONFIRM_INSTALLATION)
    }

    /**
     * Confirms the update of the installation that is there with the image that was just picked
     * for it. The file is always chosen by the update action itself, so this cannot start from a
     * file that belongs to another installation.
     */
    fun onClickUpdateSlot() {
        if (session.updateTarget == null) {
            return
        }
        if (!uiState.value.installationCard.isInstallable) {
            return
        }
        onClickInstall()
    }

    fun onConfirmInstallationSheet() {
        dismissSheet()
        updateInstallationCard { it.copy(installationStep = InstallationStep.PROCESSING) }
        installationJob = Job()
        viewModelScope.launch(Dispatchers.IO + installationJob) {
            session.preferences.isUnmountSdCard = readBoolPref(AppPrefs.UMOUNT_SD)
            session.preferences.useBuiltinInstaller = readBoolPref(AppPrefs.USE_BUILTIN_INSTALLER)
            Preparation(
                storageManager = storageManager,
                session = session,
                job = installationJob,
                // An update reads the picked file itself, like the builtin installer does; only a
                // hand-off to com.android.dynsystem needs the file re-encoded for it.
                forDirectInstall = session.updateTarget != null ||
                    (session.preferences.useBuiltinInstaller && session.canUseBuiltinInstaller()),
                onStepUpdate = this@HomeViewModel::onStepUpdate,
                onPreparationProgressUpdate = this@HomeViewModel::onPreparationProgressUpdate,
                onCanceled = this@HomeViewModel::onClickCancelInstallationButton,
                onPreparationFinished = this@HomeViewModel::onPreparationFinished,
                onError = { error ->
                    Log.e(tag, "DSU preparation failed", error)
                    onInstallationError(
                        InstallationStep.ERROR,
                        error.message ?: application.getString(R.string.unknown_error),
                    )
                },
            ).invoke()
        }
    }

    private fun onPreparationFinished(dsuInstallation: DSUInstallationSource) {
        Log.d(tag, "DSU preparation finished, result: $dsuInstallation")
        session.dsuInstallation = dsuInstallation
        startInstallation()
    }

    private fun startInstallation() {
        Log.d(tag, "startInstallation(), session: \n$session")
        updateInstallationCard { it.copy(installationStep = InstallationStep.PROCESSING) }

        if (session.getOperationMode() == OperationMode.ADB) {
            setupAdbInstallation()
            return
        }

        // An occupied target is updated rather than installed into, and that does not depend on
        // which installer is used: an update never starts an install session, it asks gsid to
        // recreate the images of the installation that is there. gsid hands out the image service
        // that does that to root only.
        val updateTarget = session.updateTarget
        if (updateTarget != null) {
            if (!session.isPrivilegedRoot()) {
                onInstallationError(
                    InstallationStep.ERROR,
                    application.getString(R.string.error_update_requires_root),
                )
                return
            }
            startUpdate(updateTarget)
            return
        }

        if (session.preferences.useBuiltinInstaller && session.canUseBuiltinInstaller()) {
            startDSUInstallation()
            return
        }

        startPrivilegedInstallation()
    }

    private fun setupAdbInstallation() {
        AdbInstallationHandler(storageManager, session).generate { scriptPath ->
            Log.d(tag, "Installation script generated: $scriptPath")
            session.installationScriptPath = scriptPath
            resetInstallationCard()
            updateInstallationCard { it.copy(installationStep = InstallationStep.REQUIRES_ADB_CMD_TO_CONTINUE) }
        }
    }

    private fun startDSUInstallation() {
        DSUInstaller(
            application = application,
            userdataSize = session.userSelection.userSelectedUserdata,
            dsuInstallation = session.dsuInstallation,
            // Older releases ignore the slot and always install into the legacy slot.
            targetSlot = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                session.targetDsuSlot
            } else {
                DsuSlots.DEFAULT
            },
            installedSlots = uiState.value.slotCard.installedSlots,
            isSlotAware = uiState.value.slotCard.isAvailable,
            installationJob = installationJob,
            onInstallationError = this::onInstallationError,
            onInstallationProgressUpdate = this::onInstallationProgressUpdate,
            onCreatePartition = this::onCreatePartition,
            onInstallationStepUpdate = this::onStepUpdate,
            onInstallationSuccess = this::onRootInstallationSuccess,
        ).invoke()
    }

    /**
     * An installed target is updated instead of installed into: each of its backing images is
     * created again at the size of the new one and filled with it. The userdata image keeps its
     * blocks, so the installation's data survives. gsid's install session cannot do this, as it
     * drops the whole installation before installing.
     */
    private fun startUpdate(target: DsuTarget) {
        DsuUpdater(
            application = application,
            target = target,
            dsuInstallation = session.dsuInstallation,
            installationJob = installationJob,
            onInstallationStepUpdate = this::onStepUpdate,
            onInstallationProgressUpdate = this::onInstallationProgressUpdate,
            onInstallationError = this::onInstallationError,
            onInstallationSuccess = this::onRootInstallationSuccess,
        ).invoke()
    }

    private fun startPrivilegedInstallation() {
        updateInstallationCard { it.copy(installationStep = InstallationStep.WAITING_USER_CONFIRMATION) }
        DsuInstallationHandler(
            session = session,
            storageManager = storageManager,
            onFailure = { error ->
                Log.e(tag, "Unable to hand the package to the system installer", error)
                val message = when (error) {
                    is DsuInstallationHandler.PackageUriUnresolvableException ->
                        application.getString(R.string.error_uri_unresolvable)
                    is DsuInstallationHandler.DsuSlotUnsupportedException ->
                        application.getString(R.string.error_dsu_slot_unsupported)
                    else -> error.message ?: application.getString(R.string.unknown_error)
                }
                onInstallationError(InstallationStep.ERROR, message)
            },
        ).startInstallation()
        // A root-backed privileged service streams logcat itself, so READ_LOGS is only needed
        // when it runs as shell.
        if (session.isPrivilegedRoot() ||
            OperationModeUtils.isReadLogsPermissionGranted(application)
        ) {
            startLogging()
        } else {
            startSystemInstallationPolling()
        }
    }

    /**
     * Without READ_LOGS the installation progress cannot be parsed from logcat. gsid still reports
     * whether a DSU is installed, which is enough to detect completion instead of claiming success
     * as soon as the system installer has been started.
     */
    private fun startSystemInstallationPolling() {
        updateInstallationCard { it.copy(installationStep = InstallationStep.INSTALLING_SYSTEM) }
        viewModelScope.launch(Dispatchers.IO + installationJob) {
            var waited = 0L
            while (waited < DSU_INSTALL_TIMEOUT_MS) {
                delay(DSU_STATE_POLL_INTERVAL_MS)
                waited += DSU_STATE_POLL_INTERVAL_MS
                val installed = runCatching {
                    PrivilegedProvider.getService().isInstalled
                }.onFailure {
                    Log.w(tag, "Unable to poll DSU installation state", it)
                }.getOrDefault(false)

                if (installed) {
                    Log.i(tag, "DSU installation detected through gsid")
                    onInstallationSuccess()
                    return@launch
                }
            }
            onInstallationError(
                InstallationStep.ERROR,
                application.getString(R.string.error_installation_timeout),
            )
        }
    }

    // Track and diagnose installation by reading logcat
    private fun startLogging() {
        if (logger == null) {
            logger = LogcatDiagnostic(
                onInstallationError = this::onInstallationError,
                onStepUpdate = this::onStepUpdate,
                onInstallationProgressUpdate = this::onInstallationProgressUpdate,
                onInstallationSuccess = this::onInstallationSuccess,
                onLogLineReceived = this::onLogLineReceived,
            )
        }
        viewModelScope.launch(Dispatchers.IO + installationJob) {
            logger!!.shouldLogEverything = readBoolPref(AppPrefs.FULL_LOGCAT_LOGGING)
            logger!!.startLogging(generateUsefulLogInfo())
        }
    }

    private fun generateUsefulLogInfo(): String {
        return "Device: ${Build.MODEL}\n" +
            "SDK: Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT})\n" +
            "$session\n" +
            "Package: ${BuildConfig.APPLICATION_ID}\n" +
            "Version: ${BuildConfig.VERSION_NAME} - ${BuildConfig.VERSION_CODE} (${BuildConfig.BUILD_TYPE})\n" +
            "checkDynamicPartitions: $checkDynamicPartitions\n" +
            "checkUnavaiableStorage: $checkUnavaiableStorage\n" +
            "checkReadLogsPermission: $checkReadLogsPermission\n" +
            "allocPercentage: $allocPercentage\n" +
            "hasAvailableStorage: $hasAvailableStorage\n" +
            "maximumAllowedForAllocation: $maximumAllowedForAllocation\n"
    }

    fun saveLogs(uriToSaveLogs: Uri) {
        Log.d(tag, "Writing logs to: $uriToSaveLogs")
        storageManager.writeStringToUri(uiState.value.installationLogs, uriToSaveLogs)
    }

    fun onClickCancelInstallationButton() {
        restoreSelinuxIfNeeded()
        resetInstallationCard()
        if (session.getOperationMode() != OperationMode.ADB) {
            logger?.destroy()
            // Since stopping installation requires MANAGE_DYNAMIC_SYSTEM
            // then, we stop installation using other way, not so polite, but works :)))
            PrivilegedProvider.run { forceStopPackage("com.android.dynsystem") }
        }

        if (installationJob.isActive) {
            installationJob.cancel()
        }
        session.dsuInstallation = DSUInstallationSource()
    }

    //
    // Installation Card actions
    //

    fun onClickRebootToDynOS() {
        updateInstallationCard { it.copy(installationStep = InstallationStep.PROCESSING) }
        PrivilegedProvider.run(
            onFail = { reportEnableDsuFailure() },
        ) {
            val isSlotAware = uiState.value.slotCard.isAvailable
            // Boot the slot the card is talking about: the selected one when it holds a DSU,
            // otherwise whichever slot gsid reported.
            val slot = if (isSlotAware &&
                session.targetDsuSlot in uiState.value.slotCard.installedSlots
            ) {
                session.targetDsuSlot
            } else {
                session.installedDsuSlot.ifEmpty { session.targetDsuSlot }
            }
            val previousActiveSlot = if (isSlotAware) {
                DsuSlots.normalize(runCatching { getActiveDsuSlot() }.getOrDefault(""))
            } else {
                ""
            }
            val enabled = if (isSlotAware) {
                setEnableSlot(true, true, slot)
            } else {
                setEnable(true, true)
            }
            if (!enabled) {
                reportEnableDsuFailure()
                return@run
            }
            // gsid does not validate slot names, so confirm what it actually enabled before
            // rebooting the device into it.
            val activeSlot = if (isSlotAware) {
                DsuSlots.normalize(runCatching { getActiveDsuSlot() }.getOrDefault(""))
            } else {
                ""
            }
            if (activeSlot.isNotEmpty() && activeSlot != slot) {
                Log.e(tag, "gsid enabled $activeSlot instead of $slot")
                // gsid may have written the wrong name to /metadata/gsi/dsu/active already;
                // put the previous slot back so the next boot still finds a real installation.
                if (previousActiveSlot.isNotEmpty()) {
                    runCatching { setEnableSlot(true, true, previousActiveSlot) }
                }
                onInstallationError(
                    InstallationStep.ERROR,
                    application.getString(R.string.error_enable_dsu_wrong_slot, slot),
                )
                return@run
            }
            reboot()
        }
    }

    /**
     * Marks the selected slot as the one to boot into next, without rebooting. gsid writes the
     * name to /metadata/gsi/dsu/active without validating it, so what it stored is read back and
     * the previous slot restored when it points somewhere else.
     */
    fun onClickActivateSlot() {
        val slot = DsuSlots.sanitize(session.targetDsuSlot)
        PrivilegedProvider.run(
            onFail = { reportEnableDsuFailure() },
        ) {
            val previousActive = DsuSlots.normalize(runCatching { getActiveDsuSlot() }.getOrDefault(""))
            if (!setEnableSlot(true, true, slot)) {
                reportEnableDsuFailure()
                return@run
            }
            val activeSlot = DsuSlots.normalize(runCatching { getActiveDsuSlot() }.getOrDefault(""))
            if (activeSlot.isNotEmpty() && activeSlot != slot) {
                Log.e(tag, "gsid activated $activeSlot instead of $slot")
                if (previousActive.isNotEmpty()) {
                    runCatching { setEnableSlot(true, true, previousActive) }
                }
                onInstallationError(
                    InstallationStep.ERROR,
                    application.getString(R.string.error_enable_dsu_wrong_slot, slot),
                )
                return@run
            }
            Log.i(tag, "Slot $slot is now the active DSU slot")
            refreshDsuInstallationState()
        }
    }

    fun onClickDiscardGsiAndStartInstallation() {
        updateInstallationCard { it.copy(installationStep = InstallationStep.PROCESSING) }
        PrivilegedProvider.run(
            onFail = { reportRemoveDsuFailure() },
        ) {
            if (!removeSelectedSlot()) {
                reportRemoveDsuFailure()
                return@run
            }
            forceStopPackage("com.android.dynsystem")
            startDSUInstallation()
        }
    }

    fun onClickDiscardGsi() {
        updateInstallationCard { it.copy(installationStep = InstallationStep.PROCESSING) }
        PrivilegedProvider.run(
            onFail = { reportRemoveDsuFailure() },
        ) {
            if (!removeSelectedSlot()) {
                reportRemoveDsuFailure()
                return@run
            }
            forceStopPackage("com.android.dynsystem")
            dismissSheet()
            resetInstallationCard()
            refreshDsuInstallationState()
        }
    }

    private fun isShellBacked() = session.getOperationMode() == OperationMode.SHIZUKU

    private fun reportEnableDsuFailure() =
        onInstallationError(
            InstallationStep.ERROR,
            application.getString(
                if (isShellBacked()) R.string.error_enable_dsu_shizuku
                else R.string.error_enable_dsu
            ),
        )

    /**
     * Deletes the DSU that sits in the selected slot. gsid's removeGsi() only ever drops the slot
     * it considers active; every other slot is deleted by its own files, which needs root and is
     * what the slot card is limited to. Nothing is activated on the way, so a reboot during the
     * removal can never land on the slot that is being deleted.
     */
    private fun IPrivilegedService.removeSelectedSlot(): Boolean {
        session.installedDsuSlot = ""
        session.isTargetInstalled = false
        if (!uiState.value.slotCard.isAvailable) {
            // Without slot support the device has a single installation, and that is exactly what
            // removeGsi() drops.
            return remove()
        }
        return removeDsuSlot(session.targetDsuSlot)
    }

    private fun reportRemoveDsuFailure() =
        onInstallationError(
            InstallationStep.ERROR,
            application.getString(
                if (isShellBacked()) R.string.error_remove_dsu_shizuku
                else R.string.error_remove_dsu
            ),
        )

    fun onClickRetryInstallation() {
        updateInstallationCard { it.copy(installationStep = InstallationStep.PROCESSING) }
        startInstallation()
    }

    fun onClickUnmountSdCardAndRetry() {
        updateInstallationCard { it.copy(installationStep = InstallationStep.PROCESSING) }
        session.preferences.isUnmountSdCard = true
        startInstallation()
    }

    fun onClickSetSeLinuxPermissive() {
        updateInstallationCard { it.copy(installationStep = InstallationStep.PROCESSING) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { Shell.cmd("setenforce 0").exec() }
            selinuxSetPermissive = result.isSuccess
            delay(5000)
            startInstallation()
        }
    }

    /**
     * SELinux is only switched to permissive for the retry; leaving the device permissive weakens
     * it for every app, so restore enforcing mode as soon as the attempt reaches a final state.
     */
    private fun restoreSelinuxIfNeeded() {
        if (!selinuxSetPermissive) return
        selinuxSetPermissive = false
        viewModelScope.launch(Dispatchers.IO) {
            Shell.cmd("setenforce 1").exec()
        }
    }

    fun showDiscardSheet() = updateSheetState(SheetDisplayState.DISCARD_DSU)

    //
    // Userdata card
    //

    fun onCheckUserdataCard() =
        updateUserdataCard { it.copy(isSelected = !it.isSelected, text = "") }

    fun updateUserdataSize(input: String) {
        val selectedSize = FilenameUtils.getDigits(input)
        val sizeWithSuffix = FilenameUtils.appendToDigitsToString(input, "GB")
        Log.d(
            tag,
            "disabledStorageCheck: $disabledStorageCheck, selectedSize: $selectedSize, maximumAllowedForAllocation: $maximumAllowedForAllocation",
        )

        if (!disabledStorageCheck && selectedSize.isNotEmpty() && selectedSize.toInt() > maximumAllowedForAllocation) {
            val fixedSize =
                FilenameUtils.appendToDigitsToString("$maximumAllowedForAllocation", "GB")
            updateUserdataCard {
                it.copy(
                    text = fixedSize,
                    isError = true,
                    maximumAllowed = maximumAllowedForAllocation,
                )
            }
            viewModelScope.launch {
                delay(5000)
                updateUserdataCard { it.copy(isError = false) }
            }
            return
        }

        updateUserdataCard { it.copy(text = sizeWithSuffix) }
    }

    //
    // Image size card
    //

    fun onCheckImageSizeCard() {
        if (!uiState.value.imageSizeCard.isSelected) {
            updateSheetState(SheetDisplayState.IMAGESIZE_WARNING)
        } else {
            dismissSheet()
        }
        updateImageSizeCard { it.copy(isSelected = !it.isSelected, text = "") }
    }

    fun updateImageSize(input: String) {
        val inputWithSuffix = FilenameUtils.appendToDigitsToString(input, "b")
        updateImageSizeCard { it.copy(text = inputWithSuffix) }
    }

    //
    // File selection
    //

    fun takeUriPermission(uri: Uri) {
        application.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        viewModelScope.launch {
            if (storageManager.arePermissionsGrantedToFolder(uri.toString())) {
                updateStringPref(AppPrefs.SAF_PATH, uri.toString()) { initialChecks() }
            }
        }
    }

    fun onSelectSlot(slot: String) {
        val sanitized = DsuSlots.normalize(slot)
        if (sanitized.isEmpty() || sanitized == session.targetDsuSlot) {
            return
        }
        session.targetDsuSlot = sanitized
        updateSlotCard {
            it.copy(selectedSlot = sanitized, slots = (it.slots + sanitized).distinct())
        }
        // A finished/blocked card belongs to the slot that was installed; picking another slot is
        // the start of a new installation, so the card has to go back to the idle state.
        updateInstallationCard { card ->
            when (card.installationStep) {
                InstallationStep.DSU_ALREADY_INSTALLED,
                InstallationStep.INSTALL_SUCCESS,
                InstallationStep.INSTALL_SUCCESS_REBOOT_DYN_OS,
                -> card.copy(installationStep = InstallationStep.NOT_INSTALLING)
                else -> card
            }
        }
        viewModelScope.launch { updateStringPref(AppPrefs.DSU_SLOT, sanitized) }
        // Selecting an occupied slot turns the install button into the "already installed"
        // actions and vice versa, so the card has to be re-evaluated.
        refreshDsuInstallationState()
    }

    /** True when the file can be used, i.e. when the card now holds a usable selection. */
    fun onFileSelectionResult(uri: Uri): Boolean {
        val filename = storageManager.getFilenameFromUri(uri)
        val extension = filename.substringAfterLast(".", "")
        val supportedFiles = arrayListOf("gz", "xz", "img", "gzip")

        // DSU packages (zip files), are only supported in R+
        if (Build.VERSION.SDK_INT > 29) {
            supportedFiles.add("zip")
        }
        val isFileSupported = supportedFiles.contains(extension)
        Log.d(tag, "isFileSupported: $isFileSupported, extension: $extension, filename: $filename")

        if (!isFileSupported) {
            viewModelScope.launch {
                updateInstallationCard { it.copy(isError = true, isTextFieldEnabled = false) }
                delay(2000)
                updateInstallationCard { it.copy(isError = false, isTextFieldEnabled = true) }
            }
            return false
        }

        session.userSelection.selectedFileName = filename
        session.userSelection.selectedFileUri = uri
        updateInstallationCard {
            it.copy(
                text = filename,
                isTextFieldEnabled = false,
                isInstallable = true,
            )
        }
        return true
    }

    //
    // Read logs permission warning
    //

    fun grantReadLogs() {
        updateAdditionalCardState(AdditionalCardState.GRANTING_READ_LOGS_PERMISSION)
        viewModelScope.launch(Dispatchers.IO) {
            // READ_LOGS lives in the AID_LOG supplementary group, so ActivityManager kills this
            // process right after the grant. Only a daemon user service survives that kill and can
            // relaunch the app, so this single call is served by one; everything else keeps using
            // a service that dies with the app.
            val service = if (session.getOperationMode() == OperationMode.SHIZUKU) {
                PrivilegedProvider.bindDaemonUserService()
            } else {
                runCatching { PrivilegedProvider.getService() }.getOrNull()
            }
            if (service == null) {
                Log.w(tag, "Unable to start the privileged service for the READ_LOGS grant")
                reportReadLogsGrantFailure(IPrivilegedService.GRANT_RESULT_ERROR)
                return@launch
            }

            val grantResult = runCatching {
                service.grantPermissionAndRestart("android.permission.READ_LOGS")
            }.onFailure {
                Log.e(tag, "Unable to grant READ_LOGS", it)
            }.getOrDefault(IPrivilegedService.GRANT_RESULT_ERROR)
            val granted = OperationModeUtils.isReadLogsPermissionGranted(application)

            if (grantResult != IPrivilegedService.GRANT_RESULT_OK || !granted) {
                Log.w(tag, "READ_LOGS could not be granted, result: $grantResult")
                // The app was not killed, so it still needs a working service.
                if (session.getOperationMode() == OperationMode.SHIZUKU) {
                    PrivilegedProvider.restoreRegularUserService()
                }
                reportReadLogsGrantFailure(grantResult)
                return@launch
            }

            // The process is expected to be killed and relaunched; this only keeps the UI
            // consistent in case the relaunch does not happen.
            delay(4000)
            initialChecks()
        }
    }

    /**
     * Keeps the permission card on screen and tells the user why the grant failed, instead of
     * silently continuing without installation logs. A SecurityException means the system (for
     * example ColorOS/vivo "permission monitoring") refused to let the shell grant permissions,
     * which no vendor specific property is needed to detect.
     */
    private fun reportReadLogsGrantFailure(grantResult: Int) {
        _uiState.update { it.copy(passedInitialChecks = false) }
        updateAdditionalCardState(
            if (grantResult == IPrivilegedService.GRANT_RESULT_SECURITY_ERROR) {
                AdditionalCardState.READ_LOGS_PERMISSION_DENIED_BY_PERMISSION_MONITOR
            } else {
                AdditionalCardState.READ_LOGS_PERMISSION_DENIED
            },
        )
    }

    fun refuseReadLogs() {
        checkReadLogsPermission = false
        Log.d(tag, "checkReadLogsPermission: $checkReadLogsPermission")
        initialChecks()
    }

    fun showLogsWarning() {
        updateSheetState(SheetDisplayState.VIEW_LOGS)
    }

    //
    // Progress tracking
    //

    private fun onRootInstallationSuccess() {
        restoreSelinuxIfNeeded()
        session.installedDsuSlot = DsuSlots.sanitize(session.targetDsuSlot)
        updateInstallationCard { it.copy(installationStep = InstallationStep.INSTALL_SUCCESS_REBOOT_DYN_OS) }
        refreshDsuInstallationState()
    }

    private fun onInstallationSuccess() {
        restoreSelinuxIfNeeded()
        session.installedDsuSlot = DsuSlots.sanitize(session.targetDsuSlot)
        updateInstallationCard { it.copy(installationStep = InstallationStep.INSTALL_SUCCESS) }
        refreshDsuInstallationState()
    }

    private fun onLogLineReceived() {
        _uiState.update { it.copy(installationLogs = logger!!.logs) }
    }

    private fun onStepUpdate(step: InstallationStep) =
        updateInstallationCard { it.copy(installationStep = step) }

    private fun onPreparationProgressUpdate(progress: Float) =
        updateInstallationCard { it.copy(installationProgress = progress) }

    private fun onInstallationError(error: InstallationStep, errorContent: String) {
        restoreSelinuxIfNeeded()
        updateInstallationCard {
            if (error == InstallationStep.ERROR_SELINUX && !session.isPrivilegedRoot()) {
                it.copy(
                    installationStep = InstallationStep.ERROR_SELINUX_ROOTLESS,
                    errorText = errorContent,
                )
            } else {
                it.copy(installationStep = error, errorText = errorContent)
            }
        }
    }

    private fun onInstallationProgressUpdate(progress: Float, partition: String) =
        updateInstallationCard {
            it.copy(currentPartitionText = partition, installationProgress = progress)
        }

    private fun onCreatePartition(partition: String) =
        updateInstallationCard {
            it.copy(
                installationStep = InstallationStep.CREATING_PARTITION,
                currentPartitionText = partition,
            )
        }
}
