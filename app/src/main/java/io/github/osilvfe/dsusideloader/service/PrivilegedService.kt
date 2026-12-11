package io.github.osilvfe.dsusideloader.service

import android.app.IActivityManager
import android.content.Intent
import android.content.pm.IPackageManager
import android.gsi.GsiProgress
import android.gsi.IGsiService
import android.gsi.IImageService
import android.gsi.MappedImage
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemProperties
import android.os.image.IDynamicSystemService
import android.os.storage.IStorageManager
import android.os.storage.VolumeInfo
import android.util.Log
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.io.InputStreamReader
import kotlin.system.exitProcess
import org.lsposed.hiddenapibypass.HiddenApiBypass
import io.github.osilvfe.dsusideloader.BuildConfig
import io.github.osilvfe.dsusideloader.model.DsuSlots
import io.github.osilvfe.dsusideloader.ILogcatListener
import io.github.osilvfe.dsusideloader.IPrivilegedService

private const val RELAUNCH_DELAY_MS = 1200L
private const val CLIENT_EXIT_GRACE_MS = 10_000L

private const val GSI_SUFFIX = "_gsi"
private const val USERDATA_IMAGE = "userdata_gsi"
private const val MAX_PARTITION_NAME = 36
private val PARTITION_NAME = Regex("[a-z0-9_]+")
private const val INSTALL_STATUS_FILE = "/metadata/gsi/dsu/install_status"
private const val ACTIVE_FILE = "/metadata/gsi/dsu/active"
private const val ONE_SHOT_BOOT_FILE = "/metadata/gsi/dsu/one_shot_boot"
private const val LP_NAMES_FILE = "/metadata/gsi/dsu/lp_names"
private const val MAP_TIMEOUT_MS = 10_000

class PrivilegedService : IPrivilegedService.Stub() {

    //
    // Service lifetime
    //
    // This service runs in daemon mode so that it survives the app process being killed after a
    // permission grant. A daemon must not outlive its purpose: it stops itself when the client is
    // gone and no new client showed up, or when no client ever connects.
    //

    private val clientLock = Any()
    private var clientToken: IBinder? = null

    private val clientDeathRecipient = IBinder.DeathRecipient {
        synchronized(clientLock) { clientToken = null }
        Thread {
            try {
                Thread.sleep(CLIENT_EXIT_GRACE_MS)
                synchronized(clientLock) {
                    if (clientToken == null) {
                        Log.i(BuildConfig.APPLICATION_ID, "Client is gone, stopping privileged service")
                        exitProcess(0)
                    }
                }
            } catch (t: Throwable) {
                Log.e(BuildConfig.APPLICATION_ID, "Failed to stop unused privileged service", t)
            }
        }.start()
    }

    //
    // Logcat
    //
    // Logcat is executed here (as shell or root) instead of in the app process. Since Android 16
    // the system shows a one time "allow reading all device logs" dialog when the app process
    // itself opens the log buffer. That dialog steals focus from the dynamic system verification
    // screen and cancels the installation, so the app asks this service to read the logs instead.
    //

    @Volatile
    private var logcatListener: ILogcatListener? = null

    @Volatile
    private var logcatProcess: java.lang.Process? = null

    override fun registerLogcatListener(listener: ILogcatListener?) {
        logcatListener = listener
    }

