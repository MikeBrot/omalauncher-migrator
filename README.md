# Omalauncher Migrator (Play Store → GitHub Open-Source)

Eigenständige Android-App (**Omalauncher Migrator**) und passende Export-/Restore-Skripte, um sicher, nachvollziehbar und **ohne Root oder Signatur-Hacks** von der Google-Play-Store-Version von Omalauncher (z. B. v1.22) auf die offizielle GitHub Open-Source-Version (`SimonSchubert/omalauncher` v2.2+) oder den **Projekt Link Launcher** (`MikeBrot/projekt-link`) zu wechseln.

## Warum ein Migrations-Tool?

Auf Android sind Play-Store-Apps mit dem privaten Schlüssel von Google Play signiert. Deshalb kann eine GitHub Open-Source-APK derselben Paket-ID (`dev.omalauncher`) nicht direkt über die Play-Store-Version installiert werden. Dieses Tool führt sauber durch alle 4 Schritte:

1. **Export:** Sichert alle `.owl` Widgets, Assets, `layout.toml`, `style.toml`, Notebooks und lokalen `/usr/local/bin` Hilfsskripte aus der laufenden Play-Store-Version als geprüftes `.tar.gz`-Archiv in `/sdcard/Download/omalauncher-migration/`.
2. **Prüfen & Deinstallieren:** Die Android-App verifiziert das Backup-Archiv (Manifest, Widget-Anzahl, Größe, Integrität) und öffnet erst danach den regulären Android-Deinstallationsdialog für die Play-Store-Version (nur bei Wechsel auf `dev.omalauncher` nötig).
3. **GitHub-Download & Installation:** Lädt das neueste offizielle Release von `SimonSchubert/omalauncher` oder `MikeBrot/projekt-link` direkt von GitHub Releases herunter und startet den Android-Paketinstaller.
4. **Wiederherstellen:** Stellt mit einem Befehl in der neuen Open-Source-Version alle Widgets, Assets, Layout, Style und Skripte aus dem geprüften Archiv wieder her.

## Download

Die fertig signierte Android-APK **`OmalauncherMigrator-v1.4.0.apk`** liegt direkt unter **[GitHub Releases](https://github.com/MikeBrot/omalauncher-migrator/releases)**. Sie enthält ein dauerhaftes Update-Center für GitHub-Updates (Self-Update für den Migrator + automatische Update-Prüfung für Omalauncher & Projekt Link) sowie direkte 1-Klick-Updates aus beliebigen lokalen `.apk`-Dateien, lädt live alle älteren und zukünftigen Releases (bis zu 100 pro Repository) samt Versions-Filter und prüft vor jeder Installation automatisch Kompatibilität, Signatur und Downgrades.

## Schnellbefehle (Terminal)

**Export (in der alten Play-Store-Version):**
```bash
bash /sdcard/Download/omalauncher-migration/export-omalauncher.sh
```
*(Optional mit `--include-ssh`, um lokale SSH-Schlüssel ebenfalls mit in das lokale Download-Archiv zu packen.)*

**Restore (in der neuen GitHub Open-Source-Version):**
```bash
bash /sdcard/Download/omalauncher-migration/restore-omalauncher.sh
```

## Lizenz

MIT
