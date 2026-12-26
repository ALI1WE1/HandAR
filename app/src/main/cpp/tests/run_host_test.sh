#!/usr/bin/env bash
# Compiles the native core with the host compiler and checks it against the golden vectors
# in app/src/test/resources. Run from anywhere; the NDK is not required.
set -euo pipefail

cd "$(dirname "$0")/.."
mkdir -p build

CXX="${CXX:-g++}"
"$CXX" -std=c++17 -O2 -Wall -Wextra -I. \
    tests/host_test.cpp handar_physics.cpp handar_mesh.cpp handar_yuv.cpp \
    -o build/host_test

./build/host_test ../../test/resources
