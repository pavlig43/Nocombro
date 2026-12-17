package ru.pavlig43.nocombro.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import ru.pavlig43.rootnocombro.api.ui.UpdateStatus
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import kotlin.time.Duration.Companion.hours

internal class DesktopUpdater(
    private val current: String,
    private val github: GitHubUpdates,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val install: (Path, String) -> Unit,
) {
    private val state = MutableStateFlow<UpdateStatus?>(null)
    val status = state.asStateFlow()
    private var release: Release? = null

    suspend fun watch() {
        while (true) {
            checkLatest()
            delay(4.hours)
        }
    }

    // Called on the Compose dispatcher. Only network, file and process work goes to IO.
    suspend fun checkLatest() {
        val latest = try {
            withContext(io) { github.latest(current) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return
        }
        if (state.value is UpdateStatus.Downloading || state.value == UpdateStatus.Installing) return
        if (latest != release) {
            release = latest
            state.value = latest?.let { UpdateStatus.Available }
        }
    }

    suspend fun update(exit: () -> Unit) {
        val target = release ?: return
        val before = state.value
        if (before != UpdateStatus.Available && before != UpdateStatus.Failed) return
        if (!state.compareAndSet(before, UpdateStatus.Downloading(0))) return
        try {
            withContext(io) {
                val file = Files.createTempFile("Nocombro-", ".msi")
                try {
                    val hash = github.download(target, file) { state.value = UpdateStatus.Downloading(it) }
                    state.value = UpdateStatus.Installing
                    install(file, hash)
                } catch (error: Exception) {
                    Files.deleteIfExists(file)
                    throw error
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            state.value = UpdateStatus.Failed
            return
        }
        exit()
    }
}

internal fun packagedUpdater(): DesktopUpdater? {
    if (!System.getProperty("os.name").startsWith("Windows")) return null
    val executable = System.getProperty("jpackage.app-path")?.let { Path.of(it) } ?: return null
    // Gradle runDistributable also uses a jpackage launcher.
    if (executable.toString().replace('\\', '/').contains("/build/compose/binaries/", ignoreCase = true)) return null
    val version = System.getProperty("jpackage.app-version") ?: return null
    val encoded = updateResource("update-public.der.b64").trim()
    val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(encoded)))
    return DesktopUpdater(version, GitHubUpdates(key)) { file, hash ->
        startInstaller(executable, file, hash)
    }
}

internal fun updateResource(name: String): String =
    requireNotNull(DesktopUpdater::class.java.getResourceAsStream("/$name")).bufferedReader().use { it.readText() }
