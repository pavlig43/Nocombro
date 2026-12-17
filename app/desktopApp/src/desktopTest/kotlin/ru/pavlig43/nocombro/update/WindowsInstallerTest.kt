package ru.pavlig43.nocombro.update

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.TimeUnit

class WindowsInstallerTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun helperRejectsChangedFileBeforeClosingApp() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val file = folder.newFile("changed.msi").toPath()
        val helper = installerProcess(file, file, "0".repeat(64)).start()
        assertTrue(helper.waitFor(15, TimeUnit.SECONDS))
        assertEquals(1, helper.exitValue())
        assertFalse(helper.inputReader().readText().contains("READY"))
    }

    @Test
    fun helperWaitsAndRestartsOnSuccessAndFailure() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        for (code in listOf(0, 3010, 1603)) {
            val file = folder.newFile("test package $code.msi").toPath()
            val launcher = file.resolveSibling("Nocombro.exe")
            val digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest())
            val builder = installerProcess(launcher, file, digest)
            val parent = ProcessBuilder(builder.command().first(), "-NoProfile", "-Command", "[Console]::ReadLine()").start()
            builder.environment()["NOCOMBRO_PARENT_PID"] = parent.pid().toString()
            // Stub only the external effects. Never invoke MSI, UAC, the GUI or the real launcher.
            val script = builder.command().removeLast()
                .replace("Start-Process", "Invoke-TestProcess")
                .replace("(New-Object -ComObject WScript.Shell).Popup", "Write-TestMessage")
            val stubs = """
                function Invoke-TestProcess {
                    param(${'$'}FilePath, ${'$'}ArgumentList, ${'$'}Verb, ${'$'}WorkingDirectory, [switch]${'$'}Wait, [switch]${'$'}PassThru)
                    if (${'$'}FilePath -eq ${'$'}env:NOCOMBRO_LAUNCHER) {
                        [Console]::WriteLine('RESTART')
                    } else {
                        [Console]::WriteLine((Split-Path -Leaf ${'$'}FilePath) + ' ' + ${'$'}Verb + ' ' + ${'$'}ArgumentList)
                        return [pscustomobject]@{ ExitCode = $code }
                    }
                }
                function Write-TestMessage { [Console]::WriteLine('ERROR') }
            """.trimIndent()
            builder.command().add(stubs + "\n" + script)
            val helper = builder.redirectErrorStream(true).start()
            try {
                val reader = helper.inputReader()
                assertEquals("READY", reader.readLine())
                assertTrue(helper.isAlive)
                assertThrows(java.io.IOException::class.java) { Files.delete(file) }
                parent.outputStream.close()
                assertTrue(helper.waitFor(15, TimeUnit.SECONDS))
                val lines = reader.readLines()
                assertEquals("msiexec.exe RunAs /i \"$file\" /passive /norestart", lines.first())
                assertEquals(code == 1603, "ERROR" in lines)
                assertEquals("RESTART", lines.last())
                assertFalse(Files.exists(file))
            } finally {
                parent.destroyForcibly()
                helper.destroyForcibly()
            }
        }
    }
}
