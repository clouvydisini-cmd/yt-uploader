# YT Uploader (Android, Kotlin)

Aplikasi Android untuk mengelola alur katalog DLC (MineID API), pengunduhan source video YouTube melalui **Vid Kraken API v2**, upload file paket ke MediaFire + shortlink Safelinku, dan penjadwalan upload ke YouTube.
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

### 2. Vid Kraken Video Downloader API v2 (`VidKrakenApi.kt`)
- Default base URL: `https://vidkraken.com/api/v2` (Bearer API key dikonfigurasi di **Pengaturan**).
- Mendukung format resmi Vid Kraken:
  - Video MP4: `2160`, `1440`, `1080`, `720` (default), `480`, `360`
  - Audio: `audio`, `audio-aac`, `audio-mp3`
- Fitur:
  - Normalisasi URL YouTube (`watch`, `youtu.be`, `shorts`, `live`, `m.youtube`, `embed`).
  - Submit job (`POST /download`) dengan `Idempotency-Key` dan retry otomatis untuk error transient (`TOO_MANY_PENDING`, `IDEMPOTENCY_CONFLICT`, `INTERNAL_ERROR`, `UNAVAILABLE`).
  - Polling status (`GET /download/{jobId}`) dengan progress stage, persentase, posisi antrian, dan ETA.
  - Metadata video (`POST /info` & `GET /info/{jobId}`).
  - Cek akun & saldo kuota (`GET /me`) langsung dari menu **Pengaturan**.
  - Unduhan video YouTube langsung dari tombol **Unduh Video YouTube (Vid Kraken)** di tab **Addon**.

### 3. MediaFire & Safelinku
- **MediaFire Core API** (`MediaFireApi.kt`): upload file paket non-DRM langsung dari HP (password diminta saat upload dan tidak disimpan).
- **Safelinku REST API** (`SafelinkuApi.kt`): `POST https://safelinku.com/api/v1/links` dengan header `Authorization: Bearer <token>`.

## Konfigurasi di Aplikasi (Menu Pengaturan)

1. **Login Google (YouTube)**: daftar package `com.gunx.ytuploader` dan SHA-1 debug di Google Cloud Console (aktifkan YouTube Data API v3).
2. **Vid Kraken Video Downloader**: isi API key dari dashboard Vid Kraken, pilih format default (mis. `720` atau `1080`), lalu tekan **Cek Akun & Kuota Vid Kraken** untuk verifikasi.
3. **MineID DLC API**: default sudah mengarah ke `https://api.mineid.my.id`. Biarkan URL daftar addon custom kosong agar langsung mengambil `/catalog` + `/detail/{id}`.
4. **MediaFire** & **Safelinku** (opsional): untuk upload file paket langsung dan pembuatan shortlink di deskripsi.

## Jadwal dan Batas Upload

- Batas 6 upload per hari (kuota default YouTube Data API 10.000 unit/hari; 1 upload = 1.600 unit).
- Jam slot (WIB): `15:30`, `17:00`, `18:30`, `19:30`, `20:30`, `21:30`.
- Token OAuth dikelola terpusat oleh `TokenManager.kt` (refresh otomatis dijalankan di background thread `Dispatchers.IO`).

## Struktur File Utama

- `app/src/main/java/com/gunx/ytuploader/MineIdClient.kt` — client Kotlin MineID DLC API (`/catalog`, `/search`, `/detail/{id}`, `/direct/{id}`, `/creators`, format helpers)
- `app/src/main/java/com/gunx/ytuploader/VidKrakenApi.kt` — client Kotlin Vid Kraken API v2 (`/download`, `/info`, `/me`)
- `app/src/main/java/com/gunx/ytuploader/MediaFireBridge.kt` — penghubung katalog MineID/custom list ke downloader Vid Kraken / direct URL
- `app/src/main/java/com/gunx/ytuploader/AddonActivity.kt` — tab Addon dengan pencarian, filter kategori, dan dialog unduh video Vid Kraken
- `app/src/main/java/com/gunx/ytuploader/SettingsActivity.kt` — pengaturan Google OAuth, MediaFire, Safelinku, MineID API, dan Vid Kraken API v2
- `app/src/main/java/com/gunx/ytuploader/TokenManager.kt` — manajemen & refresh token OAuth Google terpusat
- `app/src/main/java/com/gunx/ytuploader/MainActivity.kt` — upload manual video/MediaFire/thumbnail
- `app/src/main/java/com/gunx/ytuploader/DashboardActivity.kt` — ringkasan jadwal, antrian, dan tayangan
- `app/src/main/java/com/gunx/ytuploader/UploadWorker.kt` — worker antrian upload terjadwal
- `app/src/main/java/com/gunx/ytuploader/UploadQueue.kt` — penyimpanan antrian & file lokal
- `app/src/main/java/com/gunx/ytuploader/UploadSchedule.kt` — kalkulasi slot jadwal WIB
- `app/src/main/java/com/gunx/ytuploader/MediaFireApi.kt` — MediaFire Core API
- `app/src/main/java/com/gunx/ytuploader/SafelinkuApi.kt` — REST API Safelinku
- `app/src/main/java/com/gunx/ytuploader/Uploader.kt` — resumable upload YouTube & thumbnail
- `app/src/main/java/com/gunx/ytuploader/OAuthCallbackActivity.kt` — callback PKCE OAuth refresh token
