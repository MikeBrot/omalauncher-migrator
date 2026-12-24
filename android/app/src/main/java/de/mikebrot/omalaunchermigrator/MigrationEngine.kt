package de.mikebrot.omalaunchermigrator

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.GZIPInputStream

data class InstalledLauncherInfo(
    val packageId: String,
    val installed: Boolean,
    val versionName: String = "",
    val versionCode: Long = 0L,
    val certSha256Short: String = ""
)

data class ReleaseAssetInfo(
    val repo: String,
    val tag: String,
    val title: String,
    val apkName: String,
    val apkUrl: String,
    val apkSizeBytes: Long
)

data class VerifiedBackup(
    val ok: Boolean,
    val fileName: String = "",
    val sizeBytes: Long = 0L,
    val entryCount: Int = 0,
    val widgetCount: Int = 0,
    val scriptCount: Int = 0,
    val hasLayout: Boolean = false,
    val hasStyle: Boolean = false,
    val hasAssets: Boolean = false,
    val hasSsh: Boolean = false,
    val createdAt: String = "",
    val error: String = ""
)

object MigrationEngine {

    const val PKG_OMALAUNCHER = "dev.omalauncher"
    const val PKG_PROJEKT_LINK = "de.projektlink.omalauncher"

    const val REPO_OFFICIAL = "SimonSchubert/omalauncher"
    const val REPO_PROJEKT_LINK = "MikeBrot/projekt-link"
    const val REPO_MIGRATOR = "MikeBrot/omalauncher-migrator"

    const val CMD_EXPORT_LOCAL = "bash /sdcard/Download/omalauncher-migration/export-omalauncher.sh"
    const val CMD_EXPORT_WEB = "curl -fsSL https://raw.githubusercontent.com/MikeBrot/omalauncher-migrator/main/scripts/export-omalauncher.sh | bash"
    const val CMD_RESTORE_LOCAL = "bash /sdcard/Download/omalauncher-migration/restore-omalauncher.sh"
    const val CMD_RESTORE_WEB = "curl -fsSL https://raw.githubusercontent.com/MikeBrot/omalauncher-migrator/main/scripts/restore-omalauncher.sh | bash"

