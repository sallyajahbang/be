cmake_minimum_required(VERSION 3.22.1)
project(logcam_native CXX)

add_library(logcam_native SHARED analyzer.cpp)
target_compile_options(logcam_native PRIVATE -O3 -Wall)
target_link_options(logcam_native PRIVATE -Wl,-z,max-page-size=16384)
