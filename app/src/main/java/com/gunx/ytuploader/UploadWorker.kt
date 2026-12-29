package com.gunx.ytuploader

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

class UploadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    private val prefs: SharedPreferences = AccountPrefs.get(ctx)

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        AppLog.init(ctx)
        val queue = UploadQueue.load(ctx)
        if (queue.isEmpty()) return Result.success()

        if (UploadSchedule.uploadsToday(prefs) >= UploadSchedule.slots.size) {
            notifyStatus(ctx, "Limit upload hari ini habis. Sisa antrian menunggu besok.")
            scheduleNext(ctx)
            return Result.success()
        }

        val item = queue.first()
        val videoFile = File(item.videoPath)
        if (!videoFile.exists()) {
            AppLog.log("UPLOAD", "File video tidak ditemukan: ${item.videoPath}")
            UploadQueue.remove(ctx, item.id)
            notifyStatus(ctx, "File video tidak ditemukan: ${item.title}")
            scheduleNext(ctx)
            return Result.success()
        }

        val token = TokenManager.getStoredToken(ctx)
        if (token == null) {
            AppLog.log("UPLOAD", "Login YouTube diperlukan untuk ${item.title}")
            notifyStatus(ctx, "Login YouTube diperlukan untuk memproses antrian. Buka Pengaturan lalu login ulang.")
            return Result.failure()
        }

        // Jalankan sebagai foreground supaya upload panjang tidak dibatalkan sistem di tengah jalan.
        runCatching { setUploadingForeground(item.title) }

        val tmp = videoFile
        try {
            AppLog.log("UPLOAD", "Proses antrian: ${item.title} (${videoFile.length()} byte)")
            var shortlink: String? = item.addonShortlink
            if (shortlink == null && item.addonLink.isNotBlank()) {
                val apiToken = prefs.getString("safelink_api_token", "").orEmpty()
                if (apiToken.isNotBlank()) {
                    try {
                        shortlink = withContext(Dispatchers.IO) {
                            SafelinkuApi.createShortlink(apiToken, item.addonLink)
                        }
                    } catch (e: Exception) {
                        AppLog.log("SAFELINKU", "Gagal: ${e.javaClass.simpleName}: ${e.message}")
                        notifyStatus(ctx, "Safelinku gagal: ${e.message.orEmpty()} (pakai link MediaFire)")
                    }
                } else {
                    notifyStatus(ctx, "Token Safelinku kosong, pakai link MediaFire langsung")
                }
            }
            // fallback ke link MediaFire langsung jika shortlink tidak ada
            val linkForDesc = shortlink ?: item.addonLink.takeIf { it.isNotBlank() }

            val keyword = item.title.ifBlank { deriveName(item.videoPath) }
            val fullDesc = buildDescription(item.desc, linkForDesc, item.descTemplate, keyword)

            val mime = mimeFor(videoFile.name)
            val videoId = withContext(Dispatchers.IO) {
                Uploader.upload(token, tmp, mime, item.title, fullDesc, item.privacy) { _, _ -> }
            }

            // Thumbnail
            if (item.thumbPath != null) {
                try {
                    val f = File(item.thumbPath)
                    if (f.exists()) {
                        withContext(Dispatchers.IO) {
                            Uploader.uploadThumbnail(token, videoId, f)
                        }
                        notifyStatus(ctx, "Thumbnail terpasang: ${item.title}")
                    }
                } catch (e: Exception) {
                    AppLog.log("THUMB", "Gagal thumbnail ${item.title}: ${e.message}")
                    notifyStatus(ctx, "Thumbnail gagal ${item.title}: ${e.message.orEmpty()}")
                }
            }

            UploadSchedule.recordUpload(prefs)
            UploadHistory.add(ctx, item.title, videoId, shortlink)
            UploadQueue.remove(ctx, item.id)
            UploadQueue.deleteFiles(ctx, item)
            AppLog.log("UPLOAD", "Sukses ${item.title} -> videoId=$videoId")
            notifyStatus(ctx, "Upload selesai: ${item.title}")

            scheduleNext(ctx)
            return Result.success()
        } catch (e: CancellationException) {
            // Jangan dianggap gagal dan jangan retry otomatis: mencegah notifikasi spam dan video ganda.
            AppLog.log("UPLOAD", "Upload dibatalkan sistem: ${item.title}")
            throw e
        } catch (e: Exception) {
            AppLog.log(
                "UPLOAD",
                "Gagal upload ${item.title}: ${e.javaClass.name}: ${e.message}\n${e.stackTraceToString().take(4000)}"
            )
            val httpCode = (e as? Uploader.UploadException)?.httpCode ?: 0
            val permanent = httpCode == 400 || httpCode == 401 || httpCode == 403 || httpCode == 404
            if (permanent) {
                // Error permanen: berhenti retry agar tidak spam dan tidak membuat video ganda di YouTube.
                notifyStatus(
                    ctx,
                    "Gagal upload ${item.title}: ${e.message.orEmpty()}\n" +
                        "Lihat menu Log untuk detail. Item dikeluarkan dari antrian."
                )
                UploadQueue.remove(ctx, item.id)
                UploadQueue.deleteFiles(ctx, item)
                scheduleNext(ctx)
                return Result.failure()
            }
            val reason = if (e is java.net.UnknownHostException || e.cause is java.net.UnknownHostException) {
                "tidak ada koneksi internet / DNS gagal. Antrian dicoba lagi otomatis."
            } else {
                e.message.orEmpty()
            }
            notifyStatus(ctx, "Gagal upload ${item.title}: $reason")
            return Result.retry()
        }
    }

    private suspend fun setUploadingForeground(title: String) {
        val ctx = applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel("fg_upload") == null) {
                nm.createNotificationChannel(
                    NotificationChannel("fg_upload", "Upload berjalan", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
        val notif = NotificationCompat.Builder(ctx, "fg_upload")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("YT Uploader")
            .setContentText("Mengunggah: $title")
            .setOngoing(true)
            .build()
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(9998, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(9998, notif)
        }
        setForeground(info)
    }

    private fun deriveName(path: String): String =
        File(path).name.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9 _-]"), " ").trim()

    private fun buildDescription(desc: String, shortlink: String?, template: String, keyword: String): String {
        val parts = mutableListOf<String>()
        if (desc.isNotBlank()) parts.add(desc.trim())
        if (shortlink != null && shortlink.isNotBlank()) parts.add(shortlink)
        val tmpl = template.trim()
        if (tmpl.isNotBlank()) {
            val line = if (tmpl.contains("{link}")) tmpl.replace("{link}", shortlink ?: "") else tmpl
            if (line.isNotBlank()) parts.add(line)
        }
        val base = parts.joinToString("\n")
        val tags = HashtagGenerator.generate(keyword).joinToString(" ")
        val result = if (tags.isNotBlank()) {
            if (base.isBlank()) tags else base.trimEnd() + "\n" + tags
        } else base
        return result.take(4990)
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

    /** Satu ID notifikasi tetap supaya notifikasi baru mengganti yang lama, tidak menumpuk. */
    private fun notifyStatus(ctx: Context, text: String) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel("upload_queue", "Antrian Upload", NotificationManager.IMPORTANCE_DEFAULT)
            nm.createNotificationChannel(ch)
        }
        val n = NotificationCompat.Builder(ctx, "upload_queue")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("YT Uploader")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_ID_STATUS, n)
    }

    companion object {
        private const val NOTIF_ID_STATUS = 8801

        fun schedule(ctx: Context) {
            val delay = UploadSchedule.nextSlotDelayMillis()
            val req = OneTimeWorkRequestBuilder<UploadWorker>()
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("upload_queue_slot", ExistingWorkPolicy.KEEP, req)
        }
    }
}
