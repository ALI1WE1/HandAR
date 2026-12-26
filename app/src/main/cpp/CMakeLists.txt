cmake_minimum_required(VERSION 3.22.1)
project(handar_native LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

add_library(handar_native SHARED
    jni_bridge.cpp
    handar_mesh.cpp
    handar_physics.cpp
    handar_yuv.cpp
)

target_include_directories(handar_native PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})

# -O2 even for debug builds: the physics/mesh kernels are the reason this library exists.
# No -ffast-math on purpose: the parity tests compare against the Kotlin reference bit for bit,
# and fast-math would let the compiler reassociate float expressions.
target_compile_options(handar_native PRIVATE -O2 -Wall -Wextra)
