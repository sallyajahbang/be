# Cam2 — kamera foto Camera2 (Kotlin + C++ + Compose)

Fokus: fitur dan performa mode foto. UI memakai style default platform Android di tiap versi (tanpa Material 3 / warna custom).

## Fitur
- Camera2 murni: preview `TextureView`, capture JPEG resolusi maksimum, kamera belakang/depan.
- Tombol rana (juga tombol volume), jalur cepat tanpa lock AF/AE bila fokus & eksposur sudah siap; bila belum, urutan AF lock → precapture → capture dengan timeout 2,5 dtk.
- Tap-to-focus (AF/AE region), pinch-zoom, flash OFF/AUTO/ON, kompensasi eksposur (EV).
- Orientasi JPEG mengikuti sensor orientasi perangkat (UI dikunci potret).
- Simpan ke `Pictures/Cam2` lewat MediaStore (tanpa izin storage, minSdk 29).
- **Debug overlay kiri atas**: ID kamera & level hardware, ukuran stream, FPS preview, ISO/eksposur/jarak fokus, state AF/AE, zoom/EV/flash, luma/ketajaman/clipping (dari C++), latensi shutter→capture→saved, kecepatan tulis, memori Java/native, info ABI/NEON.

## Peran C++ (`app/src/main/cpp/native-lib.cpp`)
- `writeBuffer`: `write()` langsung dari buffer direct milik `Image` ke file descriptor MediaStore — tanpa menyalin JPEG ke `ByteArray`.
- `analyzeLuma`: analisis bidang Y (stream YUV 640×480-an, tiap frame ke-3) dengan NEON di arm64; fallback skalar.

## Thread
`cam2-camera` (semua state Camera2), `cam2-save` (I/O JPEG), `cam2-analysis` (C++ luma). UI thread hanya menerima `StateFlow`; debug diperbarui 4×/detik.

## Build di GitHub Actions
Push repo ini ke GitHub, workflow `.github/workflows/android.yml` otomatis jalan (atau tab **Actions → Android CI → Run workflow**).
APK debug & release ada di **Artifacts → cam2-apk**. Tag `v*` (mis. `v0.1.0`) juga membuat GitHub Release berisi APK.
Gradle dipasang oleh workflow (8.9), jadi `gradle-wrapper.jar` tidak wajib. Untuk build lokal: `gradle assembleDebug` (atau `gradle wrapper` dulu bila ingin `./gradlew`).

APK release di-sign dengan debug key agar bisa langsung dipasang untuk uji performa; ganti dengan keystore sendiri sebelum dirilis.

## Catatan
- ABI: `arm64-v8a` dan `x86_64` (emulator). Tambahkan `armeabi-v7a` di `app/build.gradle.kts` bila perlu (jalur NEON hanya aktif di arm64).
- Pratinjau depan dicerminkan di layar; file JPEG tidak dicerminkan.
- Belum ada: RAW/DNG, HDR/ZSL, multi-kamera/lensa fisik, mode video.
