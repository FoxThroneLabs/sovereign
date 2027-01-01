#!/system/bin/sh
# Takes the Kitsune colours off when the module itself can't: it was removed or disabled, or
# its crash guard keeps it out. Android keeps colour layers over a restart, so without this
# they would stay for good. Run as root once the phone is up. Does nothing if nothing is left.
T=theme_customization_overlay_packages
before=$(settings get global sovereign_look_before)
case "$before" in
    =*)
        case "$(settings get secure $T)" in
            *'"android.theme.customization.system_palette":"D92338"'*)
                old=$(echo "${before#=}" | sed "s/\"_applied_timestamp\":[0-9]*/\"_applied_timestamp\":$(date +%s)000/")
                settings put secure $T "${old:-{\}}"
                ;;
        esac
        settings delete global sovereign_look_before
        ;;
esac
cmd overlay list | grep -oE 'com\.android\.systemui:Sovereign(Kit|Pill_[A-Za-z0-9_]+)' | while read -r o; do
    cmd overlay disable --user current "$o"
done
