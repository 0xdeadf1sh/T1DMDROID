cmake_minimum_required(VERSION 3.22.1)
project(polyphemus_fhe CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(NOT OPENFHE_ROOT)
  get_filename_component(OPENFHE_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../third_party/install" ABSOLUTE)
endif()
set(OPENFHE_PREFIX "${OPENFHE_ROOT}/${ANDROID_ABI}")
if(NOT EXISTS "${OPENFHE_PREFIX}/lib/OpenFHE/OpenFHEConfig.cmake")
  message(FATAL_ERROR
    "OpenFHE for ${ANDROID_ABI} is missing at ${OPENFHE_PREFIX}. "
    "Run scripts/build-openfhe-android.sh first (docs/ANALYZE.md, Building).")
endif()
include("${OPENFHE_PREFIX}/lib/OpenFHE/OpenFHEConfig.cmake")
if(NOT OpenFHE_NATIVE_SIZE STREQUAL "64" OR OpenFHE_OPENMP OR NOT BASE_OPENFHE_VERSION STREQUAL "1.6.1")
  message(FATAL_ERROR "OpenFHE at ${OPENFHE_PREFIX} is not the 1.6.1, 64-bit, no-OpenMP build the contract needs")
endif()

add_library(polyphemus_fhe SHARED fhe_jni.cpp)
target_include_directories(polyphemus_fhe PRIVATE
  ${CMAKE_CURRENT_SOURCE_DIR}
  ${OpenFHE_INCLUDE} ${OpenFHE_INCLUDE}/core ${OpenFHE_INCLUDE}/pke ${OpenFHE_INCLUDE}/binfhe)
target_compile_definitions(polyphemus_fhe PRIVATE MATHBACKEND=4 OPENFHE_VERSION=1.6.1)
target_compile_options(polyphemus_fhe PRIVATE
  -O2 -fvisibility=hidden -fvisibility-inlines-hidden -ffunction-sections -fdata-sections
  -Wno-unused-parameter -Wno-unknown-pragmas)
target_link_libraries(polyphemus_fhe PRIVATE
  -Wl,--start-group OPENFHEpke_static OPENFHEbinfhe_static OPENFHEcore_static -Wl,--end-group log)
target_link_options(polyphemus_fhe PRIVATE
  -Wl,--gc-sections -Wl,--icf=all -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384
  -Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map)
