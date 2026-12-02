#!/usr/bin/env bash
set -euo pipefail

# Builds the Rust JNI helper for the only ABIs supported by SkyLog.
# Requires the Android NDK and rustup targets:
#   rustup target add aarch64-linux-android armv7-linux-androideabi

NDK="${ANDROID_NDK_HOME:-/opt/android-sdk/ndk/28.2.13676358}"
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
API=29
ROOT="$(cd "$(dirname "$0")" && pwd)"
JNI="$ROOT/../../app/src/main/jniLibs"

export CC_aarch64_linux_android="$TOOLCHAIN/aarch64-linux-android${API}-clang"
export AR_aarch64_linux_android="$TOOLCHAIN/llvm-ar"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CC_aarch64_linux_android"

export CC_armv7_linux_androideabi="$TOOLCHAIN/armv7a-linux-androideabi${API}-clang"
export AR_armv7_linux_androideabi="$TOOLCHAIN/llvm-ar"
export CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER="$CC_armv7_linux_androideabi"

cd "$ROOT"
cargo build --release --target aarch64-linux-android
cargo build --release --target armv7-linux-androideabi

mkdir -p "$JNI/arm64-v8a" "$JNI/armeabi-v7a"
cp target/aarch64-linux-android/release/libskylog_native.so "$JNI/arm64-v8a/"
cp target/armv7-linux-androideabi/release/libskylog_native.so "$JNI/armeabi-v7a/"
echo "Rust libraries copied to $JNI"
