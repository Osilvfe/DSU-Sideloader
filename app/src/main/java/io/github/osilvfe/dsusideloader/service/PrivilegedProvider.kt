package io.github.osilvfe.dsusideloader.service

import android.os.Binder
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
