# YT Uploader (Android, Kotlin)

Aplikasi Android untuk mengelola alur katalog DLC (MineID API), pengunduhan source video YouTube melalui **SnapAny**, upload file paket ke MediaFire + shortlink Safelinku, dan upload ke YouTube.
Login Google memakai Google Identity Services (`AuthorizationClient`). Tidak ada API key atau client secret yang di-hardcode di dalam kode.

## Build APK lewat GitHub Actions

- Workflow ada di `.github/workflows/build.yml`.
- Setiap push ke branch `main` (atau tombol **Run workflow**) menjalankan `gradle assembleDebug` dengan JDK 17 dan Gradle 8.7.
- Hasil APK debug diunggah sebagai artifact **yt-uploader-debug** dan dilampirkan ke **Releases** dengan tag `build-<nomor run>`.
- Kalau build gagal, `build.log` dilampirkan ke Release dengan tag `log-<nomor run>`.

## Integrasi Utama

### 1. MineID DLC API (`MineIdClient.kt`)
- Default base URL: `https://api.mineid.my.id` (bisa diubah di **Pengaturan**).
- Memakai endpoint asli `/catalog` (atau `/search`) lalu `/detail/{id}` secara paralel untuk mengambil metadata lengkap: `videoUrl`, `description`, `titleMap`, `descriptionMap`, `downloadVariants` (`{id, label, count}`), `packType`, `category`, `price`, `fileSizeBytes`, `minMinecraftVersion`/`maxMinecraftVersion`, `panorama`, dan `thumbnail`.
- Mendukung filter kategori: **Addon**, **Texture/Resource Pack**, **World**, dan **Mashup**.
- Menyediakan helper `formatPrice`, `formatSize`, `formatMinecraftVersion`, `getImageUrl`, `getDirectSpec`, dan `listCreators`.
- URL daftar JSON custom tetap didukung jika kolom **URL daftar addon custom** diisi di Pengaturan.
- *Catatan*: Aplikasi tidak menyertakan dekripsi DRM arsip Marketplace terenkripsi maupun modifikasi flag lisensi berbayar (`paid` -> `free`).

### 2. SnapAny Downloader (`SnapAnyApi.kt`)
- Downloader YouTube tanpa API key pengguna (base `https://api.snapany.com`).
- Mendukung video MP4 (`2160`, `1440`, `1080`, `720`, `480`, `360`) dan audio.
- Unduhan memakai proxy dulu lalu URL langsung, dengan retry header, fallback kualitas, dan ekstraksi ulang bila link ditolak (HTTP 403).
- Format default diatur di **Pengaturan**; video hasil unduh langsung masuk antrian upload.

### 3. MediaFire & Safelinku
- **MediaFire Core API** (`MediaFireApi.kt`): upload file paket non-DRM langsung dari HP (password diminta saat upload dan tidak disimpan).
- **Safelinku REST API** (`SafelinkuApi.kt`): `POST https://safelinku.com/api/v1/links` dengan header `Authorization: Bearer <token>`.

## Konfigurasi di Aplikasi (Menu Pengaturan)

1. **Login Google (YouTube)**: daftar package `com.gunx.ytuploader` dan SHA-1 debug di Google Cloud Console (aktifkan YouTube Data API v3).
2. **SnapAny Downloader**: pilih format default video (mis. `720` atau `1080`). Tidak perlu API key.
3. **MineID DLC API**: default sudah mengarah ke `https://api.mineid.my.id`. Biarkan URL daftar addon custom kosong agar langsung mengambil `/catalog` + `/detail/{id}`.
4. **MediaFire** & **Safelinku** (opsional): untuk upload file paket langsung dan pembuatan shortlink di deskripsi.

## Upload

- Upload langsung diproses antrian tanpa jadwal slot.
- Visibilitas video: **Public**.
- Deskripsi otomatis memuat baris `Link Download : <link>` bila item punya link paket.
- Template judul utama dipakai otomatis saat upload addon (`{nama_addon}` diganti nama addon).

## Struktur File Utama

- `app/src/main/java/com/gunx/ytuploader/MineIdClient.kt` — client Kotlin MineID DLC API (`/catalog`, `/search`, `/detail/{id}`, `/direct/{id}`, `/creators`, format helpers)
- `app/src/main/java/com/gunx/ytuploader/SnapAnyApi.kt` — downloader YouTube SnapAny
- `app/src/main/java/com/gunx/ytuploader/MediaFireBridge.kt` — penghubung katalog MineID/custom list ke downloader SnapAny / direct URL
- `app/src/main/java/com/gunx/ytuploader/AddonActivity.kt` — tab Addon dengan pencarian, filter kategori, dan dialog unduh video SnapAny
- `app/src/main/java/com/gunx/ytuploader/SettingsActivity.kt` — pengaturan Google OAuth, MediaFire, Safelinku, MineID API, dan format SnapAny
- `app/src/main/java/com/gunx/ytuploader/TitleTemplateActivity.kt` — pengelola template judul
- `app/src/main/java/com/gunx/ytuploader/TemplateHubActivity.kt` — pusat template watermark, judul, dan deskripsi
- `app/src/main/java/com/gunx/ytuploader/TokenManager.kt` — manajemen & refresh token OAuth Google terpusat
- `app/src/main/java/com/gunx/ytuploader/DashboardActivity.kt` — ringkasan upload, antrian, dan tayangan
- `app/src/main/java/com/gunx/ytuploader/UploadWorker.kt` — worker antrian upload
- `app/src/main/java/com/gunx/ytuploader/UploadQueue.kt` — penyimpanan antrian & file lokal
