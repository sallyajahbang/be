cmake_minimum_required(VERSION 3.22.1)
project(scratchjvm)

add_library(scratchjvm SHARED
    jvm_bridge.cpp
)

find_library(log-lib log)
find_library(android-lib android)

target_link_libraries(scratchjvm
    ${log-lib}
    ${android-lib}
)

# NOTE: this target currently only satisfies the JNI method signatures
# declared in JvmBridge.kt with stub implementations. The real work —
# embedding/launching a JVM and bridging its GL calls to Android — is not
# implemented here yet. See JvmBridge.kt's doc comment for what's required.
