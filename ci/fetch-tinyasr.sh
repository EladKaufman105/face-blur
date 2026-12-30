#!/usr/bin/env bash
# Fetches tinyasr (Apache-2.0) at a pinned commit and builds it with cargo, as a static library per ABI, into
# app/src/main/cpp/tinyasr for the native build. ABIS="arm64-v8a x86_64" (the default: the phone and the emulator).
# Needs rustup (on GitHub's runners); it installs the pinned toolchain and the Android targets. No NDK linker is needed for a
# static library. The crate has no dependencies.
set -euo pipefail
COMMIT=c2e03f26442ab2e4b9e14c3919a85eede2f86d84
RUST=1.90.0
ABIS=${ABIS:-arm64-v8a x86_64}
DIR="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/cpp/tinyasr"

target() {
  case "$1" in
    arm64-v8a) echo aarch64-linux-android ;;
    x86_64) echo x86_64-linux-android ;;
    *) echo "fetch-tinyasr: no Rust target for ABI $1" >&2; return 1 ;;
  esac
}

stamp="$COMMIT $RUST"
ok=1
for abi in $ABIS; do
  { [ -f "$DIR/lib/$abi/libtinyasr.a" ] && [ "$(cat "$DIR/lib/$abi/.built" 2>/dev/null)" = "$stamp" ]; } || ok=0
done
[ "$ok" = 1 ] && exit 0

targets=()
for abi in $ABIS; do targets+=(--target "$(target "$abi")"); done
rustup toolchain install "$RUST" --profile minimal "${targets[@]}" >&2

src=$(mktemp -d); trap 'rm -rf "$src"' EXIT
git -C "$src" init -q
git -C "$src" fetch -q --depth 1 https://github.com/dkaraush/tinyasr "$COMMIT"
git -C "$src" checkout -q FETCH_HEAD
[ "$(git -C "$src" rev-parse HEAD)" = "$COMMIT" ]

mkdir -p "$DIR/include"
cp "$src/include/tinyasr.h" "$src/LICENSE" "$DIR/include/"
for abi in $ABIS; do
  t=$(target "$abi")
  (cd "$src" && cargo "+$RUST" build --release --lib --features c-api --target "$t")
  mkdir -p "$DIR/lib/$abi"
  cp "$src/target/$t/release/libtinyasr.a" "$DIR/lib/$abi/"
  echo "$stamp" > "$DIR/lib/$abi/.built"
done
