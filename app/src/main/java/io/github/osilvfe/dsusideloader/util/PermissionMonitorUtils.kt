package io.github.osilvfe.dsusideloader.util

import android.util.Log
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * ColorOS/oxygenOS permission monitoring ("权限监控").
 *
 * While it is enabled, com.android.shell loses android.permission.GRANT_RUNTIME_PERMISSIONS, so
 * `pm grant` and any grant performed from a Shizuku shell service fail with a SecurityException.
 * The switch is exposed as a system property; other ROMs do not have it at all, in which case the
 * state is unknown and nothing is assumed.
 */
object PermissionMonitorUtils {

    private const val TAG = "PermissionMonitorUtils"
    private const val COLOR_OS_PERMISSION_MONITOR_PROP = "persist.sys.permission.enable"

    /**
     * Returns true when the ColorOS permission monitoring is enabled, false when it is disabled, or
     * null when this device does not expose the switch (any non-ColorOS ROM) or the read failed.
     */
    fun isColorOsPermissionMonitorEnabled(): Boolean? {
        val value = runCatching {
            val systemProperties = Class.forName("android.os.SystemProperties")
            HiddenApiBypass.invoke(
                systemProperties,
                null,
                "get",
                COLOR_OS_PERMISSION_MONITOR_PROP,
            ) as? String
        }.onFailure {
            Log.w(TAG, "Unable to read $COLOR_OS_PERMISSION_MONITOR_PROP", it)
        }.getOrNull()

        return when (value) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }
}
