#!/bin/bash
# Run the natural voice end to end on a connected device/emulator without the
# app: push libptts_ffi.so (from build-android.sh) + a Phonon checkpoint, then
# synthesise one sentence through the same dlopen path phonon_jni.cpp uses.
#
#   native/phonon/smoke-test.sh /path/to/phonon-31m-en-checkpoint
#
# The checkpoint folder needs config.json, tokenizer.json, model.q8.gguf and
# default-voice.safetensors (see PhononVoicePack.FILES).
set -euo pipefail
cd "$(dirname "$0")/../.."

CKPT="${1:?usage: smoke-test.sh <checkpoint-dir>}"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
ADB="$SDK/platform-tools/adb"
NDK="${ANDROID_NDK_HOME:-$(ls -d "$SDK"/ndk/* | sort -V | tail -1)}"
ABI="$("$ADB" shell getprop ro.product.cpu.abi | tr -d '\r')"
case "$ABI" in
    arm64-v8a) TRIPLE=aarch64-linux-android ;;
    x86_64) TRIPLE=x86_64-linux-android ;;
    *) echo "unsupported ABI $ABI" >&2; exit 1 ;;
esac
CC="$(ls "$NDK"/toolchains/llvm/prebuilt/*/bin/${TRIPLE}26-clang | head -1)"
OUT="$(mktemp -d)"
"$CC" -O2 -I native/phonon native/phonon/smoke.c -ldl -o "$OUT/phonon-smoke"

DEST=/data/local/tmp/phonon
"$ADB" shell mkdir -p "$DEST"
"$ADB" push "$OUT/phonon-smoke" shared/src/androidMain/jniLibs/"$ABI"/libptts_ffi.so "$DEST"/ >/dev/null
for f in config.json tokenizer.json model.q8.gguf default-voice.safetensors; do
    "$ADB" push "$CKPT/$f" "$DEST/$f" >/dev/null
done
"$ADB" shell "cd $DEST && chmod 755 phonon-smoke && LD_LIBRARY_PATH=$DEST /system/bin/time -v ./phonon-smoke $DEST 2>&1" \
    | grep -E "ok |failed|set_voice|Maximum resident|Elapsed"
