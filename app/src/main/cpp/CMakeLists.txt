cmake_minimum_required(VERSION 3.22.1)
project(cam2native CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(cam2native SHARED native-lib.cpp)

find_library(log-lib log)
find_library(jnigraphics-lib jnigraphics)
target_link_libraries(cam2native ${log-lib} ${jnigraphics-lib})

target_compile_options(cam2native PRIVATE -O3 -Wall -fvisibility=hidden)
# Dukungan perangkat dengan page size 16 KB (Android 15+)
target_link_options(cam2native PRIVATE "-Wl,-z,max-page-size=16384")
