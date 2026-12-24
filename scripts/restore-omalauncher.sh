#!/usr/bin/env bash
# Stellt ein Migrations-Archiv in der neuen GitHub Open-Source Omalauncher / Projekt Link Version wieder her.
set -euo pipefail

OUT_DIR="/sdcard/Download/omalauncher-migration"
GDRIVE_REMOTE="gdrive:Omalauncher Backup/migration"
ARCHIVE="${OUT_DIR}/omalauncher-migration-latest.tar.gz"

if [[ "${1:-}" == "--gdrive" ]]; then
  mkdir -p "$OUT_DIR"
  echo "==> Lade neuestes Migrations-Archiv von Google Drive ($GDRIVE_REMOTE) ..."
  rclone copyto "${GDRIVE_REMOTE}/omalauncher-migration-latest.tar.gz" "$ARCHIVE"
elif [[ -n "${1:-}" ]]; then
  ARCHIVE="$1"
fi

if [ ! -f "$ARCHIVE" ]; then
  echo "FEHLER: Migrations-Archiv nicht gefunden: $ARCHIVE"
  echo "Verfuegbare Dateien in /sdcard/Download/omalauncher-migration:"
  ls -la /sdcard/Download/omalauncher-migration/ 2>/dev/null || true
  exit 1
fi

STAGE="$(mktemp -d /tmp/oma-restore-XXXXXX)"
trap 'rm -rf "$STAGE"' EXIT

echo "==> [1/4] Entpacke $ARCHIVE ..."
tar -xzf "$ARCHIVE" -C "$STAGE"

if [ ! -f "$STAGE/manifest.json" ]; then
  echo "FEHLER: Ungueltiges Archiv (manifest.json fehlt)."
  exit 1
fi

echo "==> Manifest:"
cat "$STAGE/manifest.json"
echo ""

echo "==> [2/4] Stelle Widgets, Assets, Layout & Style wieder her ..."
mkdir -p "$HOME/.config/omalauncher/home" \
         "$HOME/.config/omalauncher/style" \
         "$HOME/.config/omalauncher/widgets"

# Sicherheitskopie bestehender Standard-Konfigurationen
[ -f "$HOME/.config/omalauncher/home/layout.toml" ] && cp -f "$HOME/.config/omalauncher/home/layout.toml" "$HOME/.config/omalauncher/home/layout.toml.pre-migrate.bak"
[ -f "$HOME/.config/omalauncher/style/style.toml" ] && cp -f "$HOME/.config/omalauncher/style/style.toml" "$HOME/.config/omalauncher/style/style.toml.pre-migrate.bak"

[ -f "$STAGE/config/home/layout.toml" ] && cp -f "$STAGE/config/home/layout.toml" "$HOME/.config/omalauncher/home/layout.toml"
[ -f "$STAGE/config/style/style.toml" ] && cp -f "$STAGE/config/style/style.toml" "$HOME/.config/omalauncher/style/style.toml"
[ -f "$STAGE/config/agent" ] && cp -f "$STAGE/config/agent" "$HOME/.config/omalauncher/agent"

RESTORED_W=0
for f in "$STAGE/config/widgets"/*.owl; do
  [ -f "$f" ] || continue
  cp -f "$f" "$HOME/.config/omalauncher/widgets/"
  RESTORED_W=$((RESTORED_W + 1))
done
if [ -d "$STAGE/config/widgets/assets" ]; then
  mkdir -p "$HOME/.config/omalauncher/widgets/assets"
  cp -rf "$STAGE/config/widgets/assets/"* "$HOME/.config/omalauncher/widgets/assets/"
fi
if [ -d "$STAGE/config/widgets/Notebook" ]; then
  mkdir -p "$HOME/.config/omalauncher/widgets/Notebook"
  cp -rf "$STAGE/config/widgets/Notebook/"* "$HOME/.config/omalauncher/widgets/Notebook/"
fi

echo "==> [3/4] Stelle lokale Hilfsskripte (/usr/local/bin) wieder her ..."
mkdir -p /usr/local/bin
RESTORED_S=0
if [ -d "$STAGE/scripts" ]; then
  for f in "$STAGE/scripts"/*; do
    [ -f "$f" ] || continue
    install -m 755 "$f" "/usr/local/bin/$(basename "$f")"
    RESTORED_S=$((RESTORED_S + 1))
  done
fi

if [ -d "$STAGE/ssh" ]; then
  echo "==> [3b] Stelle SSH-Schluessel wieder her ..."
  mkdir -p "$HOME/.ssh"
  chmod 700 "$HOME/.ssh"
  cp -f "$STAGE/ssh/"* "$HOME/.ssh/" 2>/dev/null || true
  chmod 600 "$HOME/.ssh/"* 2>/dev/null || true
fi

echo "==> [4/4] Fertig!"
echo "Wiederhergestellt: $RESTORED_W Widgets, $RESTORED_S Hilfsskripte, layout.toml & style.toml."
echo "Deine Widgets erscheinen innerhalb weniger Sekunden auf dem Homescreen."
