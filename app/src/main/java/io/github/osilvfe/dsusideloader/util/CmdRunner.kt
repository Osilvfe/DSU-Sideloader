package io.github.osilvfe.dsusideloader.util

import android.os.Process
import android.util.Log
import com.topjohnwu.superuser.CallbackList
import com.topjohnwu.superuser.Shell
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import io.github.osilvfe.dsusideloader.BuildConfig
import io.github.osilvfe.dsusideloader.ILogcatListener
import io.github.osilvfe.dsusideloader.service.PrivilegedProvider

object CmdRunner {

    private const val tag = "CmdRunner"
    private const val SERVICE_CONNECT_TIMEOUT_MS = 5_000L

    var process: java.lang.Process? = null

    /**
     * Set while [runReadEachLine] streams through the privileged service. It is counted down by
     * [destroy], which is how the caller stops the stream.
     */
    @Volatile
    private var logcatDone: CountDownLatch? = null

    fun run(cmd: String): String {
        if (Shell.getShell().isRoot) {
            return Shell.cmd(cmd).exec().out.toString()
        }
        val service = privilegedService()
        if (service != null) {
            return runCatching { service.runCommand(cmd) }.getOrDefault("")
        }
        var output = ""
        runCommand(cmd) { output += "$it\n" }
        return output
    }

    fun runReadEachLine(cmd: String, onReceive: (String) -> Unit) {
        if (Shell.getShell().isRoot) {
            val callbackList: CallbackList<String> = object : CallbackList<String>() {
                override fun onAddElement(s: String) {
                    onReceive(s)
                }
            }
            Shell.cmd(cmd).to(callbackList, callbackList).submit()
            return
        }

        val service = privilegedService()
        if (service != null) {
            val listener = object : ILogcatListener.Stub() {
                override fun onLogLine(line: String?) {
                    line?.let(onReceive)
                }
            }
            val done = CountDownLatch(1)
            logcatDone = done
            try {
                service.registerLogcatListener(listener)
                service.startLogcat(cmd)
                while (!done.await(1, TimeUnit.SECONDS)) {
                    if (Thread.currentThread().isInterrupted) break
                }
            } catch (t: Throwable) {
                Log.w(tag, "Unable to stream command through the privileged service", t)
            } finally {
                logcatDone = null
                runCatching { service.stopLogcat() }
            }
            return
        }

        runCommand(cmd, onReceive)
    }

    /**
     * Running commands from the app process itself is a last resort: since Android 16 reading the
     * log buffer that way makes the system show an "allow reading all device logs" dialog, which
     * steals focus from the DSU verification screen and cancels the installation. The privileged
     * service (shell or root) avoids it entirely.
     */
    private fun privilegedService(): io.github.osilvfe.dsusideloader.IPrivilegedService? {
        // The installation starts right after the service was asked to launch the system
        // installer, so the binder may still be connecting. Wait for it instead of falling back
        // to the app process, which would trigger the READ_LOGS consent dialog.
        var waited = 0L
        var service = PrivilegedProvider.connection.SERVICE
        while (service == null && waited < SERVICE_CONNECT_TIMEOUT_MS) {
            Thread.sleep(100)
            waited += 100
            service = PrivilegedProvider.connection.SERVICE
        }
        service ?: return null

        val uid = runCatching { service.uid }.getOrNull() ?: return null
        // A privileged service that runs in this very process (system mode) cannot help here.
        if (uid == Process.myUid()) return null
        return service
    }

    private fun runCommand(cmd: String, onReceive: (String) -> Unit) {
        process = ProcessBuilder("/bin/sh", "-c", cmd).start()
        try {
            val bufferedReader = BufferedReader(InputStreamReader(process!!.inputStream))
            var line: String?
            while (bufferedReader.readLine().also { line = it } != null) {
                line?.takeIf { it.isNotEmpty() }?.let(onReceive)
            }
        } catch (_: IOException) {
        }
    }

    fun destroy() {
        logcatDone?.countDown()
        logcatDone = null
        runCatching { PrivilegedProvider.connection.SERVICE?.stopLogcat() }

        if (Shell.getShell().isRoot) {
            Shell.getShell().close()
            Shell.getShell()
            return
        }
        process?.destroy()
        process = null
    }
}
