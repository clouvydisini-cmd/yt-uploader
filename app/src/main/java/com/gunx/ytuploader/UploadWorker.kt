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

class UploadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    private val prefs: SharedPreferences = AccountPrefs.get(ctx)

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        AppLog.init(ctx)
        val queue = UploadQueue.active(ctx)
        if (queue.isEmpty()) return Result.success()

        val item = queue.first()
        val videoFile = File(item.videoPath)
        ProcessStore.ensureForQueueItem(ctx, item)
        if (!videoFile.exists()) {
            AppLog.log("UPLOAD", "File video tidak ditemukan: ${item.videoPath}")
            ProcessStore.failRunningStep(ctx, item.id, "File video tidak ditemukan")
            UploadQueue.remove(ctx, item.id)
            notifyStatus(ctx, "File video tidak ditemukan: ${item.title}")
            scheduleNext(ctx)
            return Result.success()
        }

        val token = TokenManager.getStoredToken(ctx)
        if (token == null) {
            AppLog.log("UPLOAD", "Login YouTube diperlukan untuk ${item.title}")
            ProcessStore.update(
                ctx, item.id,
                status = ProcessInfo.STATUS_FAILED,
                error = "Login YouTube diperlukan",
                stepKey = ProcessStep.KEY_UPLOAD_VIDEO,
                stepState = ProcessStep.FAILED,
                stepDetail = "Login YouTube diperlukan"
            )
            notifyStatus(ctx, "Login YouTube diperlukan untuk memproses antrian. Buka Pengaturan lalu login ulang.")
            // Keluarkan item gagal agar item antrian berikutnya tidak ikut macet.
            UploadQueue.remove(ctx, item.id)
            UploadQueue.deleteFiles(ctx, item)
            scheduleNext(ctx)
            return Result.success()
        }

        // Jalankan sebagai foreground supaya upload panjang tidak dibatalkan sistem di tengah jalan.
        runCatching { setUploadingForeground(item.title) }

        ProcessStore.update(
            ctx, item.id,
            title = item.title,
            status = ProcessInfo.STATUS_UPLOADING,
            error = ""
        )

        val tmp = videoFile
        try {
            AppLog.log("UPLOAD", "Proses antrian: ${item.title} (${videoFile.length()} byte)")
            var shortlink: String? = item.addonShortlink
            if (shortlink == null && item.addonLink.isNotBlank()) {
                val apiToken = prefs.getString("safelink_api_token", "").orEmpty()
                if (apiToken.isNotBlank()) {
                    ProcessStore.update(
                        ctx, item.id,
                        stepKey = ProcessStep.KEY_SHORTLINK,
                        stepState = ProcessStep.RUNNING,
                        stepDetail = "Membuat shortlink..."
                    )
                    try {
                        shortlink = withContext(Dispatchers.IO) {
                            SafelinkuApi.createShortlink(apiToken, item.addonLink)
                        }
                        ProcessStore.update(
                            ctx, item.id,
                            stepKey = ProcessStep.KEY_SHORTLINK,
                            stepState = ProcessStep.DONE,
                            stepDetail = shortlink.orEmpty()
                        )
                    } catch (e: Exception) {
                        AppLog.log("SAFELINKU", "Gagal: ${e.javaClass.simpleName}: ${e.message}")
                        ProcessStore.update(
                            ctx, item.id,
                            stepKey = ProcessStep.KEY_SHORTLINK,
                            stepState = ProcessStep.FAILED,
                            stepDetail = "Gagal, pakai link MediaFire"
                        )
                        notifyStatus(ctx, "Safelinku gagal: ${e.message.orEmpty()} (pakai link MediaFire)")
                    }
                } else {
                    ProcessStore.update(
                        ctx, item.id,
                        stepKey = ProcessStep.KEY_SHORTLINK,
                        stepState = ProcessStep.SKIPPED,
                        stepDetail = "Token Safelinku kosong"
                    )
                    notifyStatus(ctx, "Token Safelinku kosong, pakai link MediaFire langsung")
                }
            }
            // fallback ke link MediaFire langsung jika shortlink tidak ada
            val linkForDesc = shortlink ?: item.addonLink.takeIf { it.isNotBlank() }

            val keyword = item.title.ifBlank { deriveName(item.videoPath) }
            val fullDesc = buildDescription(item.desc, linkForDesc, item.descTemplate, keyword)

            ProcessStore.update(
                ctx, item.id,
                stepKey = ProcessStep.KEY_UPLOAD_VIDEO,
                stepState = ProcessStep.RUNNING,
                stepDetail = "Menyiapkan upload..."
            )
            var lastPct = -1
            val mime = mimeFor(videoFile.name)
            val videoId = withContext(Dispatchers.IO) {
                Uploader.upload(token, tmp, mime, item.title, fullDesc, "public") { sent, total ->
                    if (total > 0) {
                        val pct = (sent * 100 / total).toInt()
                        if (pct != lastPct && (pct == 100 || pct - lastPct >= 2 || lastPct < 0)) {
                            lastPct = pct
                            ProcessStore.update(
                                ctx, item.id,
                                stepKey = ProcessStep.KEY_UPLOAD_VIDEO,
                                stepState = ProcessStep.RUNNING,
                                stepDetail = "$pct%"
                            )
                        }
                    }
                }
            }
            ProcessStore.update(
                ctx, item.id,
                stepKey = ProcessStep.KEY_UPLOAD_VIDEO,
                stepState = ProcessStep.DONE,
                stepDetail = "Terunggah ke YouTube"
            )

            // Thumbnail
            if (item.thumbPath != null && File(item.thumbPath).exists()) {
                val f = File(item.thumbPath)
                ProcessStore.update(
                    ctx, item.id,
                    stepKey = ProcessStep.KEY_THUMBNAIL,
                    stepState = ProcessStep.RUNNING,
                    stepDetail = "Memasang thumbnail..."
                )
                try {
                    withContext(Dispatchers.IO) {
                        Uploader.uploadThumbnail(token, videoId, f)
                    }
                    ProcessStore.update(
                        ctx, item.id,
                        stepKey = ProcessStep.KEY_THUMBNAIL,
                        stepState = ProcessStep.DONE,
                        stepDetail = "Thumbnail terpasang"
                    )
                    notifyStatus(ctx, "Thumbnail terpasang: ${item.title}")
                } catch (e: Exception) {
                    AppLog.log("THUMB", "Gagal thumbnail ${item.title}: ${e.message}")
                    ProcessStore.update(
                        ctx, item.id,
                        stepKey = ProcessStep.KEY_THUMBNAIL,
                        stepState = ProcessStep.FAILED,
                        stepDetail = e.message.orEmpty().ifBlank { "Gagal pasang thumbnail" }
                    )
                    notifyStatus(ctx, "Thumbnail gagal ${item.title}: ${e.message.orEmpty()}")
                }
            } else {
                ProcessStore.update(
                    ctx, item.id,
                    stepKey = ProcessStep.KEY_THUMBNAIL,
                    stepState = ProcessStep.SKIPPED,
                    stepDetail = "Tidak ada thumbnail"
                )
            }

            val finalSteps = ProcessStore.get(ctx, item.id)?.steps.orEmpty()
            ProcessStore.update(
                ctx, item.id,
                status = ProcessInfo.STATUS_DONE,
                error = ""
            )
            UploadHistory.add(ctx, item.title, videoId, shortlink, finalSteps)
            AppLog.log("UPLOAD", "Sukses ${item.title} -> videoId=$videoId")
            notifyStatus(ctx, "Upload selesai: ${item.title}")

            // Kirim notifikasi ke bot WhatsApp (jika diaktifkan), termasuk thumbnail.
            runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val ytLink = "https://youtu.be/$videoId"
                    val tmpl = WaBotClient.template(ctx)
                    val msg = if (tmpl.contains("{link}")) tmpl.replace("{link}", ytLink) else "$tmpl\n$ytLink"
                    val thumbFile = item.thumbPath?.let { java.io.File(it) }?.takeIf { it.exists() }
                    val imageBytes = thumbFile?.readBytes()
                    val mime = thumbFile?.name?.let { n ->
                        when {
                            n.endsWith(".png", true) -> "image/png"
                            n.endsWith(".webp", true) -> "image/webp"
                            else -> "image/jpeg"
                        }
                    }
                    WaBotClient.send(ctx, msg, imageBytes, mime)
                }
            }

            UploadQueue.remove(ctx, item.id)
            UploadQueue.deleteFiles(ctx, item)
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
                ProcessStore.failRunningStep(
                    ctx, item.id,
                    e.message.orEmpty().ifBlank { "Upload gagal (HTTP $httpCode)" }
                )
                notifyStatus(
                    ctx,
                    "Gagal upload ${item.title}: ${e.message.orEmpty()}\n" +
                        "Lihat menu Log untuk detail. Item dikeluarkan dari antrian."
                )
                UploadQueue.remove(ctx, item.id)
                UploadQueue.deleteFiles(ctx, item)
                scheduleNext(ctx)
                // Kembalikan sukses supaya rantai worker berikutnya tetap jalan (tidak stuck).
                return Result.success()
            }
            val reason = if (e is java.net.UnknownHostException || e.cause is java.net.UnknownHostException) {
                "tidak ada koneksi internet / DNS gagal"
            } else {
                e.message.orEmpty().ifBlank { e.javaClass.simpleName }
            }
            // Batasi percobaan ulang: setelah beberapa kali gagal, tandai gagal
            // dan keluarkan dari antrian supaya item berikutnya tetap jalan.
            val maxAttempts = 3
            if (runAttemptCount + 1 >= maxAttempts) {
                ProcessStore.failRunningStep(
                    ctx, item.id,
                    reason
                )
                notifyStatus(
                    ctx,
                    "Gagal upload ${item.title}: $reason\nItem dikeluarkan dari antrian."
                )
                UploadQueue.remove(ctx, item.id)
                UploadQueue.deleteFiles(ctx, item)
                scheduleNext(ctx)
                return Result.success()
            }
            ProcessStore.update(
                ctx, item.id,
                status = ProcessInfo.STATUS_UPLOADING,
                stepKey = ProcessStep.KEY_UPLOAD_VIDEO,
                stepState = ProcessStep.PENDING,
                stepDetail = "Akan dicoba lagi: $reason"
            )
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
        val link = shortlink?.trim().orEmpty()
        val parts = mutableListOf<String>()
        if (desc.isNotBlank()) parts.add(desc.trim())
        if (link.isNotEmpty()) parts.add("Link Download : $link")
        val tmpl = template.trim().replace("{link}", link)
        if (tmpl.isNotBlank()) parts.add(tmpl)
        val tags = HashtagGenerator.generate(keyword).joinToString(" ")
        if (tags.isNotBlank()) parts.add(tags)
        return parts.joinToString("\n").take(4990)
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
        val req = OneTimeWorkRequestBuilder<UploadWorker>().build()
        // APPEND supaya item berikutnya tetap diproses setelah worker ini selesai.
        WorkManager.getInstance(ctx).enqueueUniqueWork("upload_queue_slot", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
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
        private const val UNIQUE_NAME = "upload_queue_slot"

        fun schedule(ctx: Context) {
            val req = OneTimeWorkRequestBuilder<UploadWorker>().build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(UNIQUE_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, req)
        }

        /** Batalkan antrian yang macet lalu mulai ulang dari item pertama. */
        fun forceSchedule(ctx: Context) {
            val req = OneTimeWorkRequestBuilder<UploadWorker>().build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(UNIQUE_NAME, ExistingWorkPolicy.REPLACE, req)
        }

        /** Hentikan worker antrian yang sedang menunggu/berjalan. */
        fun cancel(ctx: Context) {
            WorkManager.getInstance(ctx).cancelUniqueWork(UNIQUE_NAME)
        }
    }
}
