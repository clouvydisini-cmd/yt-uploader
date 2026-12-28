# YT Uploader (Android, Kotlin)

Aplikasi HP Android untuk: tempel link video langsung -> unduh -> upload ke YouTube.
Login Google memakai Google Identity Services (`AuthorizationClient`). Tidak perlu backend dan tidak ada client secret di aplikasi.

## Build APK lewat GitHub Actions

- Workflow ada di `.github/workflows/build.yml`.
- Setiap push ke branch `main` (atau tombol **Run workflow**) menjalankan `gradle assembleDebug` dengan JDK 17 dan Gradle 8.7.
- Hasil APK debug diunggah sebagai artifact **yt-uploader-debug** dan dilampirkan ke **Releases** dengan tag `build-<nomor run>`.
- Kalau build gagal, `build.log` dilampirkan ke Release dengan tag `log-<nomor run>`.
- APK debug bisa langsung diunduh dari halaman Releases repo.

## Yang perlu disiapkan

1. **Google Cloud Console**
   - Buat project (atau pakai yang ada).
   - Aktifkan **YouTube Data API v3**.
   - Buka **Google Auth Platform -> Branding / OAuth consent screen**: isi nama app, email, dan tambahkan scope `.../auth/youtube.upload`.
   - Tambahkan akun Google kamu sebagai **Test user** (kalau app masih mode Testing).
   - Buka **Clients -> Create client -> Android**:
     - Package name: `com.example.ytuploader`
     - SHA-1: jalankan `./gradlew signingReport` di Android Studio, salin SHA-1 dari varian debug (atau dari APK yang dibuild GitHub Actions).
   - Tidak perlu menaruh client ID di kode. Kecocokan dicek dari package + SHA-1.

2. **Akun MediaFire** (untuk upload file dari HP)
   - Isi email dan password akun MediaFire di bagian **MediaFire**.
   - Password tidak disimpan di HP. Email dan App ID disimpan.
   - App ID default `42511`.

## Cara pakai

### Upload file ke MediaFire
1. Isi email dan password MediaFire, lalu tekan **Pilih File**.
2. Pilih file yang mau diunggah, lalu tekan **Upload ke MediaFire**.
3. Aplikasi memakai MediaFire Core API (upload resumable untuk file besar) dan menampilkan link file MediaFire.
4. Link otomatis diisi ke kolom **Link download asli**.
5. Kalau **Token API Safelinku** sudah diisi, aplikasi langsung membuat shortlink Safelinku dari link MediaFire dan menampilkannya.

### Upload ke YouTube
1. Tempel link file video langsung (misal `https://situs.com/video.mp4`). Link halaman MediaFire juga bisa: aplikasi membaca halaman itu dulu untuk mengambil link unduhan langsung.
2. Isi judul, deskripsi, privasi (`unlisted` / `private` / `public`).
3. Kalau mau membuat shortlink Safelinku: centang **Buat shortlink Safelinku dan taruh di deskripsi**, tempel token API, lalu isi link download asli yang mau diperpendek. Atur teks link; `{link}` diganti shortlink.
4. Tekan **Upload ke YouTube**.
5. Saat pertama kali, Google minta izin upload. Setelah itu izin dipakai ulang.
6. Jika selesai, link video dan shortlink Safelinku tampil di layar.

## Safelinku (REST API shortlink)

- Aplikasi memakai REST API Safelinku: `POST https://safelinku.com/api/v1/links` dengan header `Authorization: Bearer <token>`.
- Tempel token API di kolom **Token API Safelinku**. Token disimpan di SharedPreferences HP dan tidak ditulis di kode.
- API yang tersedia hanya untuk membuat shortlink. API ini tidak mengupload file. Karena itu file diunggah dulu ke MediaFire dari aplikasi, lalu link MediaFire diperpendek.
- Respons sukses dianggap link dari field `url`, `short_url`, `shortUrl`, `shortlink`, `link`, atau `result`.

## Jadwal dan batas upload

- Batas 6 upload per hari (kuota default YouTube Data API 10.000 unit/hari; 1 upload = 1.600 unit).
- Jam yang disarankan (WIB): 15:30, 17:00, 18:30, 19:30, 20:30, 21:30. Jam ini dipilih karena setelah sekolah dan malam hari biasanya pencarian addon Minecraft ramai.
- Batas dihitung di HP. Upload tetap manual: aplikasi harus terbuka dan izin YouTube masih berlaku.
- Tanpa server, upload otomatis saat HP mati atau aplikasi ditutup tidak bisa dijamin.

## Batasan penting

- Hanya link file video langsung (mp4/mov/webm), atau link halaman MediaFire. Link halaman lain atau link YouTube tidak didukung.
- Aplikasi tidak mengunduh video dari YouTube dan tidak mengambil addon berbayar dari Toolcoin/PlayFab.
- Upload berjalan selama aplikasi terbuka di layar. Belum ada upload latar belakang.
- Kuota YouTube Data API default 10.000 unit per hari. Satu upload = 1.600 unit, jadi sekitar 6 upload per hari. Bisa minta tambah kuota di Cloud Console.
- Project API yang belum lolos audit YouTube hanya bisa upload video **private**. Video bisa jadi terkunci private walau kamu pilih public. Ajukan audit di Cloud Console untuk membuka upload public.
- Token akses berlaku sekitar 1 jam. Kalau upload gagal karena izin kedaluwarsa, tekan Upload lagi.
- Hanya upload video milikmu sendiri atau yang kamu punya hak untuk mengunggahnya.

## File utama

- `app/src/main/java/com/example/ytuploader/MainActivity.kt` — layar, login Google, alur upload, alur MediaFire
- `app/src/main/java/com/example/ytuploader/Uploader.kt` — unduh link + resumable upload YouTube
- `app/src/main/java/com/example/ytuploader/MediaFireApi.kt` — MediaFire Core API (upload file) + pembaca link unduhan langsung MediaFire
- `app/src/main/java/com/example/ytuploader/SafelinkuApi.kt` — REST API Safelinku (buat shortlink)
- `app/src/main/java/com/example/ytuploader/UploadSchedule.kt` — jadwal jam ramai + batas 6 upload/hari
- `app/src/main/res/layout/activity_main.xml` — tampilan
- `.github/workflows/build.yml` — build APK otomatis di GitHub Actions
