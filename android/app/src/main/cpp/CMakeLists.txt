# iTantra native code: the Tiny Voca Indic 30M TTS engine (ggml) + eSpeak NG 1.52.0 + a JNI bridge.
# sherpa-onnx (STT + VAD) comes prebuilt from its AAR and is not built here.
cmake_minimum_required(VERSION 3.18)
project(itantra_native C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

get_filename_component(ITANTRA_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../.." ABSOLUTE)
set(THIRD_PARTY "${ITANTRA_ROOT}/third_party")

# ---------------------------------------------------------------- OpenMP: use the NDK's static libomp.a
# (FindOpenMP would pick libomp.so, which Android does not ship).
if(ANDROID_ABI STREQUAL "x86_64")
    set(ITANTRA_OMP_ARCH x86_64)
else()
    set(ITANTRA_OMP_ARCH aarch64)
endif()
file(GLOB ITANTRA_LIBOMP_A "${ANDROID_TOOLCHAIN_ROOT}/lib/clang/*/lib/linux/${ITANTRA_OMP_ARCH}/libomp.a")
if (ITANTRA_LIBOMP_A)
  list(GET ITANTRA_LIBOMP_A 0 ITANTRA_LIBOMP_A)
  set(OpenMP_omp_LIBRARY "${ITANTRA_LIBOMP_A}" CACHE FILEPATH "" FORCE)
endif()

# ---------------------------------------------------------------- ggml v0.29.0 (CPU only, static)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)          # cross-compiling: no -march=native
set(GGML_OPENMP ON CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE ON CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
add_subdirectory("${THIRD_PARTY}/ggml" ggml EXCLUDE_FROM_ALL)

# ---------------------------------------------------------------- eSpeak NG 1.52.0 (phonemizer only), shared:
# the Tiny Voca front end dlopen()s libespeak-ng.so at run time, exactly as on the desktop.
set(ESPEAK_SRC "${THIRD_PARTY}/espeak-ng/src")
set(HAVE_MKSTEMP 1)
set(USE_ASYNC 0)
set(USE_KLATT 0)
set(USE_LIBPCAUDIO 0)
set(USE_LIBSONIC 0)
set(USE_MBROLA 0)
set(USE_SPEECHPLAYER 0)
set(PROJECT_VERSION "1.52.0")
configure_file("${ESPEAK_SRC}/libespeak-ng/config.h.in" "${CMAKE_CURRENT_BINARY_DIR}/espeak-config/config.h")

add_library(ucd STATIC
    ${ESPEAK_SRC}/ucd-tools/src/case.c
    ${ESPEAK_SRC}/ucd-tools/src/categories.c
    ${ESPEAK_SRC}/ucd-tools/src/ctype.c
    ${ESPEAK_SRC}/ucd-tools/src/proplist.c
    ${ESPEAK_SRC}/ucd-tools/src/scripts.c
    ${ESPEAK_SRC}/ucd-tools/src/tostring.c)
target_include_directories(ucd PUBLIC ${ESPEAK_SRC}/ucd-tools/src/include)

set(ESPEAK_LIB_SRC
    common.c mnemonics.c error.c ieee80.c compiledata.c compiledict.c dictionary.c encoding.c intonation.c
    langopts.c numbers.c phoneme.c phonemelist.c readclause.c setlengths.c soundicon.c spect.c ssml.c synthdata.c
    synthesize.c tr_languages.c translate.c translateword.c voices.c wavegen.c speech.c espeak_api.c)
list(TRANSFORM ESPEAK_LIB_SRC PREPEND "${ESPEAK_SRC}/libespeak-ng/")
add_library(espeak-ng SHARED ${ESPEAK_LIB_SRC})
target_include_directories(espeak-ng PRIVATE
    "${CMAKE_CURRENT_BINARY_DIR}/espeak-config"
    ${ESPEAK_SRC}/include
    ${ESPEAK_SRC}/include/compat
    ${ESPEAK_SRC}/libespeak-ng)
target_compile_definitions(espeak-ng PRIVATE LIBESPEAK_NG_EXPORT=1 "PATH_ESPEAK_DATA=\"/data/local/tmp/espeak-ng-data\"")
target_compile_options(espeak-ng PRIVATE -O2 -fvisibility=hidden -fno-exceptions -fwrapv -Wno-everything)
target_link_libraries(espeak-ng PRIVATE ucd m log)

# ---------------------------------------------------------------- Tiny Voca engine + front end
set(TV "${CMAKE_CURRENT_SOURCE_DIR}/tinyvoca")
add_library(tts_engine STATIC ${TV}/tts.cpp ${TV}/synth.cpp)
target_include_directories(tts_engine PUBLIC ${TV})
target_link_libraries(tts_engine PUBLIC ggml)
target_compile_options(tts_engine PRIVATE -O3 -fopenmp)

add_library(m22_frontend STATIC ${TV}/m22_frontend.cpp ${TV}/unicode.cpp ${TV}/espeak.cpp)
target_include_directories(m22_frontend PUBLIC ${TV})
target_compile_options(m22_frontend PRIVATE -O2)

# ---------------------------------------------------------------- JNI bridge
add_library(tinyvoca_jni SHARED tinyvoca_jni.cpp lid_jni.cpp)
# ONNX Runtime C API header (MIT, v1.28.2): the library itself comes from the sherpa-onnx AAR and is dlopen()ed.
target_include_directories(tinyvoca_jni PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/ort)
target_link_libraries(tinyvoca_jni PRIVATE tts_engine m22_frontend ggml ${CMAKE_DL_LIBS} log android)
# OpenMP (used by ggml and the synthesizer) linked statically: Android ships no libomp.so.
target_link_options(tinyvoca_jni PRIVATE -fopenmp -static-openmp)
target_compile_options(tinyvoca_jni PRIVATE -O2)
# Package libespeak-ng.so next to libtinyvoca_jni.so (it is dlopen()ed, so make the dependency explicit).
add_dependencies(tinyvoca_jni espeak-ng)
