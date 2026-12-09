cmake_minimum_required(VERSION 3.22)
project(telegram_bridge)

# libtdjson.so hasil build TDLib di workflow, disalin ke jniLibs.
add_library(tdjson SHARED IMPORTED)
set_target_properties(tdjson PROPERTIES
    IMPORTED_LOCATION "${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libtdjson.so")

# Header TDLib ada di root submodule (4 level di atas folder ini).
set(TDLIB_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/tdlib")

add_library(telegram_bridge SHARED telegram_bridge.cpp)
target_include_directories(telegram_bridge PRIVATE "${TDLIB_ROOT}")
target_link_libraries(telegram_bridge tdjson log)
