package io.github.osilvfe.dsusideloader.service

import android.content.ComponentName
import android.os.Binder
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku
import io.github.osilvfe.dsusideloader.BuildConfig
import io.github.osilvfe.dsusideloader.IPrivilegedService

object PrivilegedProvider {

    private val tag = this.javaClass.simpleName

    var connection = Connection()

    /**
     * Token owned by the app process. The privileged service watches it so it can stop itself when
     * the app is gone, even if the app had no chance to unbind (e.g. killed by the system).
     */
    private val clientToken = Binder()

    /**
     * False after Shizuku's binder died (Shizuku/Sui stopped or was updated). Calls fail fast
     * instead of waiting 20 seconds for a service that cannot come back on its own.
     */
    @Volatile
    private var binderAvailable = true

    /**
     * User service settings. Without daemon the service lives exactly as long as the app process,
     * which is what it should do for normal operation. Only the READ_LOGS grant needs a daemon,
     * because that grant makes the system kill the app before it can relaunch itself.
     */
    fun userServiceArgs(daemon: Boolean): Shizuku.UserServiceArgs =
        Shizuku.UserServiceArgs(
            ComponentName(BuildConfig.APPLICATION_ID, PrivilegedService::class.java.name),
        )
            .daemon(daemon)
            .processNameSuffix("service")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)

    /**
     * Binds the user service as a daemon, which is only needed for the READ_LOGS grant: that grant
     * makes the system kill the app process, and a regular service would be torn down before it
     * could relaunch the app.
     *
     * Shizuku records user services per component, so the regular service is destroyed first and
     * the daemon one is bound through a new connection - rebinding the same connection never gets
     * a callback.
     */
    fun bindDaemonUserService(timeoutMs: Long = 20_000): IPrivilegedService? {
        runCatching { Shizuku.unbindUserService(userServiceArgs(false), connection, true) }
            .onFailure { Log.w(tag, "Unable to stop the regular user service", it) }
        connection.SERVICE = null
        // Give Shizuku a moment to drop the old record, otherwise it keeps the non-daemon service.
        Thread.sleep(500)

        val daemonConnection = Connection()
        runCatching { Shizuku.bindUserService(userServiceArgs(true), daemonConnection) }
            .onFailure {
                Log.e(tag, "Unable to bind the daemon user service", it)
                return null
            }
        val deadline = System.currentTimeMillis() + timeoutMs
        while (daemonConnection.SERVICE == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(200)
        }
        val service = daemonConnection.SERVICE
        if (service == null) {
            Log.e(tag, "Daemon user service did not connect within ${timeoutMs}ms")
            restoreRegularUserService()
            return null
        }
        runCatching { service.connect(clientToken) }
        return service
    }

    /**
     * Brings the app back onto a regular user service after a daemon bind or a failed grant, so a
     * failed attempt does not leave the UI without a privileged service.
     */
    fun restoreRegularUserService(timeoutMs: Long = 10_000): Boolean {
        val freshConnection = Connection()
        runCatching { Shizuku.bindUserService(userServiceArgs(false), freshConnection) }
            .onFailure {
                Log.e(tag, "Unable to restore the regular user service", it)
                return false
            }
        val deadline = System.currentTimeMillis() + timeoutMs
        while (freshConnection.SERVICE == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(200)
        }
        if (freshConnection.SERVICE == null) {
            Log.e(tag, "The regular user service did not come back within ${timeoutMs}ms")
            return false
        }
        connection = freshConnection
        runCatching { freshConnection.SERVICE?.connect(clientToken) }
        return true
    }

    fun setBinderAvailable(available: Boolean) {
        binderAvailable = available
        if (!available) {
            connection.SERVICE = null
        }
    }

    fun run(
        onFail: () -> Unit = {},
        onConnected: suspend IPrivilegedService.() -> Unit,
    ) {
        fun service() = this.connection.SERVICE!!
        CoroutineScope(Dispatchers.IO).launch {
            if (!binderAvailable) {
                Log.w(tag, "Privileged service is unavailable, Shizuku binder died")
                onFail()
                return@launch
            }
            if (isConnected()) {
                runCatching { service().connect(clientToken) }
                try {
                    onConnected(service())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(tag, "Privileged service call failed.", e)
                    onFail()
                }
                return@launch
            }
            var timeout = 0
            while (!isConnected()) {
                timeout += 1000
                if (timeout > 20000) {
                    Log.e(tag, "Service unavailable.")
                    onFail()
                    return@launch
                }
                delay(1000)
                Log.d(tag, "Service unavailable, checking again in 1s.. [${timeout / 1000}s/20s]")
            }
            Log.d(tag, "IPrivilegedService available, uid: ${service().uid}")
            runCatching { service().connect(clientToken) }
            try {
                onConnected(service())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(tag, "Privileged service call failed.", e)
                onFail()
            }
        }
    }

    // Blocking
    fun getService(): IPrivilegedService {
        var timeout = 0
        while (!isConnected()) {
            timeout += 1000
            if (timeout > 20000) {
                throw Exception("Service unavailable.")
            }
            Thread.sleep(1000)
        }
        val service = this.connection.SERVICE!!
        runCatching { service.connect(clientToken) }
        return service
    }

    // Blocking
    fun isRoot(): Boolean {
        return this.getService().uid == 0
    }

    fun isConnected(): Boolean {
        return this.connection.SERVICE != null
    }
}
