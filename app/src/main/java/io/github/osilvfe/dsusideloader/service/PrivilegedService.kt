package io.github.osilvfe.dsusideloader.service

import android.app.IActivityManager
import android.content.Intent
import android.content.pm.IPackageManager
import android.gsi.GsiProgress
import android.gsi.IGsiService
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
import java.io.InputStreamReader
import kotlin.system.exitProcess
import org.lsposed.hiddenapibypass.HiddenApiBypass
import io.github.osilvfe.dsusideloader.BuildConfig
import io.github.osilvfe.dsusideloader.model.DsuSlots
import io.github.osilvfe.dsusideloader.ILogcatListener
import io.github.osilvfe.dsusideloader.IPrivilegedService

private const val RELAUNCH_DELAY_MS = 1200L
private const val CLIENT_EXIT_GRACE_MS = 10_000L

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

    // Readable as shell (gsid allows it), unlike the rest of the slot API
    override fun getActiveDsuSlot(): String {
        return runCatching {
            awaitGsiService()?.activeDsuSlot.orEmpty()
        }.getOrElse {
            Log.w(BuildConfig.APPLICATION_ID, "getActiveDsuSlot() failed", it)
            ""
        }
    }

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
        return runCatching {
            awaitGsiService()?.enableGsi(oneShot, target) == IGsiService.INSTALL_OK
        }.onFailure {
            Log.w(BuildConfig.APPLICATION_ID, "enableGsi($target) failed", it)
        }.getOrDefault(false)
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
