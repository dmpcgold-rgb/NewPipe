cmake_minimum_required(VERSION 3.22)
project(goldasr LANGUAGES C CXX)

include(FetchContent)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS OFF CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
FetchContent_Declare(whisper_gold
    GIT_REPOSITORY https://github.com/ggml-org/whisper.cpp.git
    GIT_TAG 2eeeba56e9edd762b4b38467bab96c2517163158
    GIT_PROGRESS TRUE)
FetchContent_MakeAvailable(whisper_gold)
add_library(goldasr SHARED goldasr.cpp)
target_compile_features(goldasr PRIVATE cxx_std_17)
target_link_libraries(goldasr PRIVATE whisper)
