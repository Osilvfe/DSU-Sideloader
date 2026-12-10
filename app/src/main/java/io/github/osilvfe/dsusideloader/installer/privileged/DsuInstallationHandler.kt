package io.github.osilvfe.dsusideloader.installer.privileged

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.storage.VolumeInfo
import android.util.Log
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.osilvfe.dsusideloader.core.StorageManager
import io.github.osilvfe.dsusideloader.model.DsuSlots
import io.github.osilvfe.dsusideloader.model.Session
import io.github.osilvfe.dsusideloader.service.PrivilegedProvider

/**
 * Install images via DSU app
 * Supported modes are: Shizuku (as shell or root), root and system
 */
open class DsuInstallationHandler(
    private val session: Session,
    private val storageManager: StorageManager,
    private val onFailure: (Throwable) -> Unit = {},
) {

    private val tag = this.javaClass.simpleName

    /** The picked document does not expose a real path the system installer can open. */
    class PackageUriUnresolvableException : IOException()

    /** Multi-slot installations need Android 12, which is what added the slot extra. */
    class DsuSlotUnsupportedException : IOException()

    private val slot: String
        get() = DsuSlots.sanitize(session.targetDsuSlot)

    fun startInstallation() {
        if (session.preferences.isUnmountSdCard) {
            unmountSdTemporary()
        }
        // Resolving the real path behind a content URI touches the storage provider, so keep it
        // off the caller's (main) thread.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            if (slot != DsuSlots.DEFAULT && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                Log.e(tag, "Slot $slot was requested on API ${Build.VERSION.SDK_INT}")
                onFailure(DsuSlotUnsupportedException())
                return@launch
            }
            val fileUri = try {
                preparePackageUri()
            } catch (t: Throwable) {
                Log.e(tag, "Unable to prepare the package for the system installer", t)
                onFailure(t)
                return@launch
            }
            forwardInstallationToDSU(fileUri)
        }
    }

    /**
     * com.android.dynsystem picks the package format from the URL suffix only, so an opaque
     * document URI has to be turned into the file URL it points at. Nothing is copied: the
     * workspace folder is never cleaned up on this path, a copy would just linger there.
     */
    private fun preparePackageUri(): Uri {
        val uri = session.dsuInstallation.uri
        val resolved = storageManager.resolveSystemInstallerUri(uri)
        if (resolved == null) {
            throw PackageUriUnresolvableException()
        }
        if (resolved != uri) {
            Log.d(tag, "Resolved $uri to $resolved")
        }
        return resolved
    }

    private fun forwardInstallationToDSU(fileUri: Uri) {
        val userdataSize = session.userSelection.userSelectedUserdata
        val length = session.dsuInstallation.fileSize

        PrivilegedProvider.run {
            setDynProp()
            forceStopPackage("com.android.dynsystem")

            val dynIntent = Intent()
            dynIntent.setClassName(
                "com.android.dynsystem",
                "com.android.dynsystem.VerificationActivity",
            )
            dynIntent.flags += Intent.FLAG_ACTIVITY_NEW_TASK
            dynIntent.action = "android.os.image.action.START_INSTALL"
            dynIntent.data = fileUri
            dynIntent.putExtra("KEY_USERDATA_SIZE", userdataSize)
            dynIntent.putExtra("KEY_SYSTEM_SIZE", length)
            // Android 12+ installs into /data/gsi/dsu/<slot>; older releases ignore the extra
            // and always use the single legacy slot, which is why it is only sent from S on.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                dynIntent.putExtra("KEY_DSU_SLOT", slot)
            }

            Log.d(tag, "Starting DSU VerificationActivity: $dynIntent")
            startActivity(dynIntent)
        }
    }

    private fun unmountSdTemporary() {
        val volumes: List<VolumeInfo> =
            PrivilegedProvider.getService().volumes
        val volumesUnmount: ArrayList<String> = ArrayList()
        for (volume in volumes)
            if (volume.id.contains("public")) {
                PrivilegedProvider.run { unmount(volume.id) }
                volumesUnmount.add(volume.id)
                Log.d(tag, "Volume unmounted: ${volume.id}")
            }
        if (volumesUnmount.size > 0) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                delay(30 * 1000)
                for (volume in volumesUnmount) {
                    Log.d(tag, "Volume remounted: $volume")
                    PrivilegedProvider.run { mount(volume) }
                }
            }
        }
    }
}
