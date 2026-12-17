package ru.pavlig43.nocombro.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.util.HexFormat

private const val REPOSITORY = "pavlig43/Nocombro"
private const val MAX_MSI_BYTES = 2_000_000_000L
private const val METADATA_LIMIT = 1024 * 1024
private const val SIGNATURE_LIMIT = 4096
private val versionPattern = Regex("""(0|[1-9]\d{0,2})\.(0|[1-9]\d{0,2})\.(0|[1-9]\d{0,4})""")

// Windows Installer compares three numeric fields (8, 8 and 16 bits).
internal fun versionCode(value: String): Long {
    val match = requireNotNull(versionPattern.matchEntire(value))
    val (major, minor, patch) = match.destructured.toList().map(String::toLong)
    require(major <= 255 && minor <= 255 && patch <= 65535)
    return (major shl 24) + (minor shl 16) + patch
}

internal data class Release(val version: String, val size: Long) {
    val filename = "Nocombro-$version.msi"
}

internal fun parseRelease(json: String, current: String): Release? {
    val data = Json.parseToJsonElement(json).jsonObject
    if (data.getValue("draft").jsonPrimitive.boolean || data.getValue("prerelease").jsonPrimitive.boolean) return null
    val tag = data.getValue("tag_name").jsonPrimitive.content
    if (!tag.startsWith('v')) return null
    val version = tag.drop(1)
    if (!versionPattern.matches(version) || versionCode(version) <= versionCode(current)) return null

    val sizes = data.getValue("assets").jsonArray.associate { asset ->
        asset.jsonObject.getValue("name").jsonPrimitive.content to asset.jsonObject.getValue("size").jsonPrimitive.long
    }
    val filename = "Nocombro-$version.msi"
    val size = sizes[filename] ?: return null
    if (size !in 1..MAX_MSI_BYTES) return null
    if (listOf(".sha256", ".sig").any { (sizes[filename + it] ?: 0) !in 1..SIGNATURE_LIMIT }) return null
    return Release(version, size)
}

internal class GitHubUpdates(
    private val key: PublicKey,
    private val latestUrl: String = "https://api.github.com/repos/$REPOSITORY/releases/latest",
    private val downloadUrl: String = "https://github.com/$REPOSITORY/releases/download",
) {
    fun latest(current: String): Release? =
        parseRelease(readSmall(latestUrl, METADATA_LIMIT).decodeToString(), current)

    fun download(release: Release, file: Path, progress: (Int) -> Unit): String {
        val url = "$downloadUrl/v${release.version}/${release.filename}"
        val checksum = readSmall("$url.sha256", SIGNATURE_LIMIT)
        val signature = readSmall("$url.sig", SIGNATURE_LIMIT)
        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(key)
        verifier.update(checksum)
        check(verifier.verify(signature)) { "Invalid update signature" }

        // Bind the signed digest to this exact version to prevent replay under a newer tag.
        val expected = checksum.decodeToString().take(64)
        require(expected.matches(Regex("[a-f0-9]{64}")))
        require(checksum.decodeToString() == "$expected  ${release.filename}\n")
        val digest = MessageDigest.getInstance("SHA-256")
        read(url) { input ->
            Files.newOutputStream(file).use { output ->
                val buffer = ByteArray(64 * 1024)
                var received = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    received += count
                    check(received <= release.size)
                    output.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                    progress((received * 100 / release.size).toInt())
                }
                check(received == release.size)
            }
        }
        check(HexFormat.of().formatHex(digest.digest()) == expected) { "Invalid MSI checksum" }
        return expected
    }

    private fun readSmall(url: String, limit: Int) = read(url) { input ->
        input.readNBytes(limit + 1).also { check(it.size <= limit) }
    }

    private fun <T> read(url: String, block: (InputStream) -> T): T {
        val connection = URI.create(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", "Nocombro-Desktop")
            check(connection.responseCode == HttpURLConnection.HTTP_OK) { "HTTP ${connection.responseCode}" }
            return connection.inputStream.use(block)
        } finally {
            connection.disconnect()
        }
    }
}
