#!/bin/bash
# Builds the streaming server of this repository (stream-server/) for Android and puts it in the app.
# usage: build-stream-server.sh arm64-v8a|armeabi-v7a|x86|x86_64 ...
# needs: ANDROID_NDK_HOME, VCPKG_ROOT, cargo with cargo-ndk, cmake, ninja, pkg-config, autoconf, nasm
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
WORK=${NATIVE_WORK_DIR:-$ROOT/build/native}
export VCPKG_DISABLE_METRICS=1
mkdir -p "$WORK/triplets"
for abi in "$@"; do
  case "$abi" in
    arm64-v8a)   target=aarch64-linux-android;   triplet=arm64-android; arch=arm64; host=aarch64-linux-android;;
    armeabi-v7a) target=armv7-linux-androideabi; triplet=arm-android;   arch=arm;   host=armv7a-linux-androideabi;;
    x86)         target=i686-linux-android;      triplet=x86-android;   arch=x86;   host=i686-linux-android;;
    x86_64)      target=x86_64-linux-android;    triplet=x64-android;   arch=x64;   host=x86_64-linux-android;;
    *) echo "unknown ABI $abi"; exit 1;;
  esac
  rustup target add "$target"
  cat > "$WORK/triplets/$triplet.cmake" <<T
set(VCPKG_TARGET_ARCHITECTURE $arch)
set(VCPKG_CRT_LINKAGE dynamic)
set(VCPKG_LIBRARY_LINKAGE static)
set(VCPKG_CMAKE_SYSTEM_NAME Android)
set(VCPKG_CMAKE_SYSTEM_VERSION 24)
set(VCPKG_BUILD_TYPE release)
set(VCPKG_MAKE_BUILD_TRIPLET "--host=$host")
set(VCPKG_CMAKE_CONFIGURE_OPTIONS -DANDROID_ABI=$abi)
T
  installed="$WORK/vcpkg_installed-$abi"
  cd "$ROOT/stream-server"
  "$VCPKG_ROOT/vcpkg" install --triplet "$triplet" --x-install-root="$installed" \
    --overlay-triplets="$WORK/triplets" --overlay-ports=vcpkg-overlays
  (
    export VCPKG_INSTALLED_DIR="$installed" VCPKGRS_TRIPLET="$triplet" PKG_CONFIG_ALLOW_CROSS=1
    export PKG_CONFIG_PATH="$installed/$triplet/lib/pkgconfig" PKG_CONFIG_SYSROOT_DIR="$installed/$triplet"
    export OPENSSL_DIR="$installed/$triplet"
    cd server
    # 32-bit x86 needs the atomic functions of the NDK, which Rust does not link by itself
    extra=()
    [ "$abi" = x86 ] && extra=(-C "link-arg=$(ls "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/lib/clang/*/lib/linux/libclang_rt.builtins-i686-android.a)")
    cargo ndk --target "$target" --platform 24 rustc --release --features libtorrent --no-default-features --lib -- "${extra[@]}"
  )
  "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin/llvm-nm -D --undefined-only "target/$target/release/libstream_server.so" \
    | grep __atomic_ && { echo "$abi: the server would not load on Android"; exit 1; }
  cp "target/$target/release/libstream_server.so" "$ROOT/app/src/main/jniLibs/$abi/"
  echo "built $abi"
done
