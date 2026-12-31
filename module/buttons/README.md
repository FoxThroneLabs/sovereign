# Buttons

The listener behind Sovereign's Button Remapper: a small root program (`app_process`)
that notices long and double presses of the volume buttons and does another job.

- It reads the kernel's key events without taking them from Android, so the buttons work
  as always whatever happens to it.
- Android's own volume-key long-press listener keeps the volume still during a long press.
- Settings: `/data/adb/sovereign/buttons/keys.conf`, written by the app (`Buttons.kt`),
  which also starts it after every boot.

`build.sh` compiles it into `app/src/main/assets/buttons/buttons.dex`.
