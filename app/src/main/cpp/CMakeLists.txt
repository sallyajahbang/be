cmake_minimum_required(VERSION 3.22.1)
project(feather)

add_library(feather SHARED blocker.cpp)

find_library(log-lib log)
target_link_libraries(feather ${log-lib})

# Efek liquid glass
add_library(liquidglass SHARED glass_jni.cpp)
target_link_libraries(liquidglass jnigraphics ${log-lib})
