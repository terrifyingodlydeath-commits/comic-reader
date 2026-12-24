#!/usr/bin/env bash
set -euo pipefail

# Builds libfoldcomic_ffi.so for Android ABIs and generates UniFFI Kotlin bindings.
# Works with NDK 26+ on Linux/macOS without requiring cargo-ndk.

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUST_DIR="$REPO_ROOT/foldcomic-rs"
JNI_OUT="$REPO_ROOT/app/src/main/jniLibs"
KT_OUT="$REPO_ROOT/app/src/main/java"

ANDROID_SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"
if [[ -n "${ANDROID_NDK_HOME:-}" && -d "$ANDROID_NDK_HOME" ]]; then
  NDK_DIR="$ANDROID_NDK_HOME"
else
  NDK_DIR="$(ls -1d "$ANDROID_SDK"/ndk/* 2>/dev/null | sort -V | tail -n 1 || true)"
fi

if [[ -z "$NDK_DIR" || ! -d "$NDK_DIR" ]]; then
  echo "Error: Android NDK not found under $ANDROID_SDK/ndk. Install via sdkmanager \"ndk;27.2.12479018\"." >&2
  exit 1
fi

HOST_OS="$(uname -s | tr '[:upper:]' '[:lower:]')"
case "$HOST_OS" in
  linux*) HOST_TAG="linux-x86_64" ;;
  darwin*) HOST_TAG="darwin-x86_64" ;;
  *) echo "Error: Unsupported host OS: $HOST_OS" >&2; exit 1 ;;
esac

TOOLCHAIN="$NDK_DIR/toolchains/llvm/prebuilt/$HOST_TAG/bin"
API_LEVEL="${ANDROID_API_LEVEL:-26}"
PROFILE="${CARGO_PROFILE:-release}"
CARGO_FLAG=""
[[ "$PROFILE" == "release" ]] && CARGO_FLAG="--release"

echo "Using NDK: $NDK_DIR (API $API_LEVEL, profile=$PROFILE)"

build_abi() {
  local RUST_TARGET="$1"
  local ABI="$2"
  local CLANG_PREFIX="$3"

  local CC_BIN="$TOOLCHAIN/${CLANG_PREFIX}${API_LEVEL}-clang"
  local AR_BIN="$TOOLCHAIN/llvm-ar"
  local TARGET_UPPER
  TARGET_UPPER="$(echo "$RUST_TARGET" | tr '[:lower:]-' '[:upper:]_')"

  echo "Building $ABI ($RUST_TARGET)..."
  env \
    "CC_${RUST_TARGET//-/_}=$CC_BIN" \
    "AR_${RUST_TARGET//-/_}=$AR_BIN" \
    "CARGO_TARGET_${TARGET_UPPER}_LINKER=$CC_BIN" \
    "CARGO_TARGET_${TARGET_UPPER}_AR=$AR_BIN" \
    cargo build --manifest-path "$RUST_DIR/Cargo.toml" -p foldcomic-ffi --target "$RUST_TARGET" $CARGO_FLAG

  mkdir -p "$JNI_OUT/$ABI"
  cp "$RUST_DIR/target/$RUST_TARGET/$PROFILE/libfoldcomic_ffi.so" "$JNI_OUT/$ABI/libfoldcomic_ffi.so"
  if [[ -f "$TOOLCHAIN/llvm-strip" && "$PROFILE" == "release" ]]; then
    "$TOOLCHAIN/llvm-strip" --strip-unneeded "$JNI_OUT/$ABI/libfoldcomic_ffi.so" || true
  fi
}

# Build arm64-v8a (modern phones/foldables) and x86_64 (emulators)
ABIS="${ANDROID_ABIS:-arm64-v8a x86_64}"
for ABI in $ABIS; do
  case "$ABI" in
    arm64-v8a) build_abi "aarch64-linux-android" "arm64-v8a" "aarch64-linux-android" ;;
    x86_64) build_abi "x86_64-linux-android" "x86_64" "x86_64-linux-android" ;;
    armeabi-v7a) build_abi "armv7-linux-androideabi" "armeabi-v7a" "armv7a-linux-androideabi" ;;
    *) echo "Unknown ABI: $ABI" >&2; exit 1 ;;
  esac
done

echo "Building host uniffi-bindgen and generating Kotlin bindings..."
cargo build --manifest-path "$RUST_DIR/Cargo.toml" -p foldcomic-ffi --features cli --bin uniffi-bindgen
FIRST_ABI="$(echo "$ABIS" | awk '{print $1}')"
case "$FIRST_ABI" in
  arm64-v8a) FIRST_TARGET="aarch64-linux-android" ;;
  x86_64) FIRST_TARGET="x86_64-linux-android" ;;
  armeabi-v7a) FIRST_TARGET="armv7-linux-androideabi" ;;
esac
(
  cd "$RUST_DIR"
  "$RUST_DIR/target/debug/uniffi-bindgen" generate \
    --library "$RUST_DIR/target/$FIRST_TARGET/$PROFILE/libfoldcomic_ffi.so" \
    --language kotlin \
    --out-dir "$KT_OUT"
)

echo "Done! Native libraries staged in $JNI_OUT and Kotlin bindings in $KT_OUT/uniffi/foldcomic_ffi"
ls -lh "$JNI_OUT"/*/libfoldcomic_ffi.so
