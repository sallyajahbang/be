cmake_minimum_required(VERSION 3.22.1)
project(waclient_bridge CXX)

# libnode.so disalin oleh CI ke app/src/main/jniLibs/<abi>/
add_library(node SHARED IMPORTED)
set_target_properties(node PROPERTIES
    IMPORTED_LOCATION ${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libnode.so)

add_library(waclient_bridge SHARED native-lib.cpp)
target_link_libraries(waclient_bridge node log dl c++_shared)
