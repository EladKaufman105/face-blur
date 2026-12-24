#!/bin/bash
# Builds whisper.cpp (the speech recognizer of the Subtitles feature) as an XCFramework for iOS device + simulator:
#   ios/vendor/whisper.xcframework   (static, module "whisper": `import whisper`; Metal on a device, CPU in the simulator)
# The same version as Android's ci/fetch-whisper.sh (tag v1.9.5). Run it BEFORE `xcodegen generate`: project.yml links the
# framework, so the project does not build without it. Needs Xcode (xcodebuild, libtool), cmake and git. About 10-20 minutes
# on a macos-15 runner (unmeasured: nothing here could run it), so cache ios/vendor/whisper.xcframework by this file's hash.
#
# It reuses whisper.cpp's own build-xcframework.sh functions (setup_framework_structure, combine_static_libraries) and
# replaces its platform list (macOS, visionOS and tvOS are not needed) with the two iOS slices.
set -euo pipefail

TAG="${WHISPER_TAG:-v1.9.5}"
# The commit the tag named when it was chosen: a tag can be moved. Change both together.
SHA="${WHISPER_SHA:-d1be6fde11ac6e0407606b4e42fe72d34add8037}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"      # ios/
VENDOR="$HERE/vendor"
SRC="$VENDOR/whisper.cpp"
OUT="$VENDOR/whisper.xcframework"
STAMP="$OUT/.onit-stamp"
WANT="$TAG $(shasum -a 256 "${BASH_SOURCE[0]}" | cut -d' ' -f1)"

if [ -f "$STAMP" ] && [ "$(cat "$STAMP")" = "$WANT" ]; then
    echo "whisper.xcframework is up to date ($TAG)"
    exit 0
fi

mkdir -p "$VENDOR"
if [ ! -d "$SRC/.git" ]; then
    git clone --depth 1 --branch "$TAG" https://github.com/ggml-org/whisper.cpp "$SRC"
fi
cd "$SRC"
test "$(git rev-parse HEAD)" = "$SHA" || { echo "whisper.cpp is at $(git rev-parse HEAD), not at $TAG's pinned commit $SHA" >&2; exit 1; }

# The original script up to its first build step (its options, tool checks and the two helper functions)...
awk '/^echo "Building for iOS simulator\.\.\."/ { exit } { print }' build-xcframework.sh > "$VENDOR/build-ios-only.sh"
# ...then only the iOS builds.
cat >> "$VENDOR/build-ios-only.sh" <<'STEPS'
BUILD_STATIC_XCFRAMEWORK=ON

echo "Building for iOS simulator..."
cmake -B build-ios-sim -G Xcode \
    "${COMMON_CMAKE_ARGS[@]}" \
    -DCMAKE_OSX_DEPLOYMENT_TARGET=${IOS_MIN_OS_VERSION} \
    -DIOS=ON \
    -DCMAKE_SYSTEM_NAME=iOS \
    -DCMAKE_OSX_SYSROOT=iphonesimulator \
    -DCMAKE_OSX_ARCHITECTURES="arm64;x86_64" \
    -DCMAKE_XCODE_ATTRIBUTE_SUPPORTED_PLATFORMS=iphonesimulator \
    -DCMAKE_C_FLAGS="${COMMON_C_FLAGS}" \
    -DCMAKE_CXX_FLAGS="${COMMON_CXX_FLAGS}" \
    -DWHISPER_COREML="ON" \
    -DWHISPER_COREML_ALLOW_FALLBACK="ON" \
    -S .
cmake --build build-ios-sim --config Release -- -quiet

echo "Building for iOS devices..."
cmake -B build-ios-device -G Xcode \
    "${COMMON_CMAKE_ARGS[@]}" \
    -DCMAKE_OSX_DEPLOYMENT_TARGET=${IOS_MIN_OS_VERSION} \
    -DCMAKE_OSX_SYSROOT=iphoneos \
    -DCMAKE_OSX_ARCHITECTURES="arm64" \
    -DCMAKE_XCODE_ATTRIBUTE_SUPPORTED_PLATFORMS=iphoneos \
    -DCMAKE_C_FLAGS="${COMMON_C_FLAGS}" \
    -DCMAKE_CXX_FLAGS="${COMMON_CXX_FLAGS}" \
    -DWHISPER_COREML="ON" \
    -DWHISPER_COREML_ALLOW_FALLBACK="ON" \
    -S .
cmake --build build-ios-device --config Release -- -quiet

echo "Setting up framework structures..."
setup_framework_structure "build-ios-sim" ${IOS_MIN_OS_VERSION} "ios"
setup_framework_structure "build-ios-device" ${IOS_MIN_OS_VERSION} "ios"

echo "Combining static libraries..."
combine_static_libraries "build-ios-sim" "Release-iphonesimulator" "ios" "true"
combine_static_libraries "build-ios-device" "Release-iphoneos" "ios" "false"

echo "Creating XCFramework..."
rm -rf "$(pwd)/build-apple/whisper.xcframework"
xcodebuild -create-xcframework \
    -framework "$(pwd)/build-ios-sim/framework/whisper.framework" \
    -framework "$(pwd)/build-ios-device/framework/whisper.framework" \
    -output "$(pwd)/build-apple/whisper.xcframework"
STEPS

bash "$VENDOR/build-ios-only.sh"

rm -rf "$OUT"
cp -R build-apple/whisper.xcframework "$OUT"
echo "$WANT" > "$STAMP"
echo "Built $OUT"
