# Sovereign Power-Menu Zygisk module — native build (real hook).
#
# Driven by build.gradle.kts via externalNativeBuild. LSPlant + ShadowHook come
# from prefab (find_package below, provided by AGP). xDL is vendored in jni/xdl.
# For a standalone/manual compile that mirrors CI, see build.sh.

cmake_minimum_required(VERSION 3.22)
project(sovereign_powermenu CXX C)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Prebuilt hook libs (prefab). We use them ONLY for headers: the module .so
# must NOT carry a DT_NEEDED on liblsplant/libshadowhook, because Zygisk loads
# one module .so from memory (no $ORIGIN) and those siblings would never
# resolve in the target process. Instead the module dlopen()s them from its own
# install dir at runtime (see loadHookLibs() in jni/zygisk_module.cpp). So we
# pull include dirs from the imported targets but do NOT link them.
find_package(lsplant REQUIRED CONFIG)
find_package(shadowhook REQUIRED CONFIG)

file(GLOB XDL_SOURCES jni/xdl/*.c)   # C sources — CMake compiles these as C

add_library(zygisk_powermenu SHARED
    jni/zygisk_module.cpp
    ${XDL_SOURCES}
)

target_include_directories(zygisk_powermenu PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/jni          # zygisk.hpp, "xdl/xdl.h"
    ${CMAKE_CURRENT_SOURCE_DIR}/jni/xdl
    $<TARGET_PROPERTY:lsplant::lsplant,INTERFACE_INCLUDE_DIRECTORIES>
    $<TARGET_PROPERTY:shadowhook::shadowhook,INTERFACE_INCLUDE_DIRECTORIES>
)

# Link ONLY system libs (dl for the runtime dlopen/dlsym of the hook libs).
target_link_libraries(zygisk_powermenu
    log
    android
    dl
)

# Self-contained: static libc++ so the module needs no libc++_shared.so in the
# target process. (ANDROID_STL=c++_static is also set in build.gradle.kts.)
# NOTE: the prebuilt liblsplant.so + libshadowhook.so must still be shipped in
# the flashable module under lib/<abi>/ for the runtime dlopen — build.sh stages
# them; the Gradle path must copy them from prefab into the module package too.
target_link_options(zygisk_powermenu PRIVATE -static-libstdc++ -Wl,--strip-all)
