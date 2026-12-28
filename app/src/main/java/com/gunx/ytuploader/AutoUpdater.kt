package com.gunx.ytuploader

import android.app.Activity
import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

object AutoUpdater {

    private const val API = "https://api.github.com/repos/clouvydisini-cmd/yt-uploader/releases/latest"
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    suspend fun check(activity: Activity) {
        val info = withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url(API).header("Accept", "application/json").build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val text = resp.body?.string().orEmpty()
                    val json = JSONObject(text)
                    val tag = json.optString("tag_name")
                    val name = json.optString("name")
                    // cari asset apk
                    val assets = json.optJSONArray("assets")
                    var apkUrl = ""
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val a = assets.getJSONObject(i)
                            val aName = a.optString("name")
                            if (aName.endsWith(".apk", ignoreCase = true)) {
                                apkUrl = a.optString("browser_download_url")
                                break
                            }
                        }
                    }
                    if (apkUrl.isBlank()) {
                        // fallback ke halaman rilis
                        apkUrl = json.optString("html_url")
                    }
                    Triple(tag, apkUrl, name)
                }
            } catch (_: Exception) {
                null
            }
        } ?: return

        val (tag, url, name) = info
        if (tag.isBlank()) return
        val prefs = activity.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val seen = prefs.getString("seen_release", "").orEmpty()
        if (tag == seen) return

        activity.runOnUiThread {
            AlertDialog.Builder(activity)
                .setTitle("Update tersedia")
                .setMessage("Versi baru: $tag\n$name")
                .setPositiveButton("Unduh & Pasang") { _, _ ->
                    prefs.edit().putString("seen_release", tag).apply()
                    lifecycleScopeLaunch(activity) { downloadAndInstall(activity, url) }
                }
                .setNegativeButton("Nanti") { _, _ ->
                    prefs.edit().putString("seen_release", tag).apply()
                }
                .show()
        }
    }

    private fun lifecycleScopeLaunch(activity: Activity, block: suspend () -> Unit) {
        (activity as? androidx.appcompat.app.AppCompatActivity)?.lifecycleScope?.launch {
            block()
        }
    }

    private suspend fun downloadAndInstall(activity: Activity, url: String) {
        // jika url bukan apk langsung, buka browser
        if (!url.endsWith(".apk", ignoreCase = true)) {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            activity.startActivity(i)
            return
        }

        val progressDialog = ProgressDialog(activity).apply {
            setTitle("Mengunduh update")
            setMessage("Mohon tunggu...")
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL)
            isIndeterminate = false
            max = 100
            setCancelable(false)
            show()
        }

        val file = withContext(Dispatchers.IO) {
            val dir = File(activity.cacheDir, "updates")
            if (!dir.exists()) dir.mkdirs()
            val outFile = File(dir, "yt-uploader-update.apk")
            if (outFile.exists()) outFile.delete()
            val req = Request.Builder().url(url).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw Exception("HTTP ${resp.code}")
                val body = resp.body ?: throw Exception("Respons kosong")
                val total = body.contentLength()
                body.byteStream().use { input ->
                    FileOutputStream(outFile).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        var last = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n == -1) break
                            out.write(buf, 0, n)
                            done += n
                            if (total > 0 && done - last > 64 * 1024) {
                                last = done
                                val pct = (done * 100 / total).toInt()
                                activity.runOnUiThread { progressDialog.progress = pct }
                            }
                        }
                    }
                }
            }
            outFile
        }

        activity.runOnUiThread { progressDialog.dismiss() }

        // install
        installApk(activity, file)
    }

    private fun installApk(activity: Activity, file: File) {
        // cek izin install
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!activity.packageManager.canRequestPackageInstalls()) {
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                    .setData(Uri.parse("package:${activity.packageName}"))
                activity.startActivity(intent)
                // coba lagi setelah user izin? notifikasi
                return
            }
        }

        val uri = FileProvider.getUriForFile(
            activity,
            "${activity.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(intent)
    }
}
}