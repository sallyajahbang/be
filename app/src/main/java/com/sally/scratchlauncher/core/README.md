# Core — status

What's working end-to-end:
- Compose UI (Home, Versions screens), navigation
- Live fetch of Mojang's official version manifest (`VersionManifestRepository`)
- Per-version metadata fetch + parsing (`VersionDetailRepository`, `VersionDetail.kt`)
- Full download pipeline: client jar, applicable libraries (OS-rule filtered),
  asset index + all assets, each verified by SHA1 and skipped if already
  present (`FileDownloader`, `GameFilesInstaller`)
- `LaunchController` drives install end-to-end and reports progress via
  `LaunchState` (Installing / ReadyToLaunch / NativeLaunchUnavailable / Error)
- GitHub Actions build producing a debug APK on every push

What's a stub, by design, for this pass:
- `JvmBridge` / `jvm_bridge.cpp` — JNI signatures exist, native side returns
  "not implemented" (`nativeLaunch` returns -1). `LaunchController` calls it
  and surfaces `NativeLaunchUnavailable` rather than pretending the game
  started. Making this real needs:
  1. An Android-arm64 JRE/JVM (build or embed one)
  2. A desktop-OpenGL → GLES translation layer (GL4ES / ANGLE / Zink)
  3. LWJGL natives rebuilt against that layer
- Native (classifier) library artifacts are not downloaded/extracted yet —
  `GameFilesInstaller` only pulls the plain `artifact` entry per library.
  Desktop LWJGL `.so`s wouldn't run on Android anyway; this gets revisited
  once an Android-targeted LWJGL build exists.

Suggested next milestones, roughly in order:
1. ~~Library/asset downloader (`core/download`)~~ — done
2. Pick and integrate a JRE-for-Android build
3. Pick and integrate a GL translation layer, get LWJGL natives building
4. Download/extract Android-compatible native libraries in `GameFilesInstaller`
5. Wire `JvmBridge.nativeLaunch` to actually exec the JVM with resolved args
6. Render loop: get the game's surface showing in `GameActivity`
