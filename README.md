# Scratch MC Launcher

A from-scratch (no fork of PojavLauncher/Zalith) Android Minecraft Java
launcher. Kotlin + Jetpack Compose UI, C++/NDK native layer, built via
GitHub Actions.

## Current scope (v0.1.0-core)

Core only: browse Minecraft versions, prepare to install/run. See
[`app/src/main/java/com/sally/scratchlauncher/core/README.md`](app/src/main/java/com/sally/scratchlauncher/core/README.md)
for exactly what's implemented vs. stubbed, and the suggested build order
for the parts that still need real native work (JVM-for-Android, OpenGL
translation layer, LWJGL natives).

## Build

Locally (needs Android SDK + NDK r26d installed):
```
./gradlew assembleDebug
```

Or just push to `main` / open a PR — GitHub Actions builds a debug APK and
uploads it as a workflow artifact ("scratch-mc-launcher-debug").

## Project layout

```
app/src/main/java/com/sally/scratchlauncher/
  MainActivity.kt           Compose entry point + nav graph
  ui/screens/                Home, Versions screens
  core/
    LaunchController.kt      Orchestrates version -> download -> launch (stub)
    GameActivity.kt           Hosts the running game surface (separate process)
    download/
      VersionManifestRepository.kt  Live Mojang version list (fully working)
    jvm/
      JvmBridge.kt            JNI contract into the native launch layer (stub)
app/src/main/cpp/
  jvm_bridge.cpp              Native stub implementing JvmBridge's JNI methods
```
