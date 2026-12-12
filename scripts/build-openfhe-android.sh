#!/usr/bin/env bash
# Cross-builds OpenFHE for :fhe into fhe/third_party/install/<abi>; usage in docs/ANALYZE.md.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TP="$ROOT/fhe/third_party"
TAG=v1.6.1
COMMIT=b59e1f291965f14fbee5172cd83a20f5b856204f
JOBS="${JOBS:-3}"
API=31

ndk_version="$(sed -n 's/^ndk *= *"\([^"]*\)".*/\1/p' "$ROOT/gradle/libs.versions.toml")"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$(sed -n 's/^sdk.dir=//p' "$ROOT/local.properties" 2>/dev/null)}}"
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-$sdk/ndk/$ndk_version}}"
[ -f "$NDK/build/cmake/android.toolchain.cmake" ] || { echo "no NDK at $NDK (want $ndk_version)" >&2; exit 1; }

SRC="${OPENFHE_SRC:-$TP/openfhe-development}"
if [ ! -d "$SRC" ]; then
  git clone --depth 1 --branch "$TAG" --recurse-submodules --shallow-submodules \
    https://github.com/openfheorg/openfhe-development.git "$SRC"
fi
head="$(git -C "$SRC" rev-parse HEAD)"
[ "$head" = "$COMMIT" ] || { echo "$SRC is at $head, want $TAG ($COMMIT)" >&2; exit 1; }
[ -f "$SRC/third-party/cereal/include/cereal/cereal.hpp" ] || { echo "cereal submodule missing in $SRC" >&2; exit 1; }

# Patched copy: the checkout may be shared with a server build and is never modified.
WORK="$TP/src"
rm -rf "$WORK"
mkdir -p "$WORK"
tar -C "$SRC" -c --exclude=./.git --exclude=./build --exclude=./docs --exclude=./docker \
  --exclude=./third-party/google-benchmark --exclude=./third-party/google-test \
  --exclude=./third-party/gperftools . | tar -C "$WORK" -x
# bionic declares backtrace() from API 33 only; minSdk is 31.
sed -i 's/^#if defined(__linux__) \&\& defined(__GNUC__)$/#if defined(__linux__) \&\& defined(__GNUC__) \&\& !defined(__ANDROID__)/' \
  "$WORK/src/core/lib/utils/get-call-stack.cpp"
grep -q '!defined(__ANDROID__)' "$WORK/src/core/lib/utils/get-call-stack.cpp" || { echo "call-stack patch failed" >&2; exit 1; }
sed -i 's/-Wall -Werror -DOPENFHE_VERSION/-Wall -DOPENFHE_VERSION/' "$WORK/CMakeLists.txt"

if [ $# -gt 0 ]; then abis=("$@"); else
  IFS=, read -r -a abis <<<"$(sed -n 's/^polyphemus.abis=//p' "$ROOT/gradle.properties")"
fi

for abi in "${abis[@]}"; do
  build="$TP/build/$abi"
  prefix="$TP/install/$abi"
  rm -rf "$build" "$prefix"
  cmake -S "$WORK" -B "$build" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$abi" -DANDROID_PLATFORM="android-$API" -DANDROID_STL=c++_static \
    -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
    -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX="$prefix" \
    -DCMAKE_C_FLAGS="-ffunction-sections -fdata-sections" \
    -DCMAKE_CXX_FLAGS="-ffunction-sections -fdata-sections" \
    -DBUILD_SHARED=OFF -DBUILD_STATIC=ON \
    -DBUILD_UNITTESTS=OFF -DBUILD_EXAMPLES=OFF -DBUILD_BENCHMARKS=OFF -DBUILD_EXTRAS=OFF \
    -DWITH_OPENMP=OFF -DWITH_NATIVEOPT=OFF -DNATIVE_SIZE=64 -DMATHBACKEND=4 \
    -DWITH_MALLOC_TUNING=OFF -DWITH_NUMA_INTERLEAVE=OFF -DWITH_TCM=OFF -DGIT_SUBMOD_AUTO=OFF
  ninja -C "$build" -j "$JOBS" install
  printf '%s %s ndk %s\n' "$TAG" "$COMMIT" "$ndk_version" >"$prefix/OPENFHE_BUILD"
  ls -l "$prefix/lib"/*.a
done
