#!/system/bin/sh
# Sovereign Core — post-fs-data stage.
# This stage BLOCKS boot: keep it fast and failure-proof.
#
# Boot counting and the bootloop rescue live in sovereignd now
# (daemon v0.9.0, rescue.rs): `sovereignd --post-fs-data` counts
# boots, honors volume-down / the skip flag, and disables modules
# after 3 failed boots, before any module runs. This module no
# longer counts anything; it only makes sure its state dir exists.

SOVDIR=/data/adb/sovereign
mkdir -p "$SOVDIR"
