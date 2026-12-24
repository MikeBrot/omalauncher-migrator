package de.mikebrot.omalaunchermigrator

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.launch
import java.io.File

private object MigratorColors {
    val Background = Color(0xFF11131A)
    val Card = Color(0xFF1A1E29)
    val CardSoft = Color(0xFF212636)
    val Border = Color(0xFF2B3247)
    val Foreground = Color(0xFFE6ECFF)
    val Muted = Color(0xFF838FA8)
    val Accent = Color(0xFF7AA2F7)
    val Green = Color(0xFF9ECE6A)
    val Yellow = Color(0xFFE0AF68)
    val Red = Color(0xFFF7768E)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = MigratorColors.Accent,
                    secondary = MigratorColors.Green,
                    background = MigratorColors.Background,
                    surface = MigratorColors.Card,
                    onBackground = MigratorColors.Foreground,
                    onSurface = MigratorColors.Foreground
                )
            ) {
                Surface(Modifier.fillMaxSize(), color = MigratorColors.Background) {
                    MigratorApp()
                }
            }
        }
    }
}

@Composable
private fun MigratorApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Sources: "official", "projektlink", "extended", "custom"
    var targetMode by remember { mutableStateOf("official") }
    var customRepo by remember { mutableStateOf("SimonSchubert/omalauncher") }

    var omaInfo by remember { mutableStateOf(MigrationEngine.inspectPackage(context, MigrationEngine.PKG_OMALAUNCHER)) }
    var plInfo by remember { mutableStateOf(MigrationEngine.inspectPackage(context, MigrationEngine.PKG_PROJEKT_LINK)) }

    var releases by remember { mutableStateOf<List<ReleaseAssetInfo>>(emptyList()) }
    var selectedRelease by remember { mutableStateOf<ReleaseAssetInfo?>(null) }
    var releaseFilter by remember { mutableStateOf("") }
    var showAllReleases by remember { mutableStateOf(false) }
    var releaseErr by remember { mutableStateOf("") }
    var loadingReleases by remember { mutableStateOf(false) }

    var compatReport by remember { mutableStateOf<ApkCompatReport?>(null) }
    var verifiedBackup by remember { mutableStateOf<VerifiedBackup?>(null) }
    var verifiedBackupUri by remember { mutableStateOf<Uri?>(null) }
    var selfUpdate by remember { mutableStateOf<ReleaseAssetInfo?>(null) }
    var omaLatest by remember { mutableStateOf<ReleaseAssetInfo?>(null) }
    var plLatest by remember { mutableStateOf<ReleaseAssetInfo?>(null) }
    var checkingUpdates by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var statusMsg by remember { mutableStateOf("Bereit — wähle beliebige Omalauncher-Version oder Fork") }
    val appVer = remember { MigrationEngine.currentAppVersion(context) }

    fun currentRepo(): String = when (targetMode) {
        "official" -> MigrationEngine.REPO_OFFICIAL
        "projektlink" -> MigrationEngine.REPO_PROJEKT_LINK
        "extended" -> MigrationEngine.REPO_EXTENDED_POCO
        else -> customRepo.trim()
    }

    fun refreshPackages() {
        omaInfo = MigrationEngine.inspectPackage(context, MigrationEngine.PKG_OMALAUNCHER)
        plInfo = MigrationEngine.inspectPackage(context, MigrationEngine.PKG_PROJEKT_LINK)
        compatReport?.let { rep ->
            if (rep.file.exists()) {
                compatReport = MigrationEngine.inspectApkCompatibility(context, rep.file)
            }
        }
    }

    fun loadReleases(repo: String) {
        scope.launch {
            loadingReleases = true
            releaseErr = ""
            compatReport = null
            val res = MigrationEngine.fetchAllReleases(repo)
            if (res.isSuccess) {
                val list = res.getOrNull().orEmpty()
                releases = list
                selectedRelease = list.firstOrNull()
            } else {
                releases = emptyList()
                selectedRelease = null
                releaseErr = res.exceptionOrNull()?.message ?: "Releases konnten nicht geladen werden"
            }
            loadingReleases = false
        }
    }

    fun checkAllUpdates() {
        scope.launch {
            checkingUpdates = true
            selfUpdate = MigrationEngine.checkSelfUpdate(context)
            omaLatest = MigrationEngine.fetchLatestSingle(MigrationEngine.REPO_OFFICIAL)
            plLatest = MigrationEngine.fetchLatestSingle(MigrationEngine.REPO_PROJEKT_LINK)
            checkingUpdates = false
        }
    }

    LaunchedEffect(Unit) {
        checkAllUpdates()
    }

    LaunchedEffect(targetMode) {
        refreshPackages()
        if (targetMode != "custom") {
            loadReleases(currentRepo())
        }
    }

    val backupPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val name = queryDisplayName(context, uri) ?: "backup.tar.gz"
                statusMsg = "Prüfe $name..."
                val v = MigrationEngine.verifyBackupArchive(context, uri, name)
                verifiedBackup = v
                verifiedBackupUri = if (v.ok) uri else null
                statusMsg = if (v.ok) {
                    "Backup geprüft: ${v.widgetCount} Widgets, ${v.scriptCount} Skripte (${MigrationEngine.formatSize(v.sizeBytes)})"
                } else {
                    v.error
                }
            }
        }
    }

    val localApkPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val name = queryDisplayName(context, uri) ?: "lokale.apk"
                statusMsg = "Prüfe lokale APK $name..."
                val res = MigrationEngine.copyLocalApkToCache(context, uri, name)
                if (res.isSuccess) {
                    val file = res.getOrThrow()
                    val rep = MigrationEngine.inspectApkCompatibility(context, file)
                    compatReport = rep
                    statusMsg = rep.summary
                } else {
                    statusMsg = "Fehler: ${res.exceptionOrNull()?.message}"
                }
            }
        }
    }

    fun copyText(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        statusMsg = "$label in die Zwischenablage kopiert"
    }

    fun launchPackage(pkg: String) {
        val i = context.packageManager.getLaunchIntentForPackage(pkg)
        if (i != null) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
        } else {
            statusMsg = "App $pkg ist nicht installiert"
        }
    }

    fun uninstallPackage(pkg: String) {
        try {
            val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            statusMsg = "Deinstallation konnte nicht gestartet werden: ${e.message}"
        }
    }

    fun launchApkInstaller(file: File) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            statusMsg = "Bitte einmal 'Aus dieser Quelle zulassen' aktivieren und erneut tippen"
            val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(i)
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header & Live Device / Installed Status
        MCard(borderColor = MigratorColors.Accent) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Omalauncher Migrator v$appVer", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = MigratorColors.Foreground)
                    Text(MigrationEngine.deviceSummary(), fontSize = 11.sp, color = MigratorColors.Muted)
                }
                MBtn(if (checkingUpdates) "Prüfe..." else "Updates", MigratorColors.Accent, enabled = !checkingUpdates) {
                    refreshPackages()
                    loadReleases(currentRepo())
                    checkAllUpdates()
                    statusMsg = "Suche nach Updates für Migrator & Launcher..."
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (omaInfo.installed) {
                    "dev.omalauncher: v${omaInfo.versionName} (${omaInfo.versionCode}) · Sig ${omaInfo.certSha256Short}"
                } else {
                    "dev.omalauncher: Nicht installiert"
                },
                fontSize = 12.sp,
                color = if (omaInfo.installed) MigratorColors.Yellow else MigratorColors.Muted
            )
            Text(
                text = if (plInfo.installed) {
                    "de.projektlink.omalauncher: v${plInfo.versionName} (${plInfo.versionCode}) · Sig ${plInfo.certSha256Short}"
                } else {
                    "de.projektlink.omalauncher: Nicht installiert"
                },
                fontSize = 12.sp,
                color = if (plInfo.installed) MigratorColors.Green else MigratorColors.Muted
            )
            Spacer(Modifier.height(6.dp))
            Text(text = statusMsg, fontSize = 12.sp, color = MigratorColors.Accent)
        }

        // Update-Center (Self-Update, GitHub Launcher-Updates & Lokale APK)
        val su = selfUpdate
        val omaUpdateAvail = omaInfo.installed && omaLatest != null && MigrationEngine.compareVersions(omaLatest!!.tag, omaInfo.versionName) > 0
        val plUpdateAvail = plInfo.installed && plLatest != null && MigrationEngine.compareVersions(plLatest!!.tag, plInfo.versionName) > 0
        MCard(borderColor = if (su != null || omaUpdateAvail || plUpdateAvail) MigratorColors.Green else MigratorColors.Border) {
            Text(
                text = if (su != null || omaUpdateAvail || plUpdateAvail) "UPDATE-CENTER · UPDATES VERFÜGBAR" else "UPDATE-CENTER (GITHUB & LOKALE APK)",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = if (su != null || omaUpdateAvail || plUpdateAvail) MigratorColors.Green else MigratorColors.Accent
            )
            Spacer(Modifier.height(6.dp))
            if (su != null) {
                Text("Migrator Update: v$appVer → ${su.tag}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MigratorColors.Foreground)
                Spacer(Modifier.height(4.dp))
                MBtn(
                    text = if (downloading) "Lade Update (${(downloadProgress * 100).toInt()}%)..." else "Migrator auf ${su.tag} aktualisieren",
                    color = MigratorColors.Green,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !downloading
                ) {
                    scope.launch {
                        downloading = true
                        downloadProgress = 0f
                        statusMsg = "Lade Migrator ${su.tag} herunter..."
                        val dl = MigrationEngine.downloadApk(context, su) { p -> downloadProgress = p }
                        downloading = false
                        if (dl.isSuccess) {
                            statusMsg = "Migrator Update bereit — starte Installer..."
                            launchApkInstaller(dl.getOrThrow())
                        } else {
                            statusMsg = "Update-Fehler: ${dl.exceptionOrNull()?.message}"
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            if (omaUpdateAvail && omaLatest != null) {
                val target = omaLatest!!
                Text("Omalauncher: v${omaInfo.versionName} → ${target.tag}", fontSize = 13.sp, color = MigratorColors.Foreground)
                Spacer(Modifier.height(4.dp))
                MBtn(
                    text = if (downloading) "Lade..." else "Omalauncher auf ${target.tag} updaten",
                    color = MigratorColors.Accent,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !downloading
                ) {
                    scope.launch {
                        downloading = true
                        downloadProgress = 0f
                        statusMsg = "Lade Omalauncher ${target.tag}..."
                        val dl = MigrationEngine.downloadApk(context, target) { p -> downloadProgress = p }
                        downloading = false
                        if (dl.isSuccess) {
                            val f = dl.getOrThrow()
                            val check = MigrationEngine.inspectApkCompatibility(context, f)
                            compatReport = check
                            statusMsg = check.summary
                            if (check.valid && check.sdkCompatible && !check.signatureMismatch && !check.isDowngrade) {
                                launchApkInstaller(f)
                            }
                        } else {
                            statusMsg = "Download-Fehler: ${dl.exceptionOrNull()?.message}"
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            if (plUpdateAvail && plLatest != null) {
                val target = plLatest!!
                Text("Projekt Link: v${plInfo.versionName} → ${target.tag}", fontSize = 13.sp, color = MigratorColors.Foreground)
                Spacer(Modifier.height(4.dp))
                MBtn(
                    text = if (downloading) "Lade..." else "Projekt Link auf ${target.tag} updaten",
                    color = MigratorColors.Accent,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !downloading
                ) {
                    scope.launch {
                        downloading = true
                        downloadProgress = 0f
                        statusMsg = "Lade Projekt Link ${target.tag}..."
                        val dl = MigrationEngine.downloadApk(context, target) { p -> downloadProgress = p }
                        downloading = false
                        if (dl.isSuccess) {
                            val f = dl.getOrThrow()
                            val check = MigrationEngine.inspectApkCompatibility(context, f)
                            compatReport = check
                            statusMsg = check.summary
                            if (check.valid && check.sdkCompatible && !check.signatureMismatch && !check.isDowngrade) {
                                launchApkInstaller(f)
                            }
                        } else {
                            statusMsg = "Download-Fehler: ${dl.exceptionOrNull()?.message}"
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            if (su == null && !omaUpdateAvail && !plUpdateAvail) {
                Text(
                    text = "Alle geprüften GitHub-Apps sind aktuell — oder wähle eine lokale .apk Datei für direktes Update / Prüfung.",
                    fontSize = 12.sp,
                    color = MigratorColors.Muted
                )
                Spacer(Modifier.height(6.dp))
            }
            MBtn(
                text = "Lokale .apk Datei prüfen & updaten",
                color = MigratorColors.Yellow,
                modifier = Modifier.fillMaxWidth()
            ) {
                localApkPicker.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
            }
        }

        // Quelle & Alle Versionen waehlen
        MCard {
            Text("QUELLE & VERSION WÄHLEN (ALLE VERSIONEN)", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MigratorColors.Accent)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                MBtn(
                    text = if (targetMode == "official") "● Omalauncher" else "Omalauncher",
                    color = if (targetMode == "official") MigratorColors.Green else MigratorColors.Muted,
                    modifier = Modifier.weight(1f)
                ) { targetMode = "official" }
                MBtn(
                    text = if (targetMode == "projektlink") "● Projekt Link" else "Projekt Link",
                    color = if (targetMode == "projektlink") MigratorColors.Green else MigratorColors.Muted,
                    modifier = Modifier.weight(1f)
                ) { targetMode = "projektlink" }
            }
            Spacer(Modifier.height(5.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                MBtn(
                    text = if (targetMode == "extended") "● Extended Poco" else "Extended Poco",
                    color = if (targetMode == "extended") MigratorColors.Green else MigratorColors.Muted,
                    modifier = Modifier.weight(1f)
                ) { targetMode = "extended" }
                MBtn(
                    text = if (targetMode == "custom") "● Eigenes Repo/APK" else "Eigenes Repo/APK",
                    color = if (targetMode == "custom") MigratorColors.Yellow else MigratorColors.Muted,
                    modifier = Modifier.weight(1f)
                ) { targetMode = "custom" }
            }

            if (targetMode == "custom") {
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = customRepo,
                        onValueChange = { customRepo = it },
                        label = { Text("GitHub owner/repo", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    MBtn("Laden", MigratorColors.Accent) { loadReleases(customRepo) }
                }
                Spacer(Modifier.height(6.dp))
                MBtn("Oder lokale .apk Datei vom Handy prüfen & installieren", MigratorColors.Yellow, Modifier.fillMaxWidth()) {
                    localApkPicker.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
                }
            }

            Spacer(Modifier.height(8.dp))
            if (loadingReleases) {
                Text("Lade alle Releases von ${currentRepo()}...", fontSize = 12.sp, color = MigratorColors.Muted)
            } else if (releaseErr.isNotBlank()) {
                Text(releaseErr, fontSize = 12.sp, color = MigratorColors.Red)
            } else if (releases.isNotEmpty()) {
                val filtered = remember(releases, releaseFilter) {
                    val q = releaseFilter.trim().lowercase()
                    if (q.isBlank()) releases
                    else releases.filter {
                        it.tag.lowercase().contains(q) ||
                            it.title.lowercase().contains(q) ||
                            it.apkName.lowercase().contains(q) ||
                            it.publishedAt.contains(q)
                    }
                }
                val visible = if (showAllReleases || releaseFilter.isNotBlank()) filtered else filtered.take(6)

                OutlinedTextField(
                    value = releaseFilter,
                    onValueChange = { releaseFilter = it },
                    label = { Text("Version filtern (z. B. 1.22, 2.2, 0.9)...", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Text("Verfügbare Versionen (${filtered.size} von ${releases.size}) — tippen zum Auswählen:", fontSize = 11.sp, color = MigratorColors.Muted)
                Spacer(Modifier.height(4.dp))
                visible.forEach { rel ->
                    val isSel = selectedRelease == rel
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSel) MigratorColors.Green.copy(alpha = 0.14f) else MigratorColors.Background,
                        border = BorderStroke(1.dp, if (isSel) MigratorColors.Green else MigratorColors.Border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clickable {
                                selectedRelease = rel
                                compatReport = null
                            }
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "${if (isSel) "● " else "○ "}${rel.tag} · ${rel.apkName}",
                                    fontSize = 12.sp,
                                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isSel) MigratorColors.Green else MigratorColors.Foreground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${rel.publishedAt} · ${MigrationEngine.formatSize(rel.apkSizeBytes)}",
                                    fontSize = 11.sp,
                                    color = MigratorColors.Muted
                                )
                            }
                        }
                    }
                }
                if (filtered.size > 6 && releaseFilter.isBlank()) {
                    Spacer(Modifier.height(6.dp))
                    MBtn(
                        text = if (showAllReleases) "Weniger anzeigen ▲" else "Alle ${filtered.size} Versionen anzeigen (inkl. ältere) ▼",
                        color = MigratorColors.Accent,
                        modifier = Modifier.fillMaxWidth()
                    ) { showAllReleases = !showAllReleases }
                }
            }
        }

        // Schritt 1: Export aus beliebiger installierter Version
        MCard {
            Text("SCHRITT 1: DATEN AUS ALTER VERSION EXPORTIEREN", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MigratorColors.Yellow)
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Führe im Terminal deiner bisherigen Omalauncher-Version (Play Store 1.22, FOSS, Extended oder Projekt Link) den Export-Befehl aus.",
                fontSize = 12.sp,
                color = MigratorColors.Foreground
            )
            Spacer(Modifier.height(8.dp))
            CodeBox(MigrationEngine.CMD_EXPORT_WEB)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MBtn("Export kopieren", MigratorColors.Yellow, Modifier.weight(1f)) {
                    copyText("Export-Befehl", MigrationEngine.CMD_EXPORT_WEB)
                }
                MBtn("Offline-Skripte laden", MigratorColors.Accent, Modifier.weight(1f)) {
                    scope.launch {
                        statusMsg = "Speichere Export- & Restore-Skripte nach Downloads..."
                        val res = MigrationEngine.saveHelperScriptsToDownloads(context)
                        statusMsg = res.getOrElse { "Fehler: ${it.message}" }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MBtn("Omalauncher öffnen", MigratorColors.Muted, Modifier.weight(1f), enabled = omaInfo.installed) {
                    launchPackage(MigrationEngine.PKG_OMALAUNCHER)
                }
                MBtn("Projekt Link öffnen", MigratorColors.Muted, Modifier.weight(1f), enabled = plInfo.installed) {
                    launchPackage(MigrationEngine.PKG_PROJEKT_LINK)
                }
            }
        }

        // Schritt 2: Backup pruefen
        val bk = verifiedBackup
        MCard(borderColor = if (bk?.ok == true) MigratorColors.Green else MigratorColors.Border) {
            Text("SCHRITT 2: BACKUP-ARCHIV PRÜFEN", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (bk?.ok == true) MigratorColors.Green else MigratorColors.Accent)
            Spacer(Modifier.height(6.dp))
            if (bk == null) {
                Text(
                    text = "Wähle Downloads/omalauncher-migration/omalauncher-migration-latest.tar.gz, um dein Backup vor dem Versionswechsel zu prüfen.",
                    fontSize = 12.sp,
                    color = MigratorColors.Muted
                )
            } else if (bk.ok) {
                Text("✓ Backup geprüft (${bk.fileName})", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MigratorColors.Green)
                Text(
                    text = "Widgets: ${bk.widgetCount} · Skripte: ${bk.scriptCount} · Größe: ${MigrationEngine.formatSize(bk.sizeBytes)}",
                    fontSize = 12.sp,
                    color = MigratorColors.Foreground
                )
            } else {
                Text("✕ ${bk.error}", fontSize = 12.sp, color = MigratorColors.Red)
            }
            Spacer(Modifier.height(8.dp))
            MBtn("Backup prüfen (Lokal oder Google Drive wählen)", MigratorColors.Accent, Modifier.fillMaxWidth()) {
                backupPicker.launch(arrayOf("*/*"))
            }
            if (bk?.ok == true && verifiedBackupUri != null) {
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MBtn("Auf Google Drive sichern", MigratorColors.Green, Modifier.weight(1f)) {
                        try {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "application/gzip"
                                putExtra(Intent.EXTRA_STREAM, verifiedBackupUri)
                                putExtra(Intent.EXTRA_SUBJECT, bk.fileName)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(share, "Backup auf Google Drive sichern"))
                        } catch (e: Exception) {
                            statusMsg = "Teilen fehlgeschlagen: ${e.message}"
                        }
                    }
                    MBtn("Für Restore lokal kopieren", MigratorColors.Yellow, Modifier.weight(1f)) {
                        val u = verifiedBackupUri ?: return@MBtn
                        scope.launch {
                            statusMsg = "Kopiere Backup nach Downloads/omalauncher-migration/..."
                            val res = MigrationEngine.copyBackupToLocalDownloads(context, u)
                            statusMsg = res.getOrElse { "Kopierfehler: ${it.message}" }
                        }
                    }
                }
            }
        }

        // Schritt 3: Herunterladen, Kompatibilitaet & Signatur pruefen, ggf. Konflikt entfernen & installieren
        val rep = compatReport
        MCard(
            borderColor = when {
                rep == null -> MigratorColors.Border
                !rep.valid || !rep.sdkCompatible -> MigratorColors.Red
                rep.signatureMismatch || rep.isDowngrade -> MigratorColors.Yellow
                else -> MigratorColors.Green
            }
        ) {
            Text("SCHRITT 3: APK LADEN, PRÜFEN & INSTALLIEREN", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MigratorColors.Green)
            Spacer(Modifier.height(6.dp))
            if (downloading) {
                LinearProgressIndicator(
                    progress = { downloadProgress },
                    modifier = Modifier.fillMaxWidth().height(8.dp),
                    color = MigratorColors.Green,
                    trackColor = MigratorColors.CardSoft
                )
                Spacer(Modifier.height(6.dp))
            }
            selectedRelease?.let { rel ->
                MBtn(
                    text = if (downloading) "Lade ${rel.tag} (${(downloadProgress * 100).toInt()}%)..." else "Herunterladen & Prüfen: ${rel.tag} (${rel.apkName})",
                    color = MigratorColors.Accent,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !downloading
                ) {
                    scope.launch {
                        downloading = true
                        downloadProgress = 0f
                        statusMsg = "Lade ${rel.apkName} (${rel.tag}) herunter..."
                        val dl = MigrationEngine.downloadApk(context, rel) { p -> downloadProgress = p }
                        downloading = false
                        if (dl.isSuccess) {
                            val file = dl.getOrThrow()
                            val check = MigrationEngine.inspectApkCompatibility(context, file)
                            compatReport = check
                            statusMsg = check.summary
                            if (check.valid && check.sdkCompatible && !check.signatureMismatch && !check.isDowngrade) {
                                launchApkInstaller(file)
                            }
                        } else {
                            statusMsg = "Download-Fehler: ${dl.exceptionOrNull()?.message}"
                        }
                    }
                }
            }

            if (rep != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = rep.summary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = when {
                        !rep.valid || !rep.sdkCompatible -> MigratorColors.Red
                        rep.signatureMismatch || rep.isDowngrade -> MigratorColors.Yellow
                        else -> MigratorColors.Green
                    }
                )
                if (rep.valid) {
                    Text(
                        text = "Paket: ${rep.packageId} · v${rep.versionName} (${rep.versionCode}) · minSdk ${rep.minSdk} · Sig ${rep.certSha256Short}",
                        fontSize = 11.sp,
                        color = MigratorColors.Muted
                    )
                }
                Spacer(Modifier.height(6.dp))
                if (rep.valid && (rep.signatureMismatch || rep.isDowngrade) && rep.installedConflict != null) {
                    MBtn(
                        text = "Konflikt-App (${rep.packageId}) zuerst deinstallieren",
                        color = MigratorColors.Red,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        uninstallPackage(rep.packageId)
                    }
                    Spacer(Modifier.height(6.dp))
                }
                if (rep.valid && rep.sdkCompatible) {
                    MBtn(
                        text = "APK jetzt installieren (${rep.file.name})",
                        color = MigratorColors.Green,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        refreshPackages()
                        launchApkInstaller(rep.file)
                    }
                }
            }
        }

        // Schritt 4: Wiederherstellen
        MCard {
            Text("SCHRITT 4: DATEN IN NEUER VERSION WIEDERHERSTELLEN", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MigratorColors.Accent)
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Öffne nach der Installation das Terminal im neuen Launcher und führe den Restore-Befehl aus — funktioniert für jede Zielversion.",
                fontSize = 12.sp,
                color = MigratorColors.Foreground
            )
            Spacer(Modifier.height(8.dp))
            CodeBox(MigrationEngine.CMD_RESTORE_WEB)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MBtn("Restore kopieren", MigratorColors.Green, Modifier.weight(1f)) {
                    copyText("Restore-Befehl", MigrationEngine.CMD_RESTORE_WEB)
                }
                MBtn("Ziel-App öffnen", MigratorColors.Accent, Modifier.weight(1f)) {
                    val pkg = rep?.packageId?.ifBlank { null }
                        ?: if (targetMode == "projektlink") MigrationEngine.PKG_PROJEKT_LINK else MigrationEngine.PKG_OMALAUNCHER
                    launchPackage(pkg)
                }
            }
        }

        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun MCard(
    borderColor: Color = MigratorColors.Border,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MigratorColors.Card,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), content = content)
    }
}

@Composable
private fun MBtn(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = color.copy(alpha = 0.20f),
            contentColor = color,
            disabledContainerColor = MigratorColors.CardSoft,
            disabledContentColor = MigratorColors.Muted
        ),
        border = BorderStroke(1.dp, color.copy(alpha = if (enabled) 0.55f else 0.20f))
    ) {
        Text(text = text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CodeBox(text: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = MigratorColors.Background,
        border = BorderStroke(1.dp, MigratorColors.Border)
    ) {
        Text(
            text = text,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = MigratorColors.Foreground,
            modifier = Modifier.padding(10.dp)
        )
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? {
    return context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
    }
}
