#!/system/bin/sh
# Runs early in the start that removes the module, before settings can be read: leaves
# restore.sh behind to run once the phone is up, after which it deletes itself.
S=/data/adb/service.d/sovereign_look_restore.sh
mkdir -p /data/adb/service.d
{
    echo '#!/system/bin/sh'
    echo 'while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 2; done; sleep 5'
    echo 'for k in sovereign_look sovereign_look_without sovereign_look_play; do settings delete global $k; done'
    grep -v '^#!' "${0%/*}/restore.sh"
    echo 'rm -f "$0"'
} > "$S"
chmod 755 "$S"
