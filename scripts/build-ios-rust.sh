#!/usr/bin/env bash
set -euo pipefail

# Builds FoldComicFFI.xcframework for iOS (device + Simulator) and generates
# UniFFI Swift bindings. Must be run on macOS with Xcode command-line tools.

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUST_DIR="$REPO_ROOT/foldcomic-rs"
IOS_DIR="$REPO_ROOT/ios"
GEN_DIR="$IOS_DIR/Generated"
XCF_OUT="$IOS_DIR/Frameworks/FoldComicFFI.xcframework"

if [[ "$(uname -s)" != "Darwin" ]]; then
  echo "Error: iOS XCFramework build requires macOS with Xcode." >&2
  exit 1
fi

rustup target add aarch64-apple-ios aarch64-apple-ios-sim x86_64-apple-ios

echo "Building Rust staticlib for iOS targets..."
export IPHONEOS_DEPLOYMENT_TARGET="16.0"
cargo build --manifest-path "$RUST_DIR/Cargo.toml" -p foldcomic-ffi --release --target aarch64-apple-ios
cargo build --manifest-path "$RUST_DIR/Cargo.toml" -p foldcomic-ffi --release --target aarch64-apple-ios-sim
cargo build --manifest-path "$RUST_DIR/Cargo.toml" -p foldcomic-ffi --release --target x86_64-apple-ios

echo "Generating UniFFI Swift bindings..."
rm -rf "$GEN_DIR"
mkdir -p "$GEN_DIR" "$IOS_DIR/Frameworks"
cargo build --manifest-path "$RUST_DIR/Cargo.toml" -p foldcomic-ffi --features cli --bin uniffi-bindgen
(
  cd "$RUST_DIR"
  "$RUST_DIR/target/debug/uniffi-bindgen" generate \
    --library "$RUST_DIR/target/aarch64-apple-ios/release/libfoldcomic_ffi.a" \
    --language swift \
    --out-dir "$GEN_DIR"
)

echo "Creating fat Simulator static library..."
SIM_DIR="$RUST_DIR/target/ios-sim-universal"
mkdir -p "$SIM_DIR"
lipo -create \
  "$RUST_DIR/target/aarch64-apple-ios-sim/release/libfoldcomic_ffi.a" \
  "$RUST_DIR/target/x86_64-apple-ios/release/libfoldcomic_ffi.a" \
  -output "$SIM_DIR/libfoldcomic_ffi.a"

echo "Packaging Headers and modulemap for XCFramework..."
HEADERS_DIR="$RUST_DIR/target/ios-headers"
rm -rf "$HEADERS_DIR" "$XCF_OUT"
mkdir -p "$HEADERS_DIR"
cp "$GEN_DIR/foldcomic_ffiFFI.h" "$HEADERS_DIR/"
cp "$GEN_DIR/foldcomic_ffiFFI.modulemap" "$HEADERS_DIR/module.modulemap"

xcodebuild -create-xcframework \
  -library "$RUST_DIR/target/aarch64-apple-ios/release/libfoldcomic_ffi.a" \
  -headers "$HEADERS_DIR" \
  -library "$SIM_DIR/libfoldcomic_ffi.a" \
  -headers "$HEADERS_DIR" \
  -output "$XCF_OUT"

echo "Done! XCFramework created at $XCF_OUT and Swift bindings at $GEN_DIR/foldcomic_ffi.swift"