    fun inspectPackage(context: Context, packageId: String): InstalledLauncherInfo {
        val pm = context.packageManager
        return try {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                @Suppress("DEPRECATION")
                PackageManager.GET_SIGNATURES
            }
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageId, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageId, flags)
            }
            val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            val certBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray()
            }
            val shaShort = certBytes?.let { bytes ->
                val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                digest.take(6).joinToString(":") { b -> String.format(Locale.US, "%02X", b) }
            } ?: ""
            InstalledLauncherInfo(
                packageId = packageId,
                installed = true,
                versionName = info.versionName ?: "unbekannt",
                versionCode = vCode,
                certSha256Short = shaShort
            )
        } catch (_: Exception) {
            InstalledLauncherInfo(packageId = packageId, installed = false)
        }
    }

    suspend fun fetchLatestRelease(repo: String): Result<ReleaseAssetInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val url = URL("https://api.github.com/repos/$repo/releases/latest")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 10000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "OmalauncherMigrator/1.0")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                error("GitHub API HTTP $code")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val j = JSONObject(body)
            val tag = j.optString("tag_name", "")
            val title = j.optString("name", tag)
            val assets = j.optJSONArray("assets") ?: error("Keine Release-Dateien gefunden")
            var chosenName = ""
            var chosenUrl = ""
            var chosenSize = 0L
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name", "")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    chosenName = name
                    chosenUrl = a.optString("browser_download_url", "")
                    chosenSize = a.optLong("size", 0L)
                    if (!name.contains("debug", ignoreCase = true)) break
                }
            }
            if (chosenUrl.isBlank()) error("Keine .apk Datei im Release $tag gefunden")
            ReleaseAssetInfo(
                repo = repo,
                tag = tag,
                title = title,
                apkName = chosenName,
                apkUrl = chosenUrl,
                apkSizeBytes = chosenSize
            )
        }
    }

    suspend fun downloadApk(
        context: Context,
        asset: ReleaseAssetInfo,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val target = File(context.cacheDir, asset.apkName.ifBlank { "update.apk" })
            val conn = (URL(asset.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 30000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "OmalauncherMigrator/1.0")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                error("Download fehlgeschlagen (HTTP $code)")
            }
            val total = if (conn.contentLengthLong > 0) conn.contentLengthLong else asset.apkSizeBytes
            conn.inputStream.use { ins ->
                FileOutputStream(target).use { out ->
                    val buf = ByteArray(16384)
                    var downloaded = 0L
                    var read: Int
                    while (ins.read(buf).also { read = it } != -1) {
                        out.write(buf, 0, read)
                        downloaded += read
                        if (total > 0) {
                            onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            conn.disconnect()
            onProgress(1f)
            target
        }
    }

    suspend fun verifyBackupArchive(context: Context, uri: Uri, displayName: String): VerifiedBackup =
        withContext(Dispatchers.IO) {
            try {
                var totalSize = 0L
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    if (afd.length > 0) totalSize = afd.length
                }
                var entries = 0
                var owlCount = 0
                var scriptCount = 0
                var hasLayout = false
                var hasStyle = false
                var hasAssets = false
                var hasSsh = false
                var manifestJson: JSONObject? = null

                context.contentResolver.openInputStream(uri)?.use { rawIn ->
                    GZIPInputStream(BufferedInputStream(rawIn)).use { tarIn ->
                        val header = ByteArray(512)
                        while (readFully(tarIn, header)) {
                            if (header.all { it == 0.toByte() }) break
                            val name = extractTarString(header, 0, 100).trimStart('.', '/')
                            val sizeOctal = extractTarString(header, 124, 12).trim()
                            val entrySize = sizeOctal.toLongOrNull(8) ?: 0L
                            entries++

                            if (name == "manifest.json" && entrySize in 1..65536) {
                                val data = readBytesExact(tarIn, entrySize.toInt())
                                manifestJson = try {
                                    JSONObject(String(data, Charsets.UTF_8))
                                } catch (_: Exception) {
                                    null
                                }
                            } else {
                                skipExact(tarIn, entrySize)
                            }
                            val pad = (512 - (entrySize % 512)) % 512
                            if (pad > 0) skipExact(tarIn, pad)

                            if (name.endsWith(".owl")) owlCount++
                            if (name.startsWith("scripts/") && name.length > 8) scriptCount++
                            if (name.endsWith("layout.toml")) hasLayout = true
                            if (name.endsWith("style.toml")) hasStyle = true
                            if (name.contains("/assets/")) hasAssets = true
                            if (name.startsWith("ssh/") && name.length > 4) hasSsh = true
                        }
                    }
                } ?: return@withContext VerifiedBackup(ok = false, error = "Datei konnte nicht geöffnet werden")

                val m = manifestJson
                val finalWidgets = m?.optInt("widgetCount", owlCount) ?: owlCount
                val finalScripts = m?.optInt("scriptCount", scriptCount) ?: scriptCount
                val createdAt = m?.optString("createdAt", "") ?: ""

                if (entries == 0 || (finalWidgets == 0 && !hasLayout && !hasStyle)) {
                    VerifiedBackup(
                        ok = false,
                        fileName = displayName,
                        error = "Archiv enthält keine Omalauncher Widgets oder Konfiguration"
                    )
                } else {
                    VerifiedBackup(
                        ok = true,
                        fileName = displayName,
                        sizeBytes = totalSize,
                        entryCount = entries,
                        widgetCount = finalWidgets,
                        scriptCount = finalScripts,
                        hasLayout = m?.optBoolean("hasLayout", hasLayout) ?: hasLayout,
                        hasStyle = m?.optBoolean("hasStyle", hasStyle) ?: hasStyle,
                        hasAssets = m?.optBoolean("hasAssets", hasAssets) ?: hasAssets,
                        hasSsh = m?.optBoolean("hasSsh", hasSsh) ?: hasSsh,
                        createdAt = createdAt
                    )
                }
            } catch (e: Exception) {
                VerifiedBackup(
                    ok = false,
                    fileName = displayName,
                    error = "Archiv ungültig oder kein .tar.gz: ${e.message}"
                )
            }
        }

    suspend fun saveHelperScriptsToDownloads(context: Context): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val exportUrl = "https://raw.githubusercontent.com/$REPO_MIGRATOR/main/scripts/export-omalauncher.sh"
            val restoreUrl = "https://raw.githubusercontent.com/$REPO_MIGRATOR/main/scripts/restore-omalauncher.sh"
            val exportBytes = fetchTextBytes(exportUrl)
            val restoreBytes = fetchTextBytes(restoreUrl)
            writeToDownloads(context, "export-omalauncher.sh", exportBytes)
            writeToDownloads(context, "restore-omalauncher.sh", restoreBytes)
            "Skripte gespeichert in Downloads/omalauncher-migration/"
        }
    }

    private fun fetchTextBytes(urlStr: String): ByteArray {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("User-Agent", "OmalauncherMigrator/1.0")
        }
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            error("HTTP $code beim Laden der Skripte")
        }
        val bytes = conn.inputStream.readBytes()
        conn.disconnect()
        return bytes
    }

    private fun writeToDownloads(context: Context, name: String, bytes: ByteArray) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relPath = "${Environment.DIRECTORY_DOWNLOADS}/omalauncher-migration"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/x-shellscript")
                put(MediaStore.Downloads.RELATIVE_PATH, relPath)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Konnte $name nicht in Downloads anlegen")
            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "omalauncher-migration")
            dir.mkdirs()
            File(dir, name).writeBytes(bytes)
        }
    }

    private fun readFully(ins: InputStream, buf: ByteArray): Boolean {
        var offset = 0
        while (offset < buf.size) {
            val n = ins.read(buf, offset, buf.size - offset)
            if (n < 0) return false
            offset += n
        }
        return true
    }

    private fun readBytesExact(ins: InputStream, count: Int): ByteArray {
        val out = ByteArrayOutputStream(count)
        val buf = ByteArray(4096)
        var rem = count
        while (rem > 0) {
            val n = ins.read(buf, 0, minOf(buf.size, rem))
            if (n < 0) break
            out.write(buf, 0, n)
            rem -= n
        }
        return out.toByteArray()
    }

    private fun skipExact(ins: InputStream, count: Long) {
        var rem = count
        val buf = ByteArray(4096)
        while (rem > 0) {
            val n = ins.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
            if (n < 0) break
            rem -= n
        }
    }

    private fun extractTarString(buf: ByteArray, offset: Int, len: Int): String {
        var end = offset
        val limit = minOf(buf.size, offset + len)
        while (end < limit && buf[end] != 0.toByte()) end++
        return String(buf, offset, end - offset, Charsets.UTF_8)
    }

    fun formatSize(bytes: Long): String {
        return when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }
}
