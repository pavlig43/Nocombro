package ru.pavlig43.nocombro.update

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import ru.pavlig43.rootnocombro.api.ui.UpdateStatus
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.HexFormat
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.hours

class DesktopUpdaterTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val base = "http://127.0.0.1:${server.address.port}"
    private val github = GitHubUpdates(keys.public, "$base/latest", base)
    private val name = "Nocombro-1.0.10.msi"
    private val url = "/v1.0.10/$name"
    private val msi = ByteArray(150_000) { it.toByte() }
    private val hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(msi))
    private val responses = ConcurrentHashMap<String, ByteArray>()
    private val json = """{
        "draft":false,"prerelease":false,"tag_name":"v1.0.10",
        "assets":[{"name":"$name","size":${msi.size}},
                  {"name":"$name.sha256","size":86},{"name":"$name.sig","size":256}]
    }"""

    @Before
    fun serve() {
        responses["/latest"] = json.toByteArray()
        responses[url] = msi
        sign(name)
        server.createContext("/") { exchange ->
            exchange.use {
                val data = responses[it.requestURI.path]
                if (data == null) {
                    it.sendResponseHeaders(503, -1)
                } else {
                    it.sendResponseHeaders(200, data.size.toLong())
                    it.responseBody.write(data)
                }
            }
        }
        server.start()
    }

    private fun sign(filename: String) {
        val checksum = "$hash  $filename\n".toByteArray()
        responses["$url.sha256"] = checksum
        responses["$url.sig"] = Signature.getInstance("SHA256withRSA").run {
            initSign(keys.private)
            update(checksum)
            sign()
        }
    }

    @After
    fun stop() = server.stop(0)

    @Test
    fun onlyNewerCompleteStableVersionsAreOffered() {
        assertEquals(Release("1.0.10", msi.size.toLong()), github.latest("1.0.9"))
        for (installed in listOf("1.0.10", "1.1.0", "2.0.0")) assertNull(github.latest(installed))
        for (invalid in listOf(
            json.replace("false", "true"),
            json.replace("v1.0.10", "v1.0.11-beta"),
            json.replace(".sig", ".missing"),
            json.replace(".sha256", ".txt"),
        )) assertNull(parseRelease(invalid, "1.0.0"))
        for (invalid in listOf("1.0", "1.0.01", "256.0.0", "1.256.0", "1.0.65536")) {
            assertThrows(IllegalArgumentException::class.java) { versionCode(invalid) }
        }
        assertTrue(versionCode("2.0.0") > versionCode("1.255.65535"))
        assertNull(packagedUpdater())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun offlineAtStartupThenRetryAfterFourHours() = runTest {
        responses.remove("/latest")
        val updater = DesktopUpdater("1.0.9", github, StandardTestDispatcher(testScheduler)) { _, _ -> fail() }
        backgroundScope.launch { updater.watch() }
        runCurrent()
        assertNull(updater.status.value)
        responses["/latest"] = json.toByteArray()
        advanceTimeBy(4.hours)
        assertNull(updater.status.value)
        runCurrent()
        assertEquals(UpdateStatus.Available, updater.status.value)
    }

    @Test
    fun reportsProgressAndChecksFileContents() {
        val file = Files.createTempFile("update-test", ".msi")
        try {
            val progress = mutableListOf<Int>()
            assertEquals(hash, github.download(requireNotNull(github.latest("1.0.0")), file, progress::add))
            assertArrayEquals(msi, Files.readAllBytes(file))
            assertTrue(progress.any { it in 1..99 })
            assertEquals(progress.sorted(), progress)
            assertEquals(100, progress.last())
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun damageForgeryReplayAndShortDownloadNeverStartInstaller() = runBlocking {
        val updater = DesktopUpdater("1.0.9", github) { _, _ -> fail("Installer started") }
        updater.checkLatest()
        suspend fun rejected() {
            updater.update { fail("Unexpected exit") }
            assertEquals(UpdateStatus.Failed, updater.status.value)
        }
        responses[url] = msi.copyOf(msi.size - 1)
        rejected()
        responses[url] = msi.reversedArray()
        rejected()
        responses[url] = msi
        responses["$url.sig"] = ByteArray(256)
        rejected()
        sign("Nocombro-1.0.8.msi")
        rejected()
        sign(name)
        responses["$url.sha256"] = "$hash  $name".toByteArray()
        rejected()
    }

    @Test
    fun retriesAfterFailureAndDoubleClickStartsOnlyOneInstaller() = runBlocking {
        var attempts = 0
        var exits = 0
        lateinit var downloaded: Path
        val updater = DesktopUpdater("1.0.9", github) { file, digest ->
            downloaded = file
            assertEquals(hash, digest)
            if (++attempts == 1) error("PowerShell blocked")
            Files.delete(file)
        }
        updater.checkLatest()
        responses.remove(url)
        updater.update { exits++ }
        assertEquals(0, attempts)
        assertEquals(UpdateStatus.Failed, updater.status.value)
        responses[url] = msi
        updater.update { exits++ }
        assertFalse(Files.exists(downloaded))
        assertEquals(0, exits)
        assertEquals(UpdateStatus.Failed, updater.status.value)
        val clicks = List(2) { launch { updater.update { exits++ } } }
        clicks.forEach { it.join() }
        assertEquals(UpdateStatus.Installing, updater.status.value)
        assertEquals(2, attempts)
        assertEquals(1, exits)
    }

    private companion object {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    }
}
