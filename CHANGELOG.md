# SallyOS 0.11

- Eksperimental: tes overlay video Ivy Bridge (Settings, Display, Video). Animasi
  YUV 320x180 diperbesar oleh hardware layar selama 10 detik.
- Belum ada decode video maupun 3D. Belum diuji di hardware asli.

# SallyOS 0.10

- Perbaikan: hang saat pindah ke mode balanced/saver.
- Taskbar gaya Windows 11 dengan tombol Start, jam, dan tanggal.
- Multicore (maksimal 8 thread): core tambahan membantu menyalin layar.
- Aplikasi Settings (F4): Display, Power, Processor, About.

# SallyOS 0.9

- Mode daya: `power max|balanced|saver` (frekuensi CPU dan GPU, suhu).
- CPU tidur (HLT) saat tidak ada yang digambar.
- Salin layar memakai SSE2.
- Eksperimental: `gpu on` memakai blitter Ivy Bridge untuk salin layar (2D).

## Batasan
- Belum ada akselerasi 3D atau decode video.
- Hanya satu core CPU yang dipakai.
- Kontrol daya dan blitter belum diuji di hardware asli.

# SallyOS 0.8

- Blur dan shadow dihapus; window, taskbar, dan menu sekarang solid.
- Driver display Intel HD Graphics (Ivy Bridge, misalnya ASUS X200CA): resolusi native
  dan vsync lewat page flipping dua buffer.
- Task Manager menampilkan status vsync, atau alasan kalau tidak aktif.

## Batasan
- Driver hanya untuk tampilan: tidak ada akselerasi 3D atau video.
- Tanpa driver Intel (atau mode "safe video"), vsync tidak aktif.
- Layar sentuh belum didukung.

# SallyOS 0.7

- Warna baru bernuansa laut ala Sameko Saba: biru, cyan, dan aksen pirang.
- Wallpaper gradient abstrak.
- Blur (frosted glass) di window, taskbar, dan menu. Outline window dihilangkan.
- Boot langsung ke desktop kosong.
- Animasi full screen / restore; isi window ikut menyesuaikan selama animasi.
- Window bisa di-resize dari sisi dan sudutnya. Terminal, Files, dan Task Manager adaptif.
- Files, multi select: klik, Ctrl+klik, Shift+klik, kotak seleksi, Ctrl+A, Shift+panah;
  drag-and-drop, cut, copy, paste, dan delete untuk banyak item.
- Perbaikan: Paste tidak lagi menimpa file bernama panjang (32 karakter).

## Batasan
- CPU % = waktu yang dipakai UI SallyOS pada satu core.
- Persentase pemakaian GPU tidak tersedia (belum ada driver GPU).
- File disimpan di RAM dan hilang saat restart.
- Keyboard dan mouse hanya PS/2.

# SallyOS 0.6
Tema Material Design 3 gelap, ikon, taskbar tengah, minimize/full screen, Files, Task Manager.