    override fun startLogcat(cmd: String?) {
        if (cmd.isNullOrEmpty()) return
        stopLogcat()
        val process = try {
            ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
        } catch (t: Throwable) {
            Log.w(BuildConfig.APPLICATION_ID, "startLogcat($cmd) failed", t)
            return
        }
        logcatProcess = process
        Thread({
            try {
                BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) continue
                        runCatching { logcatListener?.onLogLine(line) }
                    }
                }
            } catch (t: Throwable) {
                Log.d(BuildConfig.APPLICATION_ID, "logcat stream ended", t)
            }
        }, "logcat-stream").start()
    }

    override fun stopLogcat() {
        runCatching { logcatProcess?.destroy() }
        logcatProcess = null
    }

    override fun runCommand(cmd: String?): String {
        if (cmd.isNullOrEmpty()) return ""
        return try {
            val process = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor()
            output
        } catch (t: Throwable) {
            Log.w(BuildConfig.APPLICATION_ID, "runCommand($cmd) failed", t)
            ""
        }
    }

    init {
        Thread {
            try {
                Thread.sleep(CLIENT_EXIT_GRACE_MS * 3)
                synchronized(clientLock) {
                    if (clientToken == null) {
                        Log.i(BuildConfig.APPLICATION_ID, "No client connected, stopping privileged service")
                        exitProcess(0)
                    }
                }
            } catch (t: Throwable) {
                Log.e(BuildConfig.APPLICATION_ID, "Failed to stop unused privileged service", t)
            }
        }.start()
    }

    override fun connect(token: IBinder?) {
        if (token == null) return
        synchronized(clientLock) {
            if (clientToken === token) return
            clientToken?.let { runCatching { it.unlinkToDeath(clientDeathRecipient, 0) } }
            clientToken = token
            runCatching { token.linkToDeath(clientDeathRecipient, 0) }
        }
    }

    override fun exit() {
        destroy()
    }

    override fun destroy() {
        exitProcess(0)
    }

    private fun getBinder(service: String): IBinder {
        val serviceManager = Class.forName("android.os.ServiceManager")
        Log.d(BuildConfig.APPLICATION_ID, "getBinder($service): resolving")
        val binder = try {
            HiddenApiBypass.invoke(serviceManager, null, "getService", service)
        } catch (t: Throwable) {
            Log.w(BuildConfig.APPLICATION_ID, "getBinder($service): hidden api invoke failed", t)
            throw t
        }
        if (binder == null) {
            Log.w(BuildConfig.APPLICATION_ID, "getBinder($service): service not found")
            throw IllegalStateException("Service $service is not available")
        }
        return binder as IBinder
    }

    fun setProp(key: String, value: String) {
        try {
            SystemProperties.set(key, value)
        } catch (e: Exception) {
            Log.w(BuildConfig.APPLICATION_ID, e.stackTraceToString())
        }
    }

    override fun setDynProp() {
        setProp("persist.sys.fflag.override.settings_dynamic_system", "true")
    }

    override fun getUid(): Int {
        return Process.myUid()
    }

    //
    // Activity Manager
    //

    private var ACTIVITY_MANAGER: IActivityManager? = null

    private fun requiresActivityManager() {
        if (ACTIVITY_MANAGER == null) {
            ACTIVITY_MANAGER = IActivityManager.Stub.asInterface(getBinder("activity"))
        }
    }

    override fun startActivity(intent: Intent?) {
        requiresActivityManager()
        val callerPackage =
            if (uid == 2000 || uid == 0) "com.android.shell" else BuildConfig.APPLICATION_ID

        if (Build.VERSION.SDK_INT > 29) {
            ACTIVITY_MANAGER!!.startActivityAsUserWithFeature(
                null,
                callerPackage,
                null,
                intent,
                null,
                null,
                null,
                0,
                0,
                null,
                null,
                0,
            )
        } else {
            ACTIVITY_MANAGER!!.startActivityAsUser(
                null,
                callerPackage,
                intent,
                null,
                null,
                null,
                0,
                0,
                null,
                null,
                0,
            )
        }
    }

    override fun forceStopPackage(packageName: String?) {
        requiresActivityManager()
        ACTIVITY_MANAGER!!.forceStopPackage(packageName, 0)
    }

    //
    // Package Manager
    //

    private var PACKAGE_MANAGER: IPackageManager? = null

    private fun requiresPackageManager() {
        if (PACKAGE_MANAGER == null) {
            PACKAGE_MANAGER = IPackageManager.Stub.asInterface(getBinder("package"))
        }
    }

    override fun grantPermission(permissionName: String?) {
        requiresPackageManager()
        PACKAGE_MANAGER!!.grantRuntimePermission(BuildConfig.APPLICATION_ID, permissionName, 0)
    }

    override fun grantPermissionAndRestart(permissionName: String?): Int {
        requiresPackageManager()
        try {
            PACKAGE_MANAGER!!.grantRuntimePermission(BuildConfig.APPLICATION_ID, permissionName, 0)
        } catch (e: SecurityException) {
            Log.e(BuildConfig.APPLICATION_ID, "Permission grant was blocked for $permissionName", e)
            return IPrivilegedService.GRANT_RESULT_SECURITY_ERROR
        } catch (e: Throwable) {
            Log.e(BuildConfig.APPLICATION_ID, "Failed to grant $permissionName", e)
            return IPrivilegedService.GRANT_RESULT_ERROR
        }

        // Granting a permission that maps to a supplementary group (READ_LOGS lives in AID_LOG)
        // makes ActivityManager kill the app process a moment later. This daemon service runs with
        // the shell/root uid, so it survives and relaunches the app once the old process is gone.
        Thread {
            try {
                Thread.sleep(RELAUNCH_DELAY_MS)
                startActivity(
                    Intent().apply {
                        setClassName(
                            BuildConfig.APPLICATION_ID,
                            "${BuildConfig.APPLICATION_ID}.MainActivity",
                        )
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    },
                )
                Log.i(BuildConfig.APPLICATION_ID, "Relaunched app after granting $permissionName")
            } catch (t: Throwable) {
                Log.e(BuildConfig.APPLICATION_ID, "Failed to relaunch app after grant", t)
            }
        }.start()

        return IPrivilegedService.GRANT_RESULT_OK
    }

    //
    // Storage Manager
    //

    private var STORAGE_MANAGER: IStorageManager? = null

    private fun requiresStorageManager() {
        if (STORAGE_MANAGER == null) {
            STORAGE_MANAGER = IStorageManager.Stub.asInterface(getBinder("mount"))
        }
    }

    override fun getVolumes(): List<VolumeInfo> {
        requiresStorageManager()
        val vols = ArrayList<VolumeInfo>()
        vols.addAll(STORAGE_MANAGER!!.getVolumes(0))
        return vols
    }

    override fun unmount(volId: String?) {
        requiresStorageManager()
        STORAGE_MANAGER!!.unmount(volId)
    }

    override fun mount(volId: String?) {
        requiresStorageManager()
        STORAGE_MANAGER!!.mount(volId)
    }

    /**
     * Dynamic System Service
     *
     * Most methods are using @EnforcePermission("MANAGE_DYNAMIC_SYSTEM")
     * they are only accessible via root or as system app (proper installed)
     * Shizuku is able to call those methods, but they won't work as shell (2000)
     * since MANAGE_DYNAMIC_SYSTEM is required, and shell does not have it
     *
     * On stock Android, shell is able to install GSIs via DSU over Dynamic System Updates app
     * that has MANAGE_DYNAMIC_SYSTEM permission, shell has only INSTALL_DYNAMIC_SYSTEM
     */

    private val imageWriters = mutableMapOf<String, ImageWriter>()

    private var DYNAMIC_SYSTEM: IDynamicSystemService? = null
    private var GSI_SERVICE: IGsiService? = null

    private fun requiresDynamicSystem() {
        if (DYNAMIC_SYSTEM == null) {
            DYNAMIC_SYSTEM = IDynamicSystemService.Stub.asInterface(getBinder("dynamic_system"))
        }
    }

    private fun requiresGsiService() {
        if (GSI_SERVICE == null) {
            GSI_SERVICE = IGsiService.Stub.asInterface(getBinder("gsiservice"))
        }
    }

    /**
     * gsid is a lazy AIDL service: ServiceManager.getService() returns null until somebody waits
     * for it, so slot queries have to go through waitForService() once.
     */
    private fun awaitGsiService(): IGsiService? {
        GSI_SERVICE?.let { return it }
        // getService() returns null for the lazy gsid service and requiresGsiService() throws in
        // that case, so gsid has to be waited for first and the binder resolved here.
        return runCatching {
            val binder = HiddenApiBypass.invoke(
                Class.forName("android.os.ServiceManager"),
                null,
                "waitForService",
                "gsiservice",
            ) as? IBinder
            GSI_SERVICE = binder?.let { IGsiService.Stub.asInterface(it) }
            GSI_SERVICE
        }.onFailure {
            Log.w(BuildConfig.APPLICATION_ID, "gsid is not available", it)
        }.getOrNull()
    }

    /**
     * True when this release actually has DSU slots: Android 12+ and a gsid that answers
     * getActiveDsuSlot(). The method is missing on R, where calling it throws NoSuchMethodError.
     */
    override fun isDsuSlotSupported(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return false
        }
        val service = awaitGsiService() ?: return false
        return runCatching {
            service.activeDsuSlot
            true
        }.getOrDefault(false)
    }

    /**
     * The slot the next boot starts.
     *
     * gsid is not asked: after an install session it answers with the directory that session
     * installed into, because it caches it and never clears it, so the slot an enable just picked
     * is invisible to it. The file gsid's enable writes is what init reads at boot, so that is the
     * answer; gsid is only a fallback for when the file cannot be read.
     */
    override fun getActiveDsuSlot(): String {
        val active = readActiveSlot().ifEmpty {
            runCatching {
                awaitGsiService()?.activeDsuSlot.orEmpty()
            }.getOrElse {
                Log.w(BuildConfig.APPLICATION_ID, "getActiveDsuSlot() failed", it)
                ""
            }
        }
        // gsid keeps the name of a slot that is gone, which would make it look active forever
        return if (active.isEmpty() || isInstalledSlot(active)) active else ""
    }

    private fun readActiveSlot(): String =
        runCatching { DsuSlots.normalize(File(ACTIVE_FILE).readText()) }
            .onFailure { Log.d(BuildConfig.APPLICATION_ID, "Cannot read $ACTIVE_FILE", it) }
            .getOrDefault("")

    private fun isInstalledSlot(slot: String): Boolean =
        File("/metadata/gsi/dsu", "$slot/install_dir").exists()

    // REQUIRES MANAGE_DYNAMIC_SYSTEM; a shell-backed service gets a SecurityException, so callers
    // treat an empty result as "slot list unavailable" and stay in single-slot mode
    override fun getInstalledDsuSlots(): List<String> {
        return runCatching {
            awaitGsiService()?.installedDsuSlots.orEmpty()
        }.getOrElse {
            Log.i(
                BuildConfig.APPLICATION_ID,
                "getInstalledDsuSlots() not permitted for uid ${Process.myUid()}: ${it.message}",
            )
            emptyList()
        }
    }

    /**
     * Enables one specific slot. DynamicSystemManager.setEnable() always re-enables whatever
     * slot it considers active, so the slot has to go through gsid, which accepts shell.
     */
    override fun setEnableSlot(enable: Boolean, oneShot: Boolean, slot: String?): Boolean {
        if (!enable) {
            return setEnable(false, oneShot)
        }
        if (slot.isNullOrBlank()) {
            return setEnable(true, oneShot)
        }
        val target = DsuSlots.sanitize(slot)
        if (!ensureInstallStatus()) {
            Log.w(BuildConfig.APPLICATION_ID, "Cannot enable $target without an install status file")
            return false
        }
        return runCatching {
            awaitGsiService()?.enableGsi(oneShot, target) == IGsiService.INSTALL_OK
        }.onFailure {
            Log.w(BuildConfig.APPLICATION_ID, "enableGsi($target) failed", it)
        }.getOrDefault(false)
    }

    /**
     * gsid decides whether anything is installed by the existence of one file,
     * /metadata/gsi/dsu/install_status, and remove() deletes it together with the slot it drops.
     * Every other slot then becomes impossible to enable - enableGsi() bails out with "no gsi
     * installed" before it even looks at the slots - so enabling has to bring that file back.
     * "disabled" is what gsid itself writes when an installation is closed; enableGsi() turns it
     * into a boot counter before it returns.
     */
    private fun ensureInstallStatus(): Boolean {
        val file = File(INSTALL_STATUS_FILE)
        if (file.exists()) {
            return true
        }
        return runCatching {
            file.parentFile?.mkdirs()
            file.writeText("disabled")
            // The label decides whether init may read it while booting
            runCommand("restorecon ${file.absolutePath}")
            file.exists()
        }.onFailure {
            Log.e(BuildConfig.APPLICATION_ID, "Failed to create $file", it)
        }.getOrDefault(false)
    }

    /**
     * Deletes one slot. Everything gsid records for it is three directories:
     *
     *   /data/gsi/dsu/<slot>                            images and their lp_metadata
     *   /metadata/gsi/dsu/<slot>                        install_dir, complete, lp_metadata
     *   /metadata/vold/metadata_encryption/dsu/<slot>    metadata encryption keys
     *
     * gsid's own remove() is not used even for the active slot: besides that slot it also deletes
     * /metadata/gsi/dsu/install_status, which is global state. Without it every remaining slot
     * becomes impossible to enable ("no gsi installed") and gsid deletes them all as corrupted at
     * its next start (CleanCorruptedInstallation). Slots are therefore deleted file by file, and
     * the files gsid keeps next to them are only touched where the slot being removed owns them.
     */
    override fun removeDsuSlot(slot: String?): Boolean {
        val target = DsuSlots.normalize(slot)
        if (target.isEmpty()) {
            return false
        }
        val dirs = slotTargets(target).filter { it.exists() }
        if (dirs.isEmpty()) {
            // gsid never had an installation here
            return true
        }
        Log.i(BuildConfig.APPLICATION_ID, "Removing slot $target: ${dirs.joinToString()}")
        // An image that a device-mapper device still points at must not be deleted underneath it
        unmapSlotImages(target)
        dirs.forEach { dir ->
            runCatching { dir.deleteRecursively() }.onFailure {
                Log.e(BuildConfig.APPLICATION_ID, "Failed to delete $dir", it)
            }
        }
        // "active" would send the next boot into a slot that no longer exists
        if (slotInFile(ACTIVE_FILE) == target) {
            removeFile(ACTIVE_FILE)
            removeFile(ONE_SHOT_BOOT_FILE)
        }
        // gsid reads a missing install_status as a corrupted installation and deletes every slot
        // it finds, so it only goes away once nothing is installed anymore
        if (installedSlots().isEmpty()) {
            removeFile(INSTALL_STATUS_FILE)
            removeFile(ACTIVE_FILE)
            removeFile(ONE_SHOT_BOOT_FILE)
        }
        // A slot is only gone once nothing is left behind for gsid to enumerate
        return slotTargets(target).none { it.exists() }
    }

    private fun slotTargets(slot: String) = listOf(
        dsuInstallDir(slot),
        File("/metadata/gsi/dsu", slot),
        File("/metadata/vold/metadata_encryption/dsu", slot),
    )

    private fun removeFile(path: String) {
        runCatching { File(path).delete() }.onFailure {
            Log.e(BuildConfig.APPLICATION_ID, "Failed to delete $path", it)
        }
    }

    private fun slotInFile(path: String): String =
        runCatching { DsuSlots.normalize(File(path).readText()) }.getOrDefault("")

    /** Slots gsid would enumerate, i.e. the ones that still have an install_dir file. */
    private fun installedSlots(): List<String> {
        val reported = runCatching {
            awaitGsiService()?.installedDsuSlots.orEmpty()
        }.getOrDefault(emptyList())
        if (reported.isNotEmpty()) {
            return reported
        }
        // gsid is not there (or refuses), so read the same directories it does
        return File("/metadata/gsi/dsu").listFiles().orEmpty()
            .filter { File(it, "install_dir").exists() }
            .map { it.name }
    }

    private fun unmapSlotImages(slot: String) {
        val images = imageService(slot) ?: return
        runCatching { images.allBackingImages.orEmpty() }.getOrDefault(emptyList()).forEach { name ->
            if (runCatching { images.isImageMapped(name) }.getOrDefault(false)) {
                Log.i(BuildConfig.APPLICATION_ID, "Unmapping $name of slot $slot")
                runCatching { images.unmapImageDevice(name) }
            }
        }
    }

    /**
     * Where gsid keeps the backing images of a slot. The metadata records it per slot, so that is
     * what is used instead of assuming /data/gsi/dsu/<slot>.
     */
    private fun dsuInstallDir(slot: String): File {
        val recorded = runCatching {
            File("/metadata/gsi/dsu", "$slot/install_dir").readText().trim()
        }.getOrDefault("")
        return if (recorded.isNotEmpty()) File(recorded) else File("/data/gsi/dsu", slot)
    }

    /**
     * Recreates one backing image of an installed DSU, so that an update can replace it.
     *
     * gsid's own install session cannot do this: it drops the whole installation, userdata
     * included. Its image service can, because an installation is only a set of backing images plus
     * an lp_metadata listing them. Creating an image again
     *
     *  - reallocates it at [size], so an update may grow or shrink that partition,
     *  - rewrites that target's lp_metadata with the new block ranges, the extents of the other
     *    partitions (userdata above all) being carried over untouched, and
     *  - leaves every other image of the target exactly where it is.
     *
     * The image is created empty and its content is written through [writeDsuImage], which
     * goes through the device gsid maps for it rather than through the backing file. gsid only
     * hands an image service to root, which is why updating an installation needs root.
     */
    override fun createDsuImage(targetId: String?, partition: String?, size: Long): Boolean {
        val target = DsuSlots.normalize(targetId)
        val image = imageName(partition)
        if (target.isEmpty() || image == null || size <= 0) {
            return false
        }
        val images = imageService(target) ?: return false
        // Never recreate a mapped image: its blocks are in use by the device-mapper device
        val wasMapped = runCatching { images.isImageMapped(image) }.getOrDefault(false)
        if (wasMapped && !runCatching { images.unmapImageDevice(image); true }
                .getOrDefault(false)
        ) {
            return false
        }
        Log.i(BuildConfig.APPLICATION_ID, "Creating $image of target $target, $size bytes")
        val created = runCatching {
            images.createBackingImage(image, size, IImageService.CREATE_IMAGE_READONLY, null)
            true
        }.onFailure {
            Log.e(BuildConfig.APPLICATION_ID, "Failed to create $image of target $target", it)
        }.getOrDefault(false)
        if (!created) {
            return false
        }
        closeDsuImage(target, image)
        val writer = openImageWriter(target, image, size) ?: return false
        synchronized(imageWriters) {
            imageWriters[writerKey(target, image)] = writer
        }
        return true
    }

    /**
     * Appends one chunk to one image of a target. The images live under /data/gsi, which an app
     * cannot open, so their content is handed over here instead of as a file descriptor.
     */
    override fun writeDsuImage(targetId: String?, partition: String?, data: ByteArray?): Boolean {
        val target = DsuSlots.normalize(targetId)
        val image = imageName(partition)
        if (target.isEmpty() || image == null || data == null) {
            return false
        }
        val writer = synchronized(imageWriters) { imageWriters[writerKey(target, image)] }
            ?: return false
        return runCatching {
            writer.write(data)
            true
        }.onFailure {
            Log.e(BuildConfig.APPLICATION_ID, "Failed to write to $image of target $target", it)
            closeDsuImage(target, image)
        }.getOrDefault(false)
    }

    /**
     * Flushes one image and checks that it arrived in one piece.
     *
     * The check reads the content back through a freshly built mapping, and that mapping is built
     * out of the installation's lp_metadata, which is what the boot reads. An image can be complete on
     * disk and still be booted into nowhere, so a successful write has to mean "the recorded
     * block ranges hold the image", not "the file was written".
     */
    override fun finishDsuImage(targetId: String?, partition: String?): Boolean {
        val target = DsuSlots.normalize(targetId)
        val image = imageName(partition)
        if (target.isEmpty() || image == null) {
            return false
        }
        val writer = synchronized(imageWriters) { imageWriters.remove(writerKey(target, image)) }
            ?: return false
        val written = runCatching { writer.finish() }.onFailure {
            Log.e(BuildConfig.APPLICATION_ID, "Failed to finish $image of target $target", it)
        }.getOrNull()
        if (written != writer.expected) {
            Log.w(
                BuildConfig.APPLICATION_ID,
                "$image of target $target holds $written of ${writer.expected} bytes",
            )
            unmapImage(target, image)
            return false
        }
        val verified = verifyImage(target, image, writer)
        unmapImage(target, image)
        return verified
    }

    override fun closeDsuImage(targetId: String?, partition: String?) {
        val target = DsuSlots.normalize(targetId)
        val image = imageName(partition)
        if (target.isEmpty() || image == null) {
            return
        }
        synchronized(imageWriters) { imageWriters.remove(writerKey(target, image)) }?.close()
        unmapImage(target, image)
    }

    /** The partition names of the images an installation holds, as its lp_metadata has them. */
    override fun getDsuImages(targetId: String?): List<String> {
        val target = DsuSlots.normalize(targetId)
        if (target.isEmpty()) {
            return emptyList()
        }
        return runCatching { imageService(target)?.allBackingImages.orEmpty() }.onFailure {
            Log.w(BuildConfig.APPLICATION_ID, "Cannot list the images of target $target", it)
        }.getOrDefault(emptyList())
    }

    /**
     * Drops one image of a target, for a partition the new source no longer has. The userdata image
     * is never dropped here: keeping it is the whole point of updating a target.
     */
    override fun deleteDsuImage(targetId: String?, partition: String?): Boolean {
        val target = DsuSlots.normalize(targetId)
        val image = imageName(partition)
        if (target.isEmpty() || image == null || image == USERDATA_IMAGE) {
            return false
        }
        val images = imageService(target) ?: return false
        Log.i(BuildConfig.APPLICATION_ID, "Deleting $image of target $target")
        return runCatching {
            if (images.isImageMapped(image)) {
                images.unmapImageDevice(image)
            }
            images.deleteBackingImage(image)
            true
        }.onFailure {
            Log.e(BuildConfig.APPLICATION_ID, "Failed to delete $image of target $target", it)
        }.getOrDefault(false)
    }

    /**
     * Brings /metadata/gsi/dsu/lp_names up to date with the images of the installation that boots
     * next.
     *
     * That file is what first-stage init hands to TransformFstabForDsu: every name in it is
     * turned into a device path of /dev/block/mapper/<name> for the fstab entry of the partition
     * it names. A name whose image is gone makes the boot mount a device that does not exist, and
     * a name that is missing leaves the partition on the physical one. The file is written while an
     * installation is made and refreshed by the system that boots from it, and that refresh comes far
     * too late for the first boot after an update changed the set of images, so it is written here.
     *
     * The file describes the installation gsid will boot, so an update of any other installation
     * leaves it alone: that installation's own boot refreshes it.
     */
    override fun syncDsuPartitionNames(targetId: String?): Boolean {
        val target = DsuSlots.normalize(targetId)
        if (target.isEmpty()) {
            return false
        }
        val active = runCatching { DsuSlots.normalize(File(ACTIVE_FILE).readText()) }.getOrDefault("")
        if (active != target) {
            Log.i(
                BuildConfig.APPLICATION_ID,
                "$target is not the installation that boots next, leaving $LP_NAMES_FILE to $active",
            )
            return true
        }
        val images = getDsuImages(target)
        if (images.isEmpty()) {
            Log.e(BuildConfig.APPLICATION_ID, "$target holds no images to name")
            return false
        }
        val names = orderPartitionNames(images)
        val current = runCatching { File(LP_NAMES_FILE).readText() }.getOrNull()
        if (current == names) {
            return true
        }
        return runCatching {
            File(LP_NAMES_FILE).writeText(names)
            Log.i(BuildConfig.APPLICATION_ID, "Wrote $LP_NAMES_FILE: $names")
            true
        }.onFailure {
            Log.e(BuildConfig.APPLICATION_ID, "Failed to write $LP_NAMES_FILE", it)
        }.getOrDefault(false)
    }

    /** userdata first, as gsid writes it, then the rest in the order gsid lists them. */
    private fun orderPartitionNames(images: List<String>): String {
        val ordered = LinkedHashSet<String>()
        if (USERDATA_IMAGE in images) {
            ordered += USERDATA_IMAGE
        }
        ordered += images
        return ordered.joinToString(",")
    }

    /** The lp partition name of an image, e.g. system -> system_gsi. */
    private fun imageName(partition: String?): String? {
        val name = partition?.trim()?.lowercase().orEmpty()
        if (name.isEmpty()) {
            return null
        }
        val image = if (name.endsWith(GSI_SUFFIX)) name else name + GSI_SUFFIX
        // liblp only takes short names made of these characters
        return image.takeIf { it.length <= MAX_PARTITION_NAME && PARTITION_NAME.matches(it) }
    }

    private fun writerKey(target: String, image: String): String = "$target/$image"

    /**
     * Where an update writes one image of a target.
     *
     * The image is a file under /data/gsi, but what the boot reads are the block ranges that
     * libfiemap recorded in the target's lp_metadata when the image was created - not the file. On
     * f2fs the two can drift apart: a file whose blocks are not pinned any more is moved or
     * reallocated behind libfiemap's back, and an image written through such a file boots into
     * whatever the recorded ranges happen to hold. That is exactly how an update used to produce
     * an installation that panicked on the AVB footer of the system image.
     *
     * Writing through the device gsid maps for the image takes the file system out of the path:
     * the device is built from those very ranges, so the bytes land where the boot looks for
     * them. It is also how gsid itself fills the images of a normal installation. The backing
     * files remain as a fallback, which [finishDsuImage] then verifies.
     */
    private fun openImageWriter(target: String, image: String, size: Long): ImageWriter? {
        val images = imageService(target) ?: return null
        val device = mapImage(images, image)
        if (device != null) {
            runCatching { ImageWriter.onDevice(File(device), size) }
                .onSuccess {
                    Log.i(BuildConfig.APPLICATION_ID, "Writing $image of target $target through $device")
                    return it
                }
                .onFailure {
                    Log.w(
                        BuildConfig.APPLICATION_ID,
                        "Cannot write through $device, writing the backing files of $image instead",
                        it,
                    )
                    runCatching { images.unmapImageDevice(image) }
                }
        }
        val files = imageFiles(target, image)
        if (files.isEmpty()) {
            Log.e(BuildConfig.APPLICATION_ID, "Target $target has no $image files")
            return null
        }
        return runCatching { ImageWriter.onFiles(files) }.onFailure {
            Log.e(BuildConfig.APPLICATION_ID, "Cannot open the $image files of target $target", it)
        }.getOrNull()
    }

    /** Maps one image of a target and returns the device gsid built for it. */
    private fun mapImage(images: IImageService, image: String): String? {
        return runCatching {
            val mapped = MappedImage()
            images.mapImageDevice(image, MAP_TIMEOUT_MS, mapped)
            // gsid reports the device it mapped separately, which is the same answer without
            // having to trust the parcelable that came back with the call
            runCatching { images.getMappedImageDevice(image) }.getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?: mapped.path?.takeIf { it.isNotEmpty() }
        }.onFailure {
            Log.w(BuildConfig.APPLICATION_ID, "Failed to map $image", it)
        }.getOrNull()
    }

    private fun unmapImage(target: String, image: String) {
        val images = imageService(target) ?: return
        runCatching { images.unmapImageDevice(image) }
    }

    /**
     * Reads the sampled chunks of a finished image back through its own mapping and compares
     * them with what was written. The image is unmapped and mapped again first, so the reads
     * cannot be served from the mapping that was used for writing.
     */
    private fun verifyImage(target: String, image: String, writer: ImageWriter): Boolean {
        val samples = writer.samples
        if (samples.isEmpty()) {
            return true
        }
        val images = imageService(target)
        if (images != null) {
            runCatching { images.unmapImageDevice(image) }
        }
        val device = images?.let { mapImage(it, image) } ?: run {
            Log.e(BuildConfig.APPLICATION_ID, "Cannot map $image of target $target to verify it")
            return false
        }
        val intact = runCatching {
            RandomAccessFile(device, "r").use { handle ->
                samples.all { it.matches(handle) }
            }
        }.onFailure {
            Log.e(BuildConfig.APPLICATION_ID, "Failed to read $image of target $target back", it)
        }.getOrDefault(false)
        if (!intact) {
            Log.e(
                BuildConfig.APPLICATION_ID,
                "$image of target $target did not land in the block ranges its lp_metadata records",
            )
        }
        return intact
    }

    /**
     * Writes one image, either through the device gsid mapped for it or through its backing
     * files. Both are a sequence of byte ranges that are written in order, so one writer covers
     * the single device and the few files gsid may split an image into.
     *
     * Every 64 MiB and the last chunk are sampled, which is what the image is verified against.
     */
    private class ImageWriter private constructor(
        private val segments: List<Segment>,
        val expected: Long,
    ) {

        class Segment(val handle: RandomAccessFile, val size: Long)

        class Sample(val offset: Long, val length: Int, private val digest: ByteArray) {

            fun matches(handle: RandomAccessFile): Boolean {
                val buffer = ByteArray(length)
                handle.seek(offset)
                handle.readFully(buffer)
                return digest.contentEquals(sha256(buffer, buffer.size))
            }
        }

        companion object {

            private const val SAMPLE_STRIDE = 64L * 1024 * 1024

            fun onDevice(device: File, size: Long): ImageWriter =
                ImageWriter(listOf(Segment(RandomAccessFile(device, "rw"), size)), size)

            fun onFiles(files: List<File>): ImageWriter {
                val segments = files.map { Segment(RandomAccessFile(it, "rw"), it.length()) }
                return ImageWriter(segments, segments.sumOf { it.size })
            }
        }

        private var index = 0
        private var indexOffset = 0L

        val samples = mutableListOf<Sample>()

        var written = 0L
            private set

        fun write(data: ByteArray) {
            sample(data)
            var position = 0
            while (position < data.size) {
                if (index >= segments.size) {
                    throw IOException("the image has no room left")
                }
                val segment = segments[index]
                val room = segment.size - indexOffset
                if (room <= 0) {
                    index++
                    indexOffset = 0
                    continue
                }
                val length = minOf(room, (data.size - position).toLong()).toInt()
                segment.handle.seek(indexOffset)
                segment.handle.write(data, position, length)
                indexOffset += length
                position += length
            }
            written += data.size
        }

        private fun sample(data: ByteArray) {
            val offset = written
            val last = offset + data.size == expected
            if (last || offset % SAMPLE_STRIDE == 0L) {
                samples += Sample(offset, data.size, sha256(data, data.size))
            }
        }

        /** Flushes the image and returns how many bytes were written into it. */
        fun finish(): Long {
            segments.forEach { runCatching { it.handle.fd.sync() } }
            close()
            return written
        }

        fun close() {
            segments.forEach { runCatching { it.handle.close() } }
        }
    }

    /** gsid's image service for one target; root only. */
    private fun imageService(target: String): IImageService? {
        return runCatching {
            awaitGsiService()?.openImageService("dsu/$target")
        }.onFailure {
            Log.e(BuildConfig.APPLICATION_ID, "No image service for target $target", it)
        }.getOrNull()
    }

    private fun imageFiles(target: String, image: String): List<File> {
        return dsuInstallDir(target).listFiles().orEmpty()
            .filter { file ->
                val suffix = file.name.substringAfterLast('.')
                file.isFile && file.name.startsWith("$image.img.") &&
                    suffix.isNotEmpty() && suffix.all { it.isDigit() }
            }
            .sortedBy { it.name }
    }

    // REQUIRES MANAGE_DYNAMIC_SYSTEM
    override fun closePartition(): Boolean {
        if (Build.VERSION.SDK_INT <= 30) {
            // Android R does not seem to close partition?
            // closePartition() was implemented on S
            return true
        }
        requiresDynamicSystem()
        return DYNAMIC_SYSTEM!!.closePartition()
    }

    // REQUIRES MANAGE_DYNAMIC_SYSTEM
    override fun finishInstallation(): Boolean {
        requiresDynamicSystem()
        return DYNAMIC_SYSTEM!!.finishInstallation()
    }

    // REQUIRES MANAGE_DYNAMIC_SYSTEM
    override fun getInstallationProgress(): GsiProgress? {
        requiresDynamicSystem()
        return DYNAMIC_SYSTEM!!.installationProgress
    }

    // REQUIRES MANAGE_DYNAMIC_SYSTEM
    override fun abort(): Boolean {
        requiresDynamicSystem()
        return DYNAMIC_SYSTEM!!.abort()
    }

    // REQUIRES MANAGE_DYNAMIC_SYSTEM
    override fun isEnabled(): Boolean {
        return runCatching {
            requiresDynamicSystem()
            DYNAMIC_SYSTEM!!.isEnabled
        }.getOrElse {
            runCatching {
                requiresGsiService()
                GSI_SERVICE!!.isGsiEnabled
            }.getOrDefault(false)
        }
    }

    // REQUIRES MANAGE_DYNAMIC_SYSTEM, falls back to gsid which accepts shell
    override fun remove(): Boolean {
        return runCatching {
            requiresDynamicSystem()
            DYNAMIC_SYSTEM!!.remove()
        }.getOrElse {
            Log.w(BuildConfig.APPLICATION_ID, "remove() failed, falling back to gsid", it)
            runCatching {
                requiresGsiService()
                GSI_SERVICE!!.removeGsi()
            }.onFailure {
                Log.w(BuildConfig.APPLICATION_ID, "gsid removeGsi() failed", it)
            }.getOrDefault(false)
        }
    }

    // REQUIRES MANAGE_DYNAMIC_SYSTEM, falls back to gsid which accepts shell
    override fun setEnable(enable: Boolean, oneShot: Boolean): Boolean {
        return runCatching {
            requiresDynamicSystem()
            DYNAMIC_SYSTEM!!.setEnable(enable, oneShot)
        }.getOrElse {
            Log.w(BuildConfig.APPLICATION_ID, "setEnable() failed, falling back to gsid", it)
            runCatching {
                requiresGsiService()
                if (enable) {
                    val dsuSlot = GSI_SERVICE!!.activeDsuSlot
                    GSI_SERVICE!!.enableGsi(oneShot, dsuSlot) == IGsiService.INSTALL_OK
                } else {
                    GSI_SERVICE!!.disableGsi()
                }
            }.onFailure {
                Log.w(BuildConfig.APPLICATION_ID, "gsid setEnable() failed", it)
            }.getOrDefault(false)
        }
    }

    // REQUIRES MANAGE_DYNAMIC_SYSTEM
    override fun startInstallation(dsuSlot: String?): Boolean {
        requiresDynamicSystem()
        return DYNAMIC_SYSTEM!!.startInstallation(dsuSlot)
    }

    // REQUIRES MANAGE_DYNAMIC_SYSTEM
    override fun createPartition(name: String?, size: Long, readOnly: Boolean): Int {
        requiresDynamicSystem()
        // Below T, createPartition returns boolean
        if (Build.VERSION.SDK_INT < 33) {
            val result = HiddenApiBypass.invoke(
                DYNAMIC_SYSTEM!!.javaClass,
                DYNAMIC_SYSTEM!!,
                "createPartition",
                name,
                size,
                readOnly,
            )
            return if (result as Boolean) IGsiService.INSTALL_OK else IGsiService.INSTALL_ERROR_GENERIC
        }
        return DYNAMIC_SYSTEM!!.createPartition(name, size, readOnly)
    }

    // REQUIRES MANAGE_DYNAMIC_SYSTEM
    override fun setAshmem(fd: ParcelFileDescriptor?, size: Long): Boolean {
        requiresDynamicSystem()
        return DYNAMIC_SYSTEM!!.setAshmem(fd, size)
    }

    // REQUIRES MANAGE_DYNAMIC_SYSTEM
    override fun submitFromAshmem(bytes: Long): Boolean {
        requiresDynamicSystem()
        return DYNAMIC_SYSTEM!!.submitFromAshmem(bytes)
    }

    // REQUIRES MANAGE_DYNAMIC_SYSTEM
    override fun suggestScratchSize(): Long {
        requiresDynamicSystem()
        return DYNAMIC_SYSTEM!!.suggestScratchSize()
    }

    override fun isInUse(): Boolean {
        return runCatching {
            requiresDynamicSystem()
            DYNAMIC_SYSTEM!!.isInUse
        }.getOrElse {
            runCatching {
                requiresGsiService()
                GSI_SERVICE!!.isGsiRunning
            }.getOrDefault(false)
        }
    }

    override fun isInstalled(): Boolean {
        return runCatching {
            requiresDynamicSystem()
            DYNAMIC_SYSTEM!!.isInstalled
        }.getOrElse {
            runCatching {
                requiresGsiService()
                GSI_SERVICE!!.isGsiInstalled
            }.getOrDefault(false)
        }
    }

    override fun reboot() {
        runCatching {
            Runtime.getRuntime().exec("/system/bin/reboot")
        }.onFailure {
            Log.e(BuildConfig.APPLICATION_ID, "Failed to reboot", it)
        }
    }
}

/** Digest used to compare a chunk of the image with what a mapping reads back. */
private fun sha256(data: ByteArray, length: Int): ByteArray =
    java.security.MessageDigest.getInstance("SHA-256").apply { update(data, 0, length) }.digest()
