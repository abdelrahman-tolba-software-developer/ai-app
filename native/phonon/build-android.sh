#!/bin/bash
# Build libptts_ffi.so (Phonon TTS, gradium-ai/xn-ptts) for the Android app and
# drop it where Gradle packages it: shared/src/androidMain/jniLibs/<abi>/.
#
# The app loads it at runtime through dlopen (native/jni/phonon_jni.cpp), so a
# build without this library still works — Settings just reports the natural
# voice as unavailable and the OS voice keeps speaking.
#
# Needs: Rust (rustup), the Android NDK (r27+), network access for the clone.
# Pin: the ptts-ffi C ABI is declared by hand in native/phonon/ptts.h — bump
# PTTS_REF and that header together.
set -euo pipefail
cd "$(dirname "$0")/../.."

PTTS_REF="${PTTS_REF:-v0.9.0}"
SRC=native/phonon/xn-ptts
OUT=shared/src/androidMain/jniLibs

if [ -z "${ANDROID_NDK_HOME:-}" ]; then
    SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
    ANDROID_NDK_HOME="$(ls -d "$SDK"/ndk/* 2>/dev/null | sort -V | tail -1)"
    export ANDROID_NDK_HOME
fi
[ -d "$ANDROID_NDK_HOME" ] || { echo "Android NDK not found; set ANDROID_NDK_HOME" >&2; exit 1; }

if [ ! -d "$SRC/.git" ]; then
    git clone --depth 1 --branch "$PTTS_REF" https://github.com/gradium-ai/xn-ptts.git "$SRC"
fi

export PATH="$HOME/.cargo/bin:$PATH"
# A standalone Rust (e.g. Homebrew's `rust` formula) can shadow rustup's
# cargo/rustc on PATH; it has no Android std, so the build dies with
# "can't find crate for `core`". Put rustup's active toolchain first.
if command -v rustup >/dev/null; then
    TOOLCHAIN_BIN="$(dirname "$(rustup which rustc)")"
    export PATH="$TOOLCHAIN_BIN:$PATH"
fi
command -v cargo-ndk >/dev/null || cargo install cargo-ndk

# upstream android/build.sh writes android/jniLibs inside the checkout
(cd "$SRC" && ./android/build.sh)

mkdir -p "$OUT"
cp -R "$SRC"/android/jniLibs/* "$OUT"/
du -sh "$OUT"/*/libptts_ffi.so
