# Builds libdwgjni.so: JNI wrapper + LibreDWG 0.13.3 (DWG decoder and ASCII
# DXF writer only) compiled directly from the vendored sources.
#
# LibreDWG's own configure/CMake checks are not used; config/config.h is a
# hand-written configuration for Android (bionic).
cmake_minimum_required(VERSION 3.18)
project(dwgjni C)

set(CMAKE_C_STANDARD 99)
set(CMAKE_C_EXTENSIONS ON)
set(CMAKE_C_VISIBILITY_PRESET hidden)

set(LIBREDWG_DIR ${CMAKE_CURRENT_SOURCE_DIR}/libredwg)

# Decoder + DXF writer. Deliberately NOT built: encode.c, in_dxf.c, in_json.c,
# dxfclasses.c (USE_WRITE), out_json.c, out_geojson.c (DISABLE_JSON),
# out_dxfb.c (binary DXF), print.c.
set(LIBREDWG_SOURCES
    ${LIBREDWG_DIR}/src/dwg.c
    ${LIBREDWG_DIR}/src/common.c
    ${LIBREDWG_DIR}/src/codepages.c
    ${LIBREDWG_DIR}/src/bits.c
    ${LIBREDWG_DIR}/src/decode.c
    ${LIBREDWG_DIR}/src/decode_r11.c
    ${LIBREDWG_DIR}/src/decode_r2007.c
    ${LIBREDWG_DIR}/src/reedsolomon.c
    ${LIBREDWG_DIR}/src/free.c
    ${LIBREDWG_DIR}/src/hash.c
    ${LIBREDWG_DIR}/src/dynapi.c
    ${LIBREDWG_DIR}/src/classes.c
    ${LIBREDWG_DIR}/src/dwg_api.c
    ${LIBREDWG_DIR}/src/objects.c
    ${LIBREDWG_DIR}/src/geom.c
    ${LIBREDWG_DIR}/src/out_dxf.c
)

add_library(redwg STATIC ${LIBREDWG_SOURCES})
target_include_directories(redwg PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}/config   # hand-written config.h
    ${LIBREDWG_DIR}/include
    ${LIBREDWG_DIR}/src
)
target_compile_definitions(redwg PRIVATE HAVE_CONFIG_H _GNU_SOURCE)
target_compile_options(redwg PRIVATE
    -w                      # third-party code: no warnings
    -fno-strict-aliasing    # LibreDWG type-puns freely
    -fwrapv
    -ffunction-sections -fdata-sections
)
set_target_properties(redwg PROPERTIES POSITION_INDEPENDENT_CODE ON)

add_library(dwgjni SHARED dwgjni.c)
target_compile_options(dwgjni PRIVATE -Wall -Wextra -ffunction-sections -fdata-sections)
target_link_libraries(dwgjni PRIVATE redwg log m)
target_link_options(dwgjni PRIVATE
    -Wl,-z,max-page-size=16384   # 16 KB page-size devices
    -Wl,--gc-sections
    -Wl,--exclude-libs,ALL       # export only the JNI entry point
)
