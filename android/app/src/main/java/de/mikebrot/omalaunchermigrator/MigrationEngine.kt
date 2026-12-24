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
import org.json.JSONArray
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
    val certSha256: String = "",
    val certSha256Short: String = ""
)

data class ReleaseAssetInfo(
    val repo: String,
    val tag: String,
    val title: String,
    val apkName: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val publishedAt: String = ""
)

data class ApkCompatReport(
    val valid: Boolean,
    val file: File,
    val packageId: String = "",
    val versionName: String = "",
    val versionCode: Long = 0L,
    val minSdk: Int = 0,
    val certSha256: String = "",
    val certSha256Short: String = "",
    val sdkCompatible: Boolean = true,
    val installedConflict: InstalledLauncherInfo? = null,
    val signatureMismatch: Boolean = false,
    val isDowngrade: Boolean = false,
    val summary: String = ""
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
    const val REPO_EXTENDED_POCO = "MikeBrot/omalauncher-extended-poco"
    const val REPO_MIGRATOR = "MikeBrot/omalauncher-migrator"

    const val CMD_EXPORT_WEB = "curl -fsSL https://raw.githubusercontent.com/MikeBrot/omalauncher-migrator/main/scripts/export-omalauncher.sh | bash"
    const val CMD_RESTORE_WEB = "curl -fsSL https://raw.githubusercontent.com/MikeBrot/omalauncher-migrator/main/scripts/restore-omalauncher.sh | bash"

    fun currentAppVersion(context: Context): String {
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            info.versionName ?: "1.3.0"
        } catch (_: Exception) {
            "1.3.0"
        }
    }

    fun compareVersions(v1: String, v2: String): Int {
        val parts1 = v1.trim().removePrefix("v").removePrefix("V").split(Regex("[^0-9]+")).filter { it.isNotEmpty() }.map { it.toIntOrNull() ?: 0 }
        val parts2 = v2.trim().removePrefix("v").removePrefix("V").split(Regex("[^0-9]+")).filter { it.isNotEmpty() }.map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(parts1.size, parts2.size)
        for (i in 0 until maxLen) {
            val a = parts1.getOrElse(i) { 0 }
            val b = parts2.getOrElse(i) { 0 }
            if (a != b) return a.compareTo(b)
        }
        return 0
    }

    suspend fun fetchLatestSingle(repo: String): ReleaseAssetInfo? {
        return fetchAllReleases(repo).getOrNull()?.firstOrNull()
    }

    suspend fun checkSelfUpdate(context: Context): ReleaseAssetInfo? {
        val latest = fetchLatestSingle(REPO_MIGRATOR) ?: return null
        val cur = currentAppVersion(context)
        return if (compareVersions(latest.tag, cur) > 0) latest else null
    }

    fun deviceSummary(): String {
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        return "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · $abi"
    }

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
            val (shaFull, shaShort) = computeSha256(certBytes)
            InstalledLauncherInfo(
                packageId = packageId,
                installed = true,
                versionName = info.versionName ?: "unbekannt",
                versionCode = vCode,
                certSha256 = shaFull,
                certSha256Short = shaShort
            )
        } catch (_: Exception) {
            InstalledLauncherInfo(packageId = packageId, installed = false)
        }
    }

    fun inspectApkCompatibility(context: Context, apkFile: File): ApkCompatReport {
        val pm = context.packageManager
        return try {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                @Suppress("DEPRECATION")
                PackageManager.GET_SIGNATURES
            }
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            } ?: return ApkCompatReport(
                valid = false,
                file = apkFile,
                summary = "APK konnte von Android nicht gelesen werden (beschädigt oder ungültiges Paket)"
            )

            val pkg = info.packageName ?: ""
            val vName = info.versionName ?: "unbekannt"
            val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            val minSdk = info.applicationInfo?.minSdkVersion ?: 0
            val certBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray()
            }
            val (shaFull, shaShort) = computeSha256(certBytes)
            val sdkOk = minSdk <= Build.VERSION.SDK_INT

            val installed = if (pkg.isNotBlank()) inspectPackage(context, pkg) else InstalledLauncherInfo(pkg, false)
            val sigMismatch = installed.installed && installed.certSha256.isNotBlank() && shaFull.isNotBlank() && installed.certSha256 != shaFull
            val downgrade = installed.installed && vCode > 0 && installed.versionCode > 0 && vCode < installed.versionCode

            val summary = when {
                !sdkOk -> "Nicht kompatibel: Benötigt mindestens Android API $minSdk (Gerät hat API ${Build.VERSION.SDK_INT})"
                sigMismatch -> "Signatur-Konflikt: $pkg v${installed.versionName} ist mit anderem Schlüssel installiert — zuerst deinstallieren!"
                downgrade -> "Downgrade erkannt: Installiert ist v${installed.versionName} (${installed.versionCode}), APK ist v$vName ($vCode) — zuerst deinstallieren!"
                installed.installed -> "✓ Kompatibles direktes Update über $pkg v${installed.versionName}"
                else -> "✓ Kompatible Neuinstallation ($pkg v$vName)"
            }

            ApkCompatReport(
                valid = true,
                file = apkFile,
                packageId = pkg,
                versionName = vName,
                versionCode = vCode,
                minSdk = minSdk,
                certSha256 = shaFull,
                certSha256Short = shaShort,
                sdkCompatible = sdkOk,
                installedConflict = if (installed.installed) installed else null,
                signatureMismatch = sigMismatch,
                isDowngrade = downgrade,
                summary = summary
            )
        } catch (e: Exception) {
            ApkCompatReport(
                valid = false,
                file = apkFile,
                summary = "APK-Prüfung fehlgeschlagen: ${e.message}"
            )
        }
    }

    suspend fun fetchAllReleases(repo: String): Result<List<ReleaseAssetInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanRepo = repo.trim().removePrefix("https://github.com/").trim('/')
            if (!cleanRepo.contains("/")) error("Ungültiges Repository-Format (erwartet: owner/repo)")
            val url = URL("https://api.github.com/repos/$cleanRepo/releases?per_page=100")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 10000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "OmalauncherMigrator/1.1")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                error("GitHub API HTTP $code für $cleanRepo")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val arr = JSONArray(body)
            val list = mutableListOf<ReleaseAssetInfo>()
            for (i in 0 until arr.length()) {
                val rel = arr.getJSONObject(i)
                val tag = rel.optString("tag_name", "")
                val title = rel.optString("name", tag).ifBlank { tag }
                val pub = rel.optString("published_at", "").take(10)
                val assets = rel.optJSONArray("assets") ?: continue
                for (j in 0 until assets.length()) {
                    val a = assets.getJSONObject(j)
                    val name = a.optString("name", "")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        val dlUrl = a.optString("browser_download_url", "")
                        if (dlUrl.isNotBlank()) {
                            list.add(
                                ReleaseAssetInfo(
                                    repo = cleanRepo,
                                    tag = tag,
                                    title = title,
                                    apkName = name,
                                    apkUrl = dlUrl,
                                    apkSizeBytes = a.optLong("size", 0L),
                                    publishedAt = pub
                                )
                            )
                        }
                    }
                }
            }
            if (list.isEmpty()) error("Keine .apk Releases in $cleanRepo gefunden")
            list
        }
    }

    suspend fun downloadApk(
        context: Context,
        asset: ReleaseAssetInfo,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = "${asset.repo.replace('/', '_')}_${asset.tag}_${asset.apkName}"
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val target = File(context.cacheDir, safeName)
            val conn = (URL(asset.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 30000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "OmalauncherMigrator/1.1")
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

    suspend fun copyLocalApkToCache(context: Context, uri: Uri, displayName: String): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "local.apk" }
                val target = File(context.cacheDir, safeName)
                context.contentResolver.openInputStream(uri)?.use { ins ->
                    FileOutputStream(target).use { out ->
                        ins.copyTo(out)
                    }
                } ?: error("Lokale APK konnte nicht gelesen werden")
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

    suspend fun copyBackupToLocalDownloads(context: Context, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Backup-Datei konnte nicht gelesen werden")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val relPath = "${Environment.DIRECTORY_DOWNLOADS}/omalauncher-migration"
                // Remove old omalauncher-migration-latest.tar.gz if present in MediaStore
                try {
                    context.contentResolver.delete(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH} LIKE ?",
                        arrayOf("omalauncher-migration-latest.tar.gz", "%omalauncher-migration%")
                    )
                } catch (_: Exception) {
                }
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, "omalauncher-migration-latest.tar.gz")
                    put(MediaStore.Downloads.MIME_TYPE, "application/gzip")
                    put(MediaStore.Downloads.RELATIVE_PATH, relPath)
                }
                val outUri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("Konnte Backup nicht in Downloads speichern")
                context.contentResolver.openOutputStream(outUri)?.use { it.write(bytes) }
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "omalauncher-migration")
                dir.mkdirs()
                File(dir, "omalauncher-migration-latest.tar.gz").writeBytes(bytes)
            }
            "Lokal gespeichert unter Downloads/omalauncher-migration/omalauncher-migration-latest.tar.gz (${formatSize(bytes.size.toLong())})"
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

    private fun computeSha256(certBytes: ByteArray?): Pair<String, String> {
        if (certBytes == null) return "" to ""
        val digest = MessageDigest.getInstance("SHA-256").digest(certBytes)
        val full = digest.joinToString(":") { b -> String.format(Locale.US, "%02X", b) }
        val short = digest.take(6).joinToString(":") { b -> String.format(Locale.US, "%02X", b) }
        return full to short
    }

    private fun fetchTextBytes(urlStr: String): ByteArray {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("User-Agent", "OmalauncherMigrator/1.1")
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
