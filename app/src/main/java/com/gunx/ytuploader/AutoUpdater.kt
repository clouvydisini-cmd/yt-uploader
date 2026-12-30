package com.gunx.ytuploader

import android.app.Activity
import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.SigningInfo
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import java.security.MessageDigest
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

object AutoUpdater {

    private const val RELEASES =
        "https://api.github.com/repos/clouvydisini-cmd/yt-uploader/releases?per_page=100"
    private const val PREF_SEEN = "seen_release"
    private const val PREF_PENDING_APK = "pending_update_apk"
    private const val PREF_PENDING_TAG = "pending_update_tag"

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private data class ReleaseInfo(
        val tag: String,
        val name: String,
        val apkUrl: String,
        val buildNumber: Int?
    )

    /**
     * Cek rilis terbaru yang PUNYA asset APK (rilis log-* diabaikan).
     * Bandingkan nomor build dengan versi terpasang. Bila ada update, unduh APK
     * di dalam app lalu buka installer Android (tanpa buka browser).
     */
    suspend fun check(activity: Activity, manual: Boolean = false) {
        val info = withContext(Dispatchers.IO) {
            runCatching { fetchLatestWithApk() }.getOrNull()
        }
        val prefs = activity.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        if (info == null) {
            if (manual) {
                activity.runOnUiThread {
                    Toast.makeText(activity, "Gagal cek update. Coba lagi.", Toast.LENGTH_SHORT).show()
                }
            }
            return
        }

        val currentCode = currentVersionCode(activity)
        val currentName = currentVersionName(activity)
        val isNewer = info.buildNumber?.let { it > currentCode }
            ?: (info.tag != prefs.getString(PREF_SEEN, "").orEmpty())
        if (!isNewer) {
            prefs.edit().putString(PREF_SEEN, info.tag).apply()
            if (manual) {
                activity.runOnUiThread {
                    Toast.makeText(activity, "Sudah versi terbaru ($currentName)", Toast.LENGTH_SHORT).show()
                }
            }
            return
        }
        if (!manual && prefs.getString(PREF_SEEN, "").orEmpty() == info.tag) return

        activity.runOnUiThread {
            if (activity.isFinishing || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1 && activity.isDestroyed)) return@runOnUiThread
            AlertDialog.Builder(activity)
                .setTitle("Update tersedia")
                .setMessage(
                    "Versi baru: ${info.tag} (${info.name})\n" +
                        "Terpasang: $currentName\n\n" +
                        "APK diunduh di dalam app lalu installer Android terbuka. Data app tetap aman."
                )
                .setPositiveButton("Unduh & Pasang") { _, _ ->
                    lifecycleScopeLaunch(activity) { downloadAndInstall(activity, info.apkUrl, info.tag) }
                }
                .setNegativeButton("Nanti") { _, _ ->
                    prefs.edit().putString(PREF_SEEN, info.tag).apply()
                }
                .show()
        }
    }

    private fun fetchLatestWithApk(): ReleaseInfo? {
        val req = Request.Builder()
            .url(RELEASES)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "YTUploader")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val text = resp.body?.string().orEmpty()
            if (!text.trimStart().startsWith("[")) return null
            val arr = JSONArray(text)
            var best: ReleaseInfo? = null
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                if (r.optBoolean("draft", false)) continue
                val tag = r.optString("tag_name")
                if (tag.startsWith("log-", ignoreCase = true)) continue
                val assets = r.optJSONArray("assets") ?: continue
                var apkUrl = ""
                for (j in 0 until assets.length()) {
                    val a = assets.optJSONObject(j) ?: continue
                    val assetName = a.optString("name")
                    if (assetName.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = a.optString("browser_download_url")
                        break
                    }
                }
                if (apkUrl.isBlank()) continue
                val num = Regex("(\\d+)\\s*$").find(tag)?.groupValues?.get(1)?.toIntOrNull()
                val candidate = ReleaseInfo(tag, r.optString("name"), apkUrl, num)
                val current = best
                if (current == null) {
                    best = candidate
                } else if (num != null && (current.buildNumber == null || num > current.buildNumber)) {
                    best = candidate
                }
            }
            return best
        }
    }

    private fun currentVersionCode(activity: Activity): Int = try {
        val pi = activity.packageManager.getPackageInfo(activity.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pi.longVersionCode.toInt()
        else @Suppress("DEPRECATION") pi.versionCode
    } catch (_: Exception) {
        0
    }

    private fun currentVersionName(activity: Activity): String = try {
        activity.packageManager.getPackageInfo(activity.packageName, 0).versionName.orEmpty()
    } catch (_: Exception) {
        ""
    }

    private fun lifecycleScopeLaunch(activity: Activity, block: suspend () -> Unit) {
        (activity as? androidx.appcompat.app.AppCompatActivity)?.lifecycleScope?.launch {
            block()
        }
    }

    private suspend fun downloadAndInstall(activity: Activity, url: String, tag: String) {
        val progressDialog = ProgressDialog(activity).apply {
            setTitle("Mengunduh update")
            setMessage("0%")
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL)
            isIndeterminate = false
            max = 100
            setCancelable(false)
            show()
        }

        val file = try {
            withContext(Dispatchers.IO) {
                val baseDir = activity.externalCacheDir ?: activity.cacheDir
                val dir = File(baseDir, "updates")
                if (!dir.exists()) dir.mkdirs()
                val outFile = File(dir, "yt-uploader-update.apk")
                if (outFile.exists()) outFile.delete()
                val req = Request.Builder().url(url).header("User-Agent", "YTUploader").build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw Exception("HTTP ${resp.code}")
                    val body = resp.body ?: throw Exception("Respons kosong")
                    val total = body.contentLength()
                    var written = 0L
                    body.byteStream().use { input ->
                        FileOutputStream(outFile).use { out ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            var last = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n == -1) break
                                out.write(buf, 0, n)
                                out.flush()
                                done += n
                                if (total > 0 && done - last > 64 * 1024) {
                                    last = done
                                    val pct = (done * 100 / total).toInt()
                                    activity.runOnUiThread {
                                        progressDialog.progress = pct
                                        progressDialog.setMessage("$pct%")
                                    }
                                }
                            }
                            out.flush()
                            out.fd.sync()
                            written = done
                        }
                    }
                    if (total > 0 && written != total) {
                        outFile.delete()
                        throw Exception("Unduhan tidak lengkap ($written/$total byte)")
                    }
                }
                outFile
            }
        } catch (e: Exception) {
            AppLog.log("UPDATE", "Gagal unduh: ${e.javaClass.simpleName}: ${e.message.orEmpty()}")
            activity.runOnUiThread {
                progressDialog.dismiss()
                Toast.makeText(activity, "Gagal unduh update: ${e.message.orEmpty()}", Toast.LENGTH_LONG).show()
            }
            return
        }

        AppLog.log("UPDATE", "Unduh selesai: ${file.length()} byte, path=${file.absolutePath}")
        activity.runOnUiThread {
            progressDialog.dismiss()
            val blocked = archiveProblem(activity, file)
            if (blocked != null) {
                AppLog.log("UPDATE", "Diblokir: $blocked")
                file.delete()
                AlertDialog.Builder(activity)
                    .setTitle("Update tidak bisa dipasang")
                    .setMessage(blocked)
                    .setPositiveButton("Tutup", null)
                    .show()
                return@runOnUiThread
            }
            installApk(activity, file, tag)
        }
    }

    /**
     * Cek file APK sebelum dibuka installer. Mengembalikan pesan masalah,
     * atau null jika APK valid dan tanda tangannya sama dengan app terpasang.
     */
    private fun archiveProblem(activity: Activity, file: File): String? {
        val pm = activity.packageManager
        val archive = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNATURES)
            }
        } catch (_: Exception) {
            null
        }
        // Jika parser Android gagal membaca APK (false positive pada beberapa perangkat),
        // jangan blokir; biarkan installer yang memvalidasi.
        if (archive == null) return null
        if (archive.packageName != activity.packageName) {
            return "File APK bukan untuk aplikasi ini."
        }
        val archiveDigest = archiveCertDigest(pm, archive) ?: return null
        val installed = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(activity.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(activity.packageName, PackageManager.GET_SIGNATURES)
            }
        } catch (_: Exception) {
            return null
        }
        val installedDigest = installedCertDigest(pm, installed) ?: return null
        if (archiveDigest != installedDigest) {
            return "Tanda tangan APK berbeda dengan aplikasi yang terpasang. " +
                "Uninstall aplikasi lama dulu, lalu pasang APK ini lagi."
        }
        return null
    }

    private fun archiveCertDigest(pm: PackageManager, archive: android.content.pm.PackageInfo): String? {
        val certs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val si: SigningInfo? = archive.signingInfo
            if (si == null) null else if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
        } else {
            @Suppress("DEPRECATION")
            archive.signatures
        }
        val first = certs?.firstOrNull() ?: return null
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(first.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun installedCertDigest(pm: PackageManager, info: android.content.pm.PackageInfo): String? {
        val certs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val si: SigningInfo? = info.signingInfo
            if (si == null) null else if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }
        val first = certs?.firstOrNull() ?: return null
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(first.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun installApk(activity: Activity, file: File, tag: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            activity.getSharedPreferences("prefs", Context.MODE_PRIVATE).edit()
                .putString(PREF_PENDING_APK, file.absolutePath)
                .putString(PREF_PENDING_TAG, tag)
                .apply()
            Toast.makeText(
                activity,
                "Izinkan install aplikasi dari sumber ini, lalu kembali ke app. Install berlanjut otomatis.",
                Toast.LENGTH_LONG
            ).show()
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}")
                )
                activity.startActivity(intent)
            } catch (_: Exception) {
                Toast.makeText(activity, "Buka Pengaturan > Izinkan install unknown apps untuk app ini", Toast.LENGTH_LONG).show()
            }
            return
        }
        launchInstaller(activity, file, tag)
    }

    private fun launchInstaller(activity: Activity, file: File, tag: String) {
        try {
            val uri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.fileprovider",
                file
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = ClipData.newRawUri("apk", uri)
            }
            activity.startActivity(intent)
            activity.getSharedPreferences("prefs", Context.MODE_PRIVATE).edit()
                .remove(PREF_PENDING_APK)
                .remove(PREF_PENDING_TAG)
                .putString(PREF_SEEN, tag)
                .apply()
        } catch (e: Exception) {
            Toast.makeText(activity, "Gagal membuka installer: ${e.message.orEmpty()}", Toast.LENGTH_LONG).show()
        }
    }

    /** Lanjutkan install bila izin sumber tidak dikenal baru diberikan (panggil di onResume). */
    fun resumePendingInstall(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) return
        val prefs = activity.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val path = prefs.getString(PREF_PENDING_APK, "").orEmpty()
        if (path.isEmpty()) return
        val file = File(path)
        if (!file.exists()) {
            prefs.edit().remove(PREF_PENDING_APK).remove(PREF_PENDING_TAG).apply()
            return
        }
        val tag = prefs.getString(PREF_PENDING_TAG, "").orEmpty()
        launchInstaller(activity, file, tag)
    }
}
