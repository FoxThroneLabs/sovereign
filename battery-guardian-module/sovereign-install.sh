#!/system/bin/sh
# Installs a Sovereign module the Sovereign way:
# extract straight into /data/adb/modules (no Magisk UI flashing needed).
# Run as root:  su -c sh sovereign-install.sh <module.zip>
ZIP="$1"
ID=$(unzip -p "$ZIP" module.prop | grep '^id=' | cut -d= -f2 | tr -d '\r')
if [ -z "$ID" ]; then echo "Bad module zip (no id in module.prop)"; exit 1; fi
DEST=/data/adb/modules/$ID
mkdir -p "$DEST"
unzip -o "$ZIP" -d "$DEST" >/dev/null
rm -f "$DEST/sovereign-install.sh"
chown -R 0:0 "$DEST"
chmod 755 "$DEST"
for f in "$DEST"/*.sh; do
  [ -f "$f" ] && chmod 755 "$f"
done
chmod 644 "$DEST/module.prop"
echo "Installed $ID -> reboot to activate"
