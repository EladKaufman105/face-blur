#!/usr/bin/env bash
# Fetches the translation engine, Bergamot (MPL-2.0) on Mozilla's Marian fork (MIT), from
# mozilla/translations at a pinned commit into app/src/main/cpp/bergamot for the native build
# (app/src/main/cpp/translate/CMakeLists.txt), and PCRE2 at a pinned SHA-256. git checks every
# object against the commit's hash, and the commit names each submodule's commit. Then a few lines
# of the build files are changed (no git calls, no programs built or JIT), and one line of Marian's
# src/common/logging.cpp is removed (no crash handlers of its own): each change must match, or the
# script stops.
set -euo pipefail
REPO=https://github.com/mozilla/translations.git
COMMIT=69c16b73f5e907466799d79e14b8df2241479c41
PCRE2_VERSION=10.45
PCRE2_SHA256=0e138387df7835d7403b8351e2226c1377da804e0737db0e071b48f07c9d12ee
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DIR="$ROOT/app/src/main/cpp/bergamot"
STAMP="$COMMIT $(sha256sum "$ROOT/ci/fetch-bergamot.sh" | cut -d' ' -f1)"
if [ -f "$DIR/.fetched" ] && [ "$(cat "$DIR/.fetched")" = "$STAMP" ]; then exit 0; fi
# No background housekeeping: it can still be writing into .git when that is removed below.
export GIT_CONFIG_COUNT=2 GIT_CONFIG_KEY_0=gc.auto GIT_CONFIG_VALUE_0=0 GIT_CONFIG_KEY_1=maintenance.auto GIT_CONFIG_VALUE_1=false
rm -rf "$DIR"
git init -q "$DIR"
git -C "$DIR" remote add origin "$REPO"
git -C "$DIR" fetch -q --depth 1 origin "$COMMIT"
git -C "$DIR" -c advice.detachedHead=false checkout -q FETCH_HEAD
[ "$(git -C "$DIR" rev-parse HEAD)" = "$COMMIT" ] || { echo "fetch-bergamot: not the pinned commit" >&2; exit 1; }
M=inference/marian-fork/src/3rd_party
git -C "$DIR" submodule update -q --init --depth 1 inference/3rd_party/ssplit-cpp "$M/sentencepiece" "$M/intgemm" "$M/ruy" "$M/simd_utils"
git -C "$DIR/$M/ruy" submodule update -q --init --depth 1 third_party/cpuinfo
# Only the engine is built; the training pipeline and the git data are not kept.
find "$DIR" -name .git -prune -exec rm -rf {} +
find "$DIR" -mindepth 1 -maxdepth 1 ! -name inference ! -name LICENSE -exec rm -rf {} +

pcre="$DIR/inference/3rd_party/ssplit-cpp/src/3rd-party"
mkdir -p "$pcre"
curl -sSfL --retry 4 --retry-all-errors --max-time 600 -o "$pcre/pcre2.tar.gz" \
  "https://github.com/PCRE2Project/pcre2/releases/download/pcre2-$PCRE2_VERSION/pcre2-$PCRE2_VERSION.tar.gz"
echo "$PCRE2_SHA256  $pcre/pcre2.tar.gz" | sha256sum -c --status || { echo "fetch-bergamot: PCRE2's SHA-256 doesn't match" >&2; exit 1; }
tar -xzf "$pcre/pcre2.tar.gz" -C "$pcre"
rm "$pcre/pcre2.tar.gz"

python3 -I - "$DIR/inference" "$PCRE2_VERSION" <<'PY'
import pathlib, sys
root, pcre2 = pathlib.Path(sys.argv[1]), sys.argv[2]
def edit(file, old, new):
    p = root / file
    s = p.read_text(encoding="utf-8")
    if s.count(old) != 1:
        sys.exit(f"fetch-bergamot: {file}: {old!r} found {s.count(old)} times")
    p.write_text(s.replace(old, new), encoding="utf-8")

# No benchmark or server programs.
edit("CMakeLists.txt", "  add_subdirectory(src/app)\n", "")
# No git calls while configuring (the sources are not a repository).
edit("marian-fork/CMakeLists.txt", "execute_process(COMMAND git submodule update --init --recursive --no-fetch\n                WORKING_DIRECTORY ${CMAKE_CURRENT_SOURCE_DIR})\n", "")
p = root / "marian-fork/src/CMakeLists.txt"
s = p.read_text(encoding="utf-8")
a = s.index("set(MARIAN_GIT_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../.git)")
b = s.index("# make sure all local dependencies are installed first", a)
p.write_text(s[:a] + s[b:], encoding="utf-8")
(root / "marian-fork/src/common/git_revision.h").write_text('#define GIT_REVISION "pinned"\n', encoding="utf-8")
# No crash handlers of its own: Marian's loggers, made with every BlockingService, would take over the
# whole process's SIGSEGV, SIGFPE and std::terminate, and throw C++ exceptions out of a signal handler.
# A native crash anywhere in the app stays Android's to report.
edit("marian-fork/src/common/logging.cpp", "  setErrorHandlers();\n  return loggers;", "  return loggers;")
# SentencePiece's library only.
edit("marian-fork/src/3rd_party/CMakeLists.txt", "  if (NOT USE_WASM_COMPATIBLE_SOURCE)\n  set_target_properties(spm_encode", "  if (NOT SPM_BUILD_LIBRARY_ONLY)\n  set_target_properties(spm_encode")
edit("marian-fork/src/3rd_party/CMakeLists.txt", "  if (NOT USE_WASM_COMPATIBLE_SOURCE)\n    list(APPEND SENTENCEPIECE_TARGETS spm_decode", "  if (NOT SPM_BUILD_LIBRARY_ONLY)\n    list(APPEND SENTENCEPIECE_TARGETS spm_decode")
# PCRE2: the newer release checked above (ssplit names 10.39), no download of its own, no JIT (no
# writable and executable memory), and the build's own ninja.
find = "3rd_party/ssplit-cpp/cmake/FindPCRE2.cmake"
edit(find, 'set(PCRE2_VERSION "10.39")', f'set(PCRE2_VERSION "{pcre2}")')
edit(find, "    URL ${PCRE2_URL}\n    DOWNLOAD_DIR ${PCRE2_SRC_DIR}\n", '    DOWNLOAD_COMMAND ""\n')
edit(find, '    set(PCRE2_JIT_OPTION  "-DPCRE2_SUPPORT_JIT=ON")', '    set(PCRE2_JIT_OPTION  "-DPCRE2_SUPPORT_JIT=OFF")')
edit(find, "  set(PCRE2_CONFIGURE_OPTIONS\n", "  set(PCRE2_CONFIGURE_OPTIONS\n    -DCMAKE_MAKE_PROGRAM=${CMAKE_MAKE_PROGRAM}\n    -DPCRE2_BUILD_PCRE2GREP=OFF\n    -DPCRE2_BUILD_TESTS=OFF\n")
# The outer build's generator too: the program above is ninja, the default generator writes Makefiles.
edit(find, "CONFIGURE_COMMAND ${CMAKE_COMMAND} ${PCRE2_SRC_DIR}", "CONFIGURE_COMMAND ${CMAKE_COMMAND} -G ${CMAKE_GENERATOR} ${PCRE2_SRC_DIR}")
PY
echo "$STAMP" > "$DIR/.fetched"
