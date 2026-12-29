#!/usr/bin/env bash
# Mozilla's inference engine (bergamot + marian-fork) with a small per-line benchmark added.
set -euxo pipefail
git clone -q --depth 1 https://github.com/mozilla/translations.git engine
git -C engine log -1 --format='engine %H %cs'
cd engine
git submodule update --init --recursive --depth 1 inference/3rd_party/ssplit-cpp inference/marian-fork/src/3rd_party
cp ../eval/mt/bench.cpp inference/src/app/bench.cpp
printf 'add_executable(mt-bench bench.cpp)\ntarget_link_libraries(mt-bench PRIVATE bergamot-translator-source)\n' >> inference/src/app/CMakeLists.txt
