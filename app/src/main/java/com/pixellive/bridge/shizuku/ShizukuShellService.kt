package com.pixellive.bridge.shizuku

import androidx.annotation.Keep
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.system.exitProcess

/**
 * Runs inside Shizuku's UID 2000 (adb shell) process via Shizuku.bindUserService.
 */
@Keep
class ShizukuShellService : IShizukuShellService.Stub() {

    override fun exec(command: String?): String {
        if (command.isNullOrBlank()) return ""
        return try {
            val process = ProcessBuilder("sh", "-c", command)
                .redirectErrorStream(true)
                .start()
            val output = BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                reader.readText()
            }
            val exitCode = process.waitFor()
            if (exitCode == 0) output.trim() else "ERR($exitCode): ${output.trim()}"
        } catch (t: Throwable) {
            "ERR: ${t.message}"
        }
    }

    override fun destroy() {
        exitProcess(0)
    }
}
