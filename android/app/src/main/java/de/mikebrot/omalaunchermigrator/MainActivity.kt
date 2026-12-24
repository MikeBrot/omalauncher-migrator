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

    var targetMode by remember { mutableStateOf("official") } // "official" or "projektlink"
    var omaInfo by remember { mutableStateOf(MigrationEngine.inspectPackage(context, MigrationEngine.PKG_OMALAUNCHER)) }
    var plInfo by remember { mutableStateOf(MigrationEngine.inspectPackage(context, MigrationEngine.PKG_PROJEKT_LINK)) }

    var releaseInfo by remember { mutableStateOf<ReleaseAssetInfo?>(null) }
    var releaseErr by remember { mutableStateOf("") }
    var loadingRelease by remember { mutableStateOf(false) }

    var verifiedBackup by remember { mutableStateOf<VerifiedBackup?>(null) }
    var downloading by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var statusMsg by remember { mutableStateOf("Bereit für die Migration von Play Store auf GitHub Open-Source") }

    fun refreshPackages() {
        omaInfo = MigrationEngine.inspectPackage(context, MigrationEngine.PKG_OMALAUNCHER)
        plInfo = MigrationEngine.inspectPackage(context, MigrationEngine.PKG_PROJEKT_LINK)
    }

    fun loadTargetRelease(mode: String) {
        val repo = if (mode == "official") MigrationEngine.REPO_OFFICIAL else MigrationEngine.REPO_PROJEKT_LINK
        scope.launch {
            loadingRelease = true
            releaseErr = ""
            val res = MigrationEngine.fetchLatestRelease(repo)
            if (res.isSuccess) {
                releaseInfo = res.getOrNull()
            } else {
                releaseInfo = null
                releaseErr = res.exceptionOrNull()?.message ?: "Release konnte nicht geladen werden"
            }
            loadingRelease = false
        }
    }

    LaunchedEffect(targetMode) {
        refreshPackages()
        loadTargetRelease(targetMode)
    }

    val backupPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val name = queryDisplayName(context, uri) ?: "backup.tar.gz"
                statusMsg = "Prüfe $name..."
                val v = MigrationEngine.verifyBackupArchive(context, uri, name)
                verifiedBackup = v
                statusMsg = if (v.ok) {
                    "Backup geprüft: ${v.widgetCount} Widgets, ${v.scriptCount} Skripte (${MigrationEngine.formatSize(v.sizeBytes)})"
                } else {
                    v.error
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

    fun uninstallOmalauncher() {
        try {
            val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:${MigrationEngine.PKG_OMALAUNCHER}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            statusMsg = "Deinstallation konnte nicht gestartet werden: ${e.message}"
        }
    }

    fun installDownloadedApk(file: File) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            statusMsg = "Bitte einmal 'Aus dieser Quelle zulassen' aktivieren und danach erneut tippen"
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
        // Header & Live Installed Status
        MCard(borderColor = MigratorColors.Accent) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Omalauncher Migrator", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MigratorColors.Foreground)
                MBtn("Neu prüfen", MigratorColors.Accent) {
                    refreshPackages()
                    loadTargetRelease(targetMode)
                    statusMsg = "Status aktualisiert"
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (omaInfo.installed) {
                    "dev.omalauncher: v${omaInfo.versionName} (Signatur ${omaInfo.certSha256Short})"
                } else {
                    "dev.omalauncher: Nicht installiert"
                },
                fontSize = 12.sp,
                color = if (omaInfo.installed) MigratorColors.Yellow else MigratorColors.Muted
            )
            Text(
                text = if (plInfo.installed) {
                    "de.projektlink.omalauncher: v${plInfo.versionName}"
                } else {
                    "de.projektlink.omalauncher: Nicht installiert"
                },
                fontSize = 12.sp,
                color = if (plInfo.installed) MigratorColors.Green else MigratorColors.Muted
            )
            Spacer(Modifier.height(6.dp))
            Text(text = statusMsg, fontSize = 12.sp, color = MigratorColors.Accent)
        }

        // Ziel-Auswahl
        MCard {
            Text("ZIEL-VERSION WÄHLEN", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MigratorColors.Accent)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MBtn(
                    text = if (targetMode == "official") "● Omalauncher FOSS" else "Omalauncher FOSS",
                    color = if (targetMode == "official") MigratorColors.Green else MigratorColors.Muted,
                    modifier = Modifier.weight(1f)
                ) { targetMode = "official" }
                MBtn(
                    text = if (targetMode == "projektlink") "● Projekt Link" else "Projekt Link",
                    color = if (targetMode == "projektlink") MigratorColors.Green else MigratorColors.Muted,
                    modifier = Modifier.weight(1f)
                ) { targetMode = "projektlink" }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (targetMode == "official") {
                    "Ziel: Offizielles GitHub-Release (SimonSchubert/omalauncher, gleiche Paket-ID dev.omalauncher — Play-Store-Version muss in Schritt 2 vorher entfernt werden)."
                } else {
                    "Ziel: Projekt Link Launcher (MikeBrot/projekt-link, eigene Paket-ID — läuft direkt parallel neben der Play-Store-Version ohne Deinstallation)."
                },
                fontSize = 12.sp,
                color = MigratorColors.Muted
            )
        }

        // Schritt 1: Export aus Play Store Version
        MCard {
            Text("SCHRITT 1: DATEN AUS PLAY STORE EXPORTIEREN", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MigratorColors.Yellow)
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Starte im Terminal deiner Play-Store-Version den Export-Befehl. Er sichert Widgets, Assets, layout.toml, style.toml, Notizen und Hilfsskripte nach Downloads/omalauncher-migration/.",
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
            MBtn("Alten Omalauncher öffnen", MigratorColors.Muted, Modifier.fillMaxWidth(), enabled = omaInfo.installed) {
                launchPackage(MigrationEngine.PKG_OMALAUNCHER)
            }
        }

        // Schritt 2: Backup pruefen & optional Play Store entfernen
        val bk = verifiedBackup
        MCard(borderColor = if (bk?.ok == true) MigratorColors.Green else MigratorColors.Border) {
            Text("SCHRITT 2: BACKUP PRÜFEN & ALTE APP ENTFERNEN", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (bk?.ok == true) MigratorColors.Green else MigratorColors.Accent)
            Spacer(Modifier.height(6.dp))
            if (bk == null) {
                Text(
                    text = "Wähle das erzeugte Archiv (Downloads/omalauncher-migration/omalauncher-migration-latest.tar.gz), um es vor der Deinstallation zu prüfen.",
                    fontSize = 12.sp,
                    color = MigratorColors.Muted
                )
            } else if (bk.ok) {
                Text("✓ Backup geprüft & vollständig (${bk.fileName})", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MigratorColors.Green)
                Text(
                    text = "Widgets: ${bk.widgetCount} · Skripte: ${bk.scriptCount} · Größe: ${MigrationEngine.formatSize(bk.sizeBytes)}",
                    fontSize = 12.sp,
                    color = MigratorColors.Foreground
                )
                Text(
                    text = "Layout: ${if (bk.hasLayout) "Ja" else "Nein"} · Style: ${if (bk.hasStyle) "Ja" else "Nein"} · Assets: ${if (bk.hasAssets) "Ja" else "Nein"}",
                    fontSize = 12.sp,
                    color = MigratorColors.Muted
                )
            } else {
                Text("✕ ${bk.error}", fontSize = 12.sp, color = MigratorColors.Red)
            }
            Spacer(Modifier.height(8.dp))
            MBtn("Migrations-Archiv prüfen (.tar.gz wählen)", MigratorColors.Accent, Modifier.fillMaxWidth()) {
                backupPicker.launch(arrayOf("*/*"))
            }
            if (targetMode == "official" && omaInfo.installed) {
                Spacer(Modifier.height(6.dp))
                MBtn(
                    text = if (bk?.ok == true) "Play Store Version (v${omaInfo.versionName}) deinstallieren" else "Erst Backup prüfen, dann deinstallieren",
                    color = if (bk?.ok == true) MigratorColors.Red else MigratorColors.Muted,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = bk?.ok == true
                ) {
                    uninstallOmalauncher()
                }
            }
        }

        // Schritt 3: GitHub Open-Source Release laden & installieren
        MCard {
            Text("SCHRITT 3: GITHUB OPEN-SOURCE APK INSTALLIEREN", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MigratorColors.Green)
            Spacer(Modifier.height(6.dp))
            val rel = releaseInfo
            if (loadingRelease) {
                Text("Lade neuestes GitHub Release...", fontSize = 12.sp, color = MigratorColors.Muted)
            } else if (rel != null) {
                Text("${rel.title} (${rel.tag})", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MigratorColors.Foreground)
                Text("${rel.apkName} · ${MigrationEngine.formatSize(rel.apkSizeBytes)}", fontSize = 12.sp, color = MigratorColors.Muted)
            } else {
                Text(releaseErr.ifBlank { "Kein Release geladen" }, fontSize = 12.sp, color = MigratorColors.Red)
            }
            if (downloading) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { downloadProgress },
                    modifier = Modifier.fillMaxWidth().height(8.dp),
                    color = MigratorColors.Green,
                    trackColor = MigratorColors.CardSoft
                )
            }
            Spacer(Modifier.height(8.dp))
            MBtn(
                text = if (downloading) "Lade herunter (${(downloadProgress * 100).toInt()}%)..." else "GitHub APK laden & installieren",
                color = MigratorColors.Green,
                modifier = Modifier.fillMaxWidth(),
                enabled = rel != null && !downloading
            ) {
                val r = rel ?: return@MBtn
                scope.launch {
                    downloading = true
                    downloadProgress = 0f
                    statusMsg = "Lade ${r.apkName} herunter..."
                    val res = MigrationEngine.downloadApk(context, r) { p -> downloadProgress = p }
                    downloading = false
                    if (res.isSuccess) {
                        statusMsg = "Download fertig — starte Android-Installer..."
                        installDownloadedApk(res.getOrThrow())
                    } else {
                        statusMsg = "Download-Fehler: ${res.exceptionOrNull()?.message}"
                    }
                }
            }
        }

        // Schritt 4: Wiederherstellen in der neuen App
        MCard {
            Text("SCHRITT 4: DATEN IN NEUER VERSION IMPORTIEREN", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MigratorColors.Accent)
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Öffne nach der Installation das Terminal im neuen Launcher und führe den Restore-Befehl aus — alle Widgets, Layout, Style und Hilfsskripte sind sofort zurück.",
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
                MBtn("Neuen Launcher öffnen", MigratorColors.Accent, Modifier.weight(1f)) {
                    val pkg = if (targetMode == "official") MigrationEngine.PKG_OMALAUNCHER else MigrationEngine.PKG_PROJEKT_LINK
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
