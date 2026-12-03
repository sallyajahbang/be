cmake_minimum_required(VERSION 3.22.1)
project(sallyglass CXX)

add_library(sallyglass SHARED glass_jni.cpp)
target_compile_features(sallyglass PRIVATE cxx_std_17)
target_compile_options(sallyglass PRIVATE -O3)
target_link_libraries(sallyglass jnigraphics)
# Perangkat/OS dengan page size 16 KB.
target_link_options(sallyglass PRIVATE "-Wl,-z,max-page-size=16384")
