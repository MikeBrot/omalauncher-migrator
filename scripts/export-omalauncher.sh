#!/usr/bin/env bash
# Exportiert alle Omalauncher Daten (Widgets, Assets, Layout, Style, Notebooks, Hilfsskripte)
# aus der laufenden Play Store Version in ein verifizierbares Migrations-Archiv in /sdcard/Download/omalauncher-migration/.
set -euo pipefail

OUT_DIR="/sdcard/Download/omalauncher-migration"
INCLUDE_SSH=0
UPLOAD_GDRIVE=0
GDRIVE_REMOTE="gdrive:Omalauncher Backup/migration"
for arg in "$@"; do
  case "$arg" in
    --include-ssh) INCLUDE_SSH=1 ;;
    --gdrive) UPLOAD_GDRIVE=1 ;;
  esac
done

mkdir -p "$OUT_DIR"
STAMP="$(date '+%Y%m%d-%H%M%S')"
STAGE="$(mktemp -d /tmp/oma-migrate-XXXXXX)"
trap 'rm -rf "$STAGE"' EXIT

mkdir -p "$STAGE/config/home" "$STAGE/config/style" "$STAGE/config/widgets" "$STAGE/scripts"

echo "==> [1/5] Exportiere Layout & Style ..."
[ -f "$HOME/.config/omalauncher/home/layout.toml" ] && cp -f "$HOME/.config/omalauncher/home/layout.toml" "$STAGE/config/home/"
[ -f "$HOME/.config/omalauncher/style/style.toml" ] && cp -f "$HOME/.config/omalauncher/style/style.toml" "$STAGE/config/style/"
[ -f "$HOME/.config/omalauncher/agent" ] && cp -f "$HOME/.config/omalauncher/agent" "$STAGE/config/"

echo "==> [2/5] Exportiere alle .owl Widgets, Assets & Notebooks ..."
WIDGET_COUNT=0
if [ -d "$HOME/.config/omalauncher/widgets" ]; then
  for f in "$HOME/.config/omalauncher/widgets"/*.owl; do
    [ -f "$f" ] || continue
    cp -f "$f" "$STAGE/config/widgets/"
    WIDGET_COUNT=$((WIDGET_COUNT + 1))
  done
  if [ -d "$HOME/.config/omalauncher/widgets/assets" ]; then
    cp -rf "$HOME/.config/omalauncher/widgets/assets" "$STAGE/config/widgets/assets"
  fi
  if [ -d "$HOME/.config/omalauncher/widgets/Notebook" ]; then
    cp -rf "$HOME/.config/omalauncher/widgets/Notebook" "$STAGE/config/widgets/Notebook"
  fi
fi

echo "==> [3/5] Exportiere lokale Hilfsskripte (/usr/local/bin) ..."
SCRIPT_COUNT=0
for f in /usr/local/bin/surface-* /usr/local/bin/agy-*; do
  if [ -f "$f" ] && file "$f" 2>/dev/null | grep -qi text; then
    cp -f "$f" "$STAGE/scripts/$(basename "$f")"
    SCRIPT_COUNT=$((SCRIPT_COUNT + 1))
  fi
done

if [ "$INCLUDE_SSH" -eq 1 ] && [ -d "$HOME/.ssh" ]; then
  echo "==> [3b] Exportiere SSH-Schluessel (--include-ssh aktiv, bleibt nur lokal im Download-Ordner) ..."
  mkdir -p "$STAGE/ssh"
  cp -f "$HOME/.ssh/"* "$STAGE/ssh/" 2>/dev/null || true
fi

echo "==> [4/5] Schreibe manifest.json ..."
OMA_VER="$(omalauncher version 2>/dev/null || echo '{"version":"unknown"}')"
cat > "$STAGE/manifest.json" <<EOF
{
  "format": "omalauncher-migration-v1",
  "createdAt": "$(date -Iseconds)",
  "sourceVersion": $(printf '%s' "$OMA_VER" | tr -d '\r\n'),
  "widgetCount": ${WIDGET_COUNT},
  "scriptCount": ${SCRIPT_COUNT},
  "hasLayout": $([ -f "$STAGE/config/home/layout.toml" ] && echo true || echo false),
  "hasStyle": $([ -f "$STAGE/config/style/style.toml" ] && echo true || echo false),
  "hasAssets": $([ -d "$STAGE/config/widgets/assets" ] && echo true || echo false),
  "hasNotebook": $([ -d "$STAGE/config/widgets/Notebook" ] && echo true || echo false),
  "hasSsh": $([ -d "$STAGE/ssh" ] && echo true || echo false)
}
EOF

ARCHIVE_DATED="${OUT_DIR}/omalauncher-migration-${STAMP}.tar.gz"
ARCHIVE_LATEST="${OUT_DIR}/omalauncher-migration-latest.tar.gz"

echo "==> [5/5] Packe & pruefe Migrations-Archiv ..."
tar -czf "$ARCHIVE_DATED" -C "$STAGE" .
cp -f "$ARCHIVE_DATED" "$ARCHIVE_LATEST"
tar -tzf "$ARCHIVE_LATEST" >/dev/null

SIZE_H="$(ls -lh "$ARCHIVE_LATEST" | awk '{print $5}')"
echo ""
echo "FERTIG! Migrations-Archiv erfolgreich erstellt und geprueft:"
echo "  Datei:   $ARCHIVE_LATEST ($SIZE_H)"
echo "  Widgets: $WIDGET_COUNT | Skripte: $SCRIPT_COUNT"

if [ "$UPLOAD_GDRIVE" -eq 1 ] && command -v rclone >/dev/null 2>&1; then
  echo "==> Lade Backup auf Google Drive hoch ($GDRIVE_REMOTE) ..."
  rclone copy "$ARCHIVE_LATEST" "$GDRIVE_REMOTE/" --progress 2>/dev/null || rclone copy "$ARCHIVE_LATEST" "$GDRIVE_REMOTE/"
  rclone copy "$ARCHIVE_DATED" "$GDRIVE_REMOTE/" 2>/dev/null || true
  echo "OK: Auf Google Drive unter '$GDRIVE_REMOTE' gesichert!"
fi
echo "Wechsle jetzt in die App 'Omalauncher Migrator' fuer Schritt 2."
