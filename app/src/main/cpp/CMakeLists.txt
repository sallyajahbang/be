cmake_minimum_required(VERSION 3.22.1)
project("sallyjavalauncher")

add_library(
        sallynative
        SHARED
        native-lib.cpp
)

find_library(log-lib log)
find_library(android-lib android)

target_link_libraries(
        sallynative
        ${log-lib}
        ${android-lib}
)

target_compile_options(sallynative PRIVATE -Wall -Wextra)
