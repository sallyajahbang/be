# WA Client (Android)

Engine Baileys (`@itsliaaa/baileys`, diambil dari GitHub) dibundel jadi `main.js`
dan dijalankan di dalam APK lewat nodejs-mobile. UI: Kotlin + Jetpack Compose.

## Build
Push ke `main`, lalu ambil APK dari tab Actions > run terakhir > Artifacts.

## Hal yang perlu diverifikasi
1. URL nodejs-mobile di `.github/workflows/build.yml` (nama asset dan versi).
2. Nama class Java di `NodeEngine.kt` (`com.janeasystems.nodejs.NodeJS`) sesuai release yang dipakai.
3. `@itsliaaa/baileys` v7 kemungkinan butuh Node >= 20; nodejs-mobile v18 bisa tidak kompatibel.
   Pilih release nodejs-mobile yang berbasis Node 20 atau lebih baru jika tersedia.

## Catatan
- Session disimpan di `filesDir/auth`. Uninstall app = login hilang.
- Pakai nomor cadangan. Automasi WhatsApp tidak resmi berisiko kena banned.
