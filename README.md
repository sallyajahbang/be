# Sally Cam

Kamera khusus video untuk Android (Kotlin + C++ + AndroidX + Jetpack Compose), Camera2 API, semua kontrol manual.

- ISO, shutter, fokus, white balance (Kelvin) manual; tiap kontrol bisa dialihkan ke Auto
- Profil tonemap: Standar / Flat / Log (kekuatan bisa diatur) / Linear lewat kurva Camera2
- "Hilangkan pemrosesan": NR, edge, hot pixel, aberasi, shading, distorsi, face detect, OIS/EIS dimatikan
- Preset: simpan/muat seluruh pengaturan (JSON di filesDir/profiles)
- Resolusi, fps, codec (H.264/HEVC), bitrate, audio mic (UNPROCESSED bila didukung)
- Histogram + clipping + ketajaman dihitung di C++ (opsional)
- Hasil: Movies/SallyCam/LOGCAM_*.mp4

Build: push ke GitHub, buka tab Actions, jalankan "Build APK", unduh artifact `SallyCam-apk`.
minSdk 29, arm64-v8a.
