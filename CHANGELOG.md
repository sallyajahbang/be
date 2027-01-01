# SallyOS 0.6

- Tema Material Design 3 gelap: charcoal dengan aksen merah gelap, window dan menu rounded.
- Ikon untuk aplikasi, tombol, menu, sidebar, dan Task Manager.
- Taskbar: hanya ikon aplikasi, di tengah bawah.
- Window: minimize, full screen (tombol, double-click title bar, atau F11), F9 minimize.
  Window baru muncul di tengah; setelah ditutup dibuka lagi di posisi terakhir (sampai reboot).
- Files: sidebar folder umum, ikon folder/file, menu klik kanan, drag-and-drop,
  Ctrl+C / Ctrl+X / Ctrl+V. Rename lewat klik kanan.
- Task Manager: CPU, memori, GPU (ID, resolusi, waktu frame), RAM disk, uptime, daftar aplikasi.
- Perbaikan: Paste tidak lagi bisa mengenai file lain yang memakai slot bekas; stack diperbesar.

## Batasan
- CPU % = waktu yang dipakai UI SallyOS pada satu core.
- Persentase pemakaian GPU tidak tersedia (belum ada driver GPU).
- File disimpan di RAM dan hilang saat restart.
- Animasi dilewati untuk window yang lebih besar dari 800x600.
