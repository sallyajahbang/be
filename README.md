# TgClient (Android, Java + C++ NDK + TDLib)

## Setup pertama kali

1. Tambahkan submodule TDLib (sekali saja, lalu commit). File `.gitmodules`
   harus ikut ter-commit, karena workflow mengecek file itu:

   ```bash
   git submodule add https://github.com/tdlib/td.git third_party/tdlib
   git commit -m "Tambah submodule TDLib"
   ```

   Aplikasi memakai `topic_id` (`messageTopicForum`) untuk topik forum. Workflow akan
   berhenti dengan pesan jelas kalau submodule TDLib tidak punya tipe ini. Kalau itu
   terjadi, update submodule ke commit yang lebih baru.

2. Di GitHub: Settings > Secrets and variables > Actions, tambahkan:
   - `TG_API_ID` (angka dari my.telegram.org)
   - `TG_API_HASH` (string dari my.telegram.org)

3. Push ke `main` atau jalankan workflow manual lewat tab Actions.
   Build TDLib dan OpenSSL pertama kali bisa memakan 30 sampai 90 menit.
   Hasilnya di-cache, jadi build berikutnya jauh lebih cepat.

4. APK ada di artifact `app-debug` pada run workflow.

## Build lokal (opsional)

Build lokal butuh `libtdjson.so` di `app/src/main/jniLibs/arm64-v8a/`,
serta header dan OpenSSL seperti di workflow. Cara termudah adalah
menjalankan workflow saja.

Untuk mengisi kredensial saat build lokal:

```bash
export TG_API_ID=123456
export TG_API_HASH=abcdef...
gradle assembleDebug
```

Jangan commit api_hash ke repo.
