# Sovereign Power-Menu Zygisk module — native build.
#
# Produces zygisk/<abi>.so, loaded by the device's Zygisk into SystemUI.
# Build with the Android NDK (r26+), arm64-v8a (and optionally armeabi-v7a).
#
# Remaining deps to vendor/fetch before this links (see README):
#   - zygisk.hpp          : Magisk's Zygisk API header (header-only)
#   - LSPlant             : ART inline/Java-method hooking (static lib)
#   - ShadowHook or Dobby : inline-hook backend LSPlant needs
#
# Example (standalone, outside the app's Gradle):
#   mkdir build && cd build
#   cmake -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake \
#         -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 ..
#   cmake --build .

cmake_minimum_required(VERSION 3.22)
project(sovereign_powermenu CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(zygisk_powermenu SHARED jni/zygisk_module.cpp)

target_include_directories(zygisk_powermenu PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/jni        # zygisk.hpp goes here
    # ${LSPLANT_INCLUDE_DIR}
)

target_link_libraries(zygisk_powermenu
    log
    # lsplant
    # shadowhook   # or dobby
)

# Strip to keep the .so small for shipping inside the APK.
target_link_options(zygisk_powermenu PRIVATE -Wl,--strip-all)
