# Sovereign Power-Menu Zygisk module — native build (real hook).
#
# Driven by build.gradle.kts via externalNativeBuild. LSPlant + ShadowHook come
# from prefab (find_package below, provided by AGP). xDL is vendored in jni/xdl.
# For a standalone/manual compile that mirrors CI, see build.sh.

cmake_minimum_required(VERSION 3.22)
project(sovereign_powermenu CXX C)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Prebuilt hook libs (prefab). AGP points find_package at the extracted AARs.
find_package(lsplant REQUIRED CONFIG)
find_package(shadowhook REQUIRED CONFIG)

file(GLOB XDL_SOURCES jni/xdl/*.c)

add_library(zygisk_powermenu SHARED
    jni/zygisk_module.cpp
    ${XDL_SOURCES}
)

target_include_directories(zygisk_powermenu PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/jni          # zygisk.hpp, "xdl/xdl.h"
    ${CMAKE_CURRENT_SOURCE_DIR}/jni/xdl
)

target_link_libraries(zygisk_powermenu
    lsplant::lsplant
    shadowhook::shadowhook
    log
    android
)

# Self-contained: static libc++ so the module needs no libc++_shared.so in the
# target process. (ANDROID_STL=c++_static is also set in build.gradle.kts.)
target_link_options(zygisk_powermenu PRIVATE -static-libstdc++ -Wl,--strip-all)
