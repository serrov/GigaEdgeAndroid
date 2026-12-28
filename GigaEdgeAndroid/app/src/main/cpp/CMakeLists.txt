cmake_minimum_required(VERSION 3.22.1)

project(gigaedge_jni CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# The prebuilt Giga Edge SDK (libgiga_edge_runtime.so + public headers) is installed by
# giga-edge-sdk/tools/scripts/build_giga_edge.sh with COMPILE_SHARED_RUNTIME=ON.
# giga_edge_runtime_DIR is passed by Gradle.
find_package(giga_edge_runtime CONFIG REQUIRED)

add_library(gigaedge_jni SHARED native_engine.cpp)

target_link_libraries(gigaedge_jni PRIVATE
    giga_edge::giga_edge_runtime
    android
    log
)
