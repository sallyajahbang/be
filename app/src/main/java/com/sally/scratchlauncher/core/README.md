# Core — status

What's working end-to-end:
- Compose UI (Home, Versions screens), navigation
- Live fetch of Mojang's official version manifest (`VersionManifestRepository`)
- GitHub Actions build producing a debug APK on every push

What's a stub, by design, for this first pass:
- `LaunchController.launch()` — needs library/asset resolution + download
  pipeline implemented against the per-version Mojang JSON (version.url in
  `MojangVersion`).
- `JvmBridge` / `jvm_bridge.cpp` — JNI signatures exist, native side returns
  "not implemented". Making this real needs:
  1. An Android-arm64 JRE/JVM (build or embed one)
  2. A desktop-OpenGL → GLES translation layer (GL4ES / ANGLE / Zink)
  3. LWJGL natives rebuilt against that layer

Suggested next milestones, roughly in order:
1. Library/asset downloader (`core/download`) — pure Kotlin, no native work
2. Pick and integrate a JRE-for-Android build
3. Pick and integrate a GL translation layer, get LWJGL natives building
4. Wire `JvmBridge.nativeLaunch` to actually exec the JVM with resolved args
5. Render loop: get the game's surface showing in `GameActivity`
