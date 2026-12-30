cmake_minimum_required(VERSION 3.22.1)
project(merger C)
add_executable(merger merger.c)
set_target_properties(merger PROPERTIES PREFIX "lib" SUFFIX ".so"
  RUNTIME_OUTPUT_DIRECTORY "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}")
target_link_libraries(merger m)
