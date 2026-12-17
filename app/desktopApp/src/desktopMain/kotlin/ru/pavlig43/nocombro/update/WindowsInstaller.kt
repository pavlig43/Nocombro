package ru.pavlig43.nocombro.update

import java.nio.file.Path
import java.util.concurrent.TimeUnit

internal fun installerProcess(executable: Path, file: Path, hash: String): ProcessBuilder {
    val powershell = Path.of(System.getenv("SystemRoot"), "System32/WindowsPowerShell/v1.0/powershell.exe")
    val builder = ProcessBuilder(
        powershell.toString(), "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden",
        "-Command", updateResource("install-update.ps1"),
    ).directory(file.parent.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD)
    builder.environment().apply {
        put("NOCOMBRO_PARENT_PID", ProcessHandle.current().pid().toString())
        put("NOCOMBRO_LAUNCHER", executable.toString())
        put("NOCOMBRO_MSI", file.toString())
        put("NOCOMBRO_SHA256", hash)
    }
    return builder
}

internal fun startInstaller(executable: Path, file: Path, hash: String) {
    val helper = installerProcess(executable, file, hash).start()
    try {
        // Keep the application alive if Windows blocks PowerShell or the file cannot be locked.
        val output = helper.inputReader()
        val started = System.nanoTime()
        while (!output.ready() && helper.isAlive && System.nanoTime() - started < TimeUnit.SECONDS.toNanos(30)) {
            Thread.sleep(100)
        }
        check(output.ready() && output.readLine() == "READY" && helper.isAlive)
    } catch (error: Exception) {
        helper.destroyForcibly().waitFor()
        throw error
    }
}
