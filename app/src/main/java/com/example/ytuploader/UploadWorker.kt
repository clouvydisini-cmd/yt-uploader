package com.example.ytuploader

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

class UploadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    private val prefs: SharedPreferences = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val queue = UploadQueue.load(ctx)
        if (queue.isEmpty()) return Result.success()

        if (UploadSchedule.uploadsToday(prefs) >= UploadSchedule.slots.size) {
            notify(ctx, "Limit upload hari ini habis. Sisa antrian menunggu besok.")
            scheduleNext(ctx)
            return Result.success()
        }

        val item = queue.first()
        val videoFile = File(item.videoPath)
        if (!videoFile.exists()) {
            UploadQueue.remove(ctx, item.id)
            notify(ctx, "File video tidak ditemukan: ${item.title}")
            scheduleNext(ctx)
            return Result.success()
        }

        val token = getStoredToken()
        if (token == null) {
            notify(ctx, "Login YouTube diperlukan untuk memproses antrian.")
            return Result.failure()
        }

        val tmp = videoFile
        try {
            var shortlink: String? = item.addonShortlink
            if (shortlink == null && item.addonLink.isNotBlank()) {
                val apiToken = prefs.getString("safelink_api_token", "").orEmpty()
                if (apiToken.isNotBlank()) {
                    try {
                        shortlink = withContext(Dispatchers.IO) {
                            SafelinkuApi.createShortlink(apiToken, item.addonLink)
                        }
                    } catch (_: Exception) {
                    }
                }
            }

            val keyword = item.title.ifBlank { deriveName(item.videoPath) }
            val fullDesc = buildDescription(item.desc, shortlink, item.descTemplate, keyword)

            val mime = mimeFor(videoFile.name)
            val videoId = withContext(Dispatchers.IO) {
                Uploader.upload(token, tmp, mime, item.title, fullDesc, item.privacy) { _, _ -> }
            }

            // Thumbnail
            if (item.thumbPath != null) {
                try {
                    val f = File(item.thumbPath)
                    if (f.exists()) {
                        val bmp = BitmapFactory.decodeFile(f.absolutePath)
                        if (bmp != null) {
                            val wm = item.watermarkId?.let { id ->
                                WatermarkManager.load(ctx).firstOrNull { it.id == id }
                            }
                            val finalBmp = if (wm != null) WatermarkManager.apply(bmp, wm) else bmp
                            val outFile = WatermarkManager.saveBitmap(ctx, finalBmp, "worker_thumb.png")
                            withContext(Dispatchers.IO) {
                                Uploader.uploadThumbnail(token, videoId, outFile)
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }

            UploadSchedule.recordUpload(prefs)
            UploadHistory.add(ctx, item.title, videoId, shortlink)
            UploadQueue.remove(ctx, item.id)
            UploadQueue.deleteFiles(ctx, item)
            notify(ctx, "Upload selesai: ${item.title}")

            scheduleNext(ctx)
            return Result.success()
        } catch (e: Exception) {
            notify(ctx, "Gagal upload ${item.title}: ${e.message.orEmpty()}")
            return Result.retry()
        }
    }

    private fun getStoredToken(): String? {
        val t = prefs.getString("yt_access_token", "").orEmpty()
        val time = prefs.getLong("yt_token_time", 0L)
        if (t.isNotEmpty() && System.currentTimeMillis() - time < 50L * 60 * 1000) return t
        return null
    }

    private fun deriveName(path: String): String =
        File(path).name.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9 _-]"), " ").trim()

    private fun buildDescription(desc: String, shortlink: String?, template: String, keyword: String): String {
        var base = desc
        if (shortlink != null) {
            val t = template.ifBlank { "Link download: {link}" }
            val line = if (t.contains("{link}")) t.replace("{link}", shortlink) else "$t $shortlink"
            base = if (base.isBlank()) line else base.trimEnd() + "\n\n" + line
        }
        base = HashtagGenerator.fillDescription(base, keyword)
        return base
    }

    private fun mimeFor(name: String): String {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".mov") -> "video/quicktime"
            lower.endsWith(".webm") -> "video/webm"
            lower.endsWith(".mkv") -> "video/x-matroska"
            else -> "video/mp4"
        }
    }

    private fun scheduleNext(ctx: Context) {
        if (UploadQueue.count(ctx) <= 0) return
        if (UploadSchedule.uploadsToday(prefs) >= UploadSchedule.slots.size) return
        val delay = UploadSchedule.nextSlotDelayMillis()
        val req = OneTimeWorkRequestBuilder<UploadWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("upload_queue_slot", ExistingWorkPolicy.KEEP, req)
    }

    private fun notify(ctx: Context, text: String) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel("upload_queue", "Antrian Upload", NotificationManager.IMPORTANCE_DEFAULT)
            nm.createNotificationChannel(ch)
        }
        val n = NotificationCompat.Builder(ctx, "upload_queue")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("YT Uploader")
            .setContentText(text)
            .setAutoCancel(true)
            .build()
        nm.notify(System.currentTimeMillis().toInt(), n)
    }

    companion object {
        fun schedule(ctx: Context) {
            val delay = UploadSchedule.nextSlotDelayMillis()
            val req = OneTimeWorkRequestBuilder<UploadWorker>()
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("upload_queue_slot", ExistingWorkPolicy.KEEP, req)
        }
    }
}
EOF