#!/usr/bin/env bash
# Builds a static iOS library bundle for llama.cpp (Metal backend) +
# bonsai-bridge, ready for Kotlin/Native linking and the iosApp target.
#
# Output:
#   native/ios/prebuilt/libbonsai-bridge.a   (device arm64 + sim arm64 fat)
#   native/ios/BonsaiNative.xcframework      (same libs as an xcframework)
#
# Prereqs: Xcode, cmake (use the Android SDK one if not on PATH:
#   export PATH="$HOME/Library/Android/sdk/cmake/3.22.1/bin:$PATH")
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
NATIVE_DIR="$(dirname "$HERE")"
LLAMA_DIR="$NATIVE_DIR/llama.cpp"
BUILD_DIR="$HERE/build"
OUT_DIR="$HERE/prebuilt"

ARCHS="${BONSAI_IOS_ARCHS:-arm64 os-x86_64-sim}"
DEPLOYMENT_TARGET="${BONSAI_IOS_MIN:-16.0}"

rm -rf "$BUILD_DIR"
mkdir -p "$OUT_DIR"

LIBS=()
for ARCH in $ARCHS; do
    case "$ARCH" in
        arm64)
            SYS="iOS"; A="-arch arm64"; SUF="iphoneos" ;;
        os-x86_64-sim)
            SYS="iOS"; A="-arch x86_64 -isysroot $(xcrun --sdk iphonesimulator --show-sdk-path)"; SUF="iphonesimulator" ;;
        *)
            echo "unknown arch $ARCH" >&2; exit 1 ;;
    esac

    SRC_BUILD="$BUILD_DIR/$SUF"
    cmake -S "$LLAMA_DIR" -B "$SRC_BUILD" \
        -G Xcode \
        -DCMAKE_SYSTEM_NAME="$SYS" \
        -DCMAKE_OSX_ARCHITECTURES="${ARCH/os-x86_64-sim/x86_64}" \
        -DCMAKE_OSX_DEPLOYMENT_TARGET="$DEPLOYMENT_TARGET" \
        -DBUILD_SHARED_LIBS=OFF \
        -DLLAMA_BUILD=OFF -DLLAMA_CURL=OFF \
        -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_EXAMPLES=OFF -DLLAMA_BUILD_SERVER=OFF \
        -DGGML_METAL=ON -DGGML_OPENMP=OFF \
        -DCMAKE_XCODE_ATTRIBUTE_CODE_SIGNING_ALLOWED=NO

    # Build llama + the bridge together via the parent CMake file
    cmake -S "$NATIVE_DIR" -B "$SRC_BUILD/bridge" \
        -G Xcode \
        -DCMAKE_SYSTEM_NAME="$SYS" \
        -DCMAKE_OSX_ARCHITECTURES="${ARCH/os-x86_64-sim/x86_64}" \
        -DCMAKE_OSX_DEPLOYMENT_TARGET="$DEPLOYMENT_TARGET" \
        -DBUILD_SHARED_LIBS=OFF \
        -DCMAKE_XCODE_ATTRIBUTE_CODE_SIGNING_ALLOWED=NO
    cmake --build "$SRC_BUILD/bridge" --config Release --target bonsai-bridge -- CODE_SIGNING_ALLOWED=NO

    # The Xcode generator emits one <target>/build/Release-<sdk>/ dir per
    # target (llama-build/src, llama-build/ggml/src, .../ggml-metal, ...), not
    # a flat dir - collect by find so no backend is silently dropped.
    FOUND=()
    while IFS= read -r A; do
        FOUND+=("$A")
    done < <(find "$SRC_BUILD/bridge" -type f -name "lib*.a" | sort)
    if [[ ${#FOUND[@]} -eq 0 ]]; then
        echo "no static archives under $SRC_BUILD/bridge" >&2
        echo "HINT: CMake did not honour -DBUILD_SHARED_LIBS=OFF" >&2
        exit 1
    fi
    # libtool only *warns* about missing inputs, so a partial bundle would link
    # cleanly and then die on the first model load. Fail loudly instead.
    for NEED in libbonsai-bridge.a libllama.a libggml.a libggml-base.a \
                libggml-cpu.a libggml-metal.a; do
        if ! printf '%s\n' "${FOUND[@]}" | grep -q "/$NEED\$"; then
            echo "missing required archive for $SUF: $NEED" >&2
            exit 1
        fi
    done
    LIBS+=("${FOUND[@]}")
done

# Combine into one fat static archive per platform, then an xcframework.
FRAMEWORK_BINS=()
for SUF in iphoneos iphonesimulator; do
    XARGS=()
    for L in "${LIBS[@]}"; do
        if [[ "$L" == *"Release-$SUF"* ]]; then
            XARGS+=("$L")
        fi
    done
    # Slice not requested (see BONSAI_IOS_ARCHS) - skip rather than emit an
    # empty archive, which xcodebuild -create-xcframework rejects outright.
    if [[ ${#XARGS[@]} -eq 0 ]]; then
        continue
    fi
    SLICE="$BUILD_DIR/combined-$SUF.a"
    libtool -static -o "$SLICE" "${XARGS[@]}"
    FRAMEWORK_BINS+=("-library" "$SLICE" "-headers" "$NATIVE_DIR/bridge")
done

if [[ ! -f "$BUILD_DIR/combined-iphoneos.a" ]]; then
    echo "no iphoneos slice was built" >&2
    exit 1
fi

rm -rf "$HERE/BonsaiNative.xcframework"
xcodebuild -create-xcframework "${FRAMEWORK_BINS[@]}" -output "$HERE/BonsaiNative.xcframework"

# Kotlin/Native links the device slice directly (single-abi during dev;
# App Store builds use the xcframework via the iosApp target).
cp "$BUILD_DIR/combined-iphoneos.a" "$OUT_DIR/libbonsai-bridge.a"
echo "OK: $OUT_DIR/libbonsai-bridge.a ($(du -h "$OUT_DIR/libbonsai-bridge.a" | cut -f1)) + BonsaiNative.xcframework"
