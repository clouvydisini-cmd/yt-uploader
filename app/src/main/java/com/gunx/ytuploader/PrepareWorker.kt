package com.gunx.ytuploader

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Pekerjaan persiapan upload yang disimpan ke file agar aman dari batas ukuran WorkManager. */
data class PrepareJob(
    val id: String,
    val kind: String,
    val title: String,
    val description: String,
    val videoUrl: String,
    val packageUrl: String? = null,
    val packageFileName: String = "",
    val packageExt: String = "mcaddon",
    val thumbnailUrl: String? = null,
    val format: String? = null,
    val useResultTitle: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("kind", kind)
        put("title", title)
        put("description", description)
        put("videoUrl", videoUrl)
        put("packageUrl", packageUrl ?: "")
        put("packageFileName", packageFileName)
        put("packageExt", packageExt)
        put("thumbnailUrl", thumbnailUrl ?: "")
        put("format", format ?: "")
        put("useResultTitle", useResultTitle)
    }

    companion object {
        const val KIND_ADDON = "addon"
        const val KIND_DIRECT = "direct"

        fun fromJson(o: JSONObject): PrepareJob = PrepareJob(
            id = o.optString("id"),
            kind = o.optString("kind").ifBlank { KIND_ADDON },
            title = o.optString("title"),
            description = o.optString("description"),
            videoUrl = o.optString("videoUrl"),
            packageUrl = o.optString("packageUrl").ifBlank { null },
            packageFileName = o.optString("packageFileName"),
            packageExt = o.optString("packageExt").ifBlank { "mcaddon" },
            thumbnailUrl = o.optString("thumbnailUrl").ifBlank { null },
            format = o.optString("format").ifBlank { null },
            useResultTitle = o.optBoolean("useResultTitle", false)
        )
    }
}

object PrepareJobs {
    private fun dir(ctx: Context) = File(ctx.applicationContext.filesDir, "process_jobs").apply { mkdirs() }

    fun write(ctx: Context, job: PrepareJob) {
        File(dir(ctx), "${job.id}.json").writeText(job.toJson().toString())
    }

    fun take(ctx: Context, id: String): PrepareJob? {
        val f = File(dir(ctx), "$id.json")
        if (!f.exists()) return null
        return try {
            PrepareJob.fromJson(JSONObject(f.readText()))
        } catch (_: Exception) {
            null
        } finally {
            runCatching { f.delete() }
        }
    }
}

/**
 * Menjalankan seluruh persiapan upload di latar belakang (WorkManager):
 * unduh file paket -> upload MediaFire -> buat shortlink -> unduh video -> masuk antrian upload.
 */
class PrepareWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        AppLog.init(ctx)
        val id = inputData.getString("id") ?: return Result.failure()
        val job = PrepareJobs.take(ctx, id)
        if (job == null) {
            ProcessStore.update(
                ctx, id,
                status = ProcessInfo.STATUS_FAILED,
                error = "Data proses tidak ditemukan"
            )
            return Result.failure()
        }

        runCatching { setForegroundInfo(job) }

        val prefs = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val email = prefs.getString("mf_email", "").orEmpty().trim()
        val password = prefs.getString("mf_password", "").orEmpty()
        val appId = prefs.getString("mf_app_id", "42511").orEmpty().ifBlank { "42511" }
        val safelinkToken = prefs.getString("safelink_api_token", "").orEmpty()

        val isDirect = job.kind == PrepareJob.KIND_DIRECT
        val hasPackage = !isDirect && !job.packageUrl.isNullOrBlank()
        val credentialsReady = email.isNotBlank() && password.isNotBlank()

        if (ProcessStore.get(ctx, id) == null) {
            ProcessStore.upsert(
                ctx,
                ProcessInfo(
                    id = id,
                    title = job.title.ifBlank { "Video YouTube" },
                    status = ProcessInfo.STATUS_PREPARING,
                    steps = ProcessStep.initialSteps(hasPackage = hasPackage, isDirectDownload = isDirect)
                )
            )
        }

        val tmpDir = File(ctx.filesDir, "tmp").apply { mkdirs() }
        val pkgTmp = File(tmpDir, "addon_pkg_$id.${job.packageExt}")
        val videoDir = StoragePaths.video(ctx).apply { mkdirs() }
        val videoExt = when {
            job.format != null && SnapAnyApi.isAudioFormat(job.format) -> SnapAnyApi.extensionForFormat(job.format)
            else -> "mp4"
        }
        val videoFile = File(videoDir, "$id.$videoExt")
        val thumbTmp = File(tmpDir, "addon_thumb_$id.img")
        var thumbPath: String? = null
        var watermarkId: String? = null
        var currentStep: String? = null

        fun step(key: String, state: String, detail: String = "") {
            if (state == ProcessStep.RUNNING) currentStep = key
            ProcessStore.update(ctx, id, stepKey = key, stepState = state, stepDetail = detail)
        }

        try {
            // 1-3. Paket addon: unduh file, upload MediaFire, buat shortlink.
            var mediafireLink = ""
            var shortlink: String? = null
            if (isDirect) {
                for (key in listOf(
                    ProcessStep.KEY_DOWNLOAD_FILE,
                    ProcessStep.KEY_UPLOAD_MEDIAFIRE,
                    ProcessStep.KEY_SHORTLINK
                )) {
                    step(key, ProcessStep.SKIPPED, "Tidak perlu (unduh video langsung)")
                }
            } else if (!hasPackage) {
                for (key in listOf(
                    ProcessStep.KEY_DOWNLOAD_FILE,
                    ProcessStep.KEY_UPLOAD_MEDIAFIRE,
                    ProcessStep.KEY_SHORTLINK
                )) {
                    step(key, ProcessStep.SKIPPED, "Tanpa file paket")
                }
            } else if (!credentialsReady) {
                step(ProcessStep.KEY_DOWNLOAD_FILE, ProcessStep.SKIPPED, "Kredensial MediaFire belum diatur")
                step(ProcessStep.KEY_UPLOAD_MEDIAFIRE, ProcessStep.SKIPPED, "Kredensial MediaFire belum diatur")
                step(ProcessStep.KEY_SHORTLINK, ProcessStep.SKIPPED, "Tanpa file paket di MediaFire")
            } else {
                val fileName = job.packageFileName.ifBlank { "addon_${id.take(8)}.${job.packageExt}" }
                step(ProcessStep.KEY_DOWNLOAD_FILE, ProcessStep.RUNNING, fileName)
                MediaFireBridge.downloadPackageUrl(
                    ctx = ctx,
                    packageUrl = job.packageUrl!!,
                    dest = pkgTmp,
                    fileName = fileName
                ) { msg ->
                    ProcessStore.update(
                        ctx, id,
                        stepKey = ProcessStep.KEY_DOWNLOAD_FILE,
                        stepState = ProcessStep.RUNNING,
                        stepDetail = msg
                    )
                }
                step(
                    ProcessStep.KEY_DOWNLOAD_FILE,
                    ProcessStep.DONE,
                    MineIdClient.formatSize(pkgTmp.length())
                )

                step(ProcessStep.KEY_UPLOAD_MEDIAFIRE, ProcessStep.RUNNING, "Mengunggah $fileName...")
                mediafireLink = withContext(Dispatchers.IO) {
                    MediaFireApi.upload(email, password, appId, pkgTmp, fileName) { done, total ->
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            ProcessStore.update(
                                ctx, id,
                                stepKey = ProcessStep.KEY_UPLOAD_MEDIAFIRE,
                                stepState = ProcessStep.RUNNING,
                                stepDetail = "$pct%"
                            )
                        }
                    }
                }
                runCatching { pkgTmp.delete() }
                step(ProcessStep.KEY_UPLOAD_MEDIAFIRE, ProcessStep.DONE, "Berhasil diunggah")

                if (safelinkToken.isNotBlank()) {
                    step(ProcessStep.KEY_SHORTLINK, ProcessStep.RUNNING, "Membuat shortlink...")
                    try {
                        shortlink = withContext(Dispatchers.IO) {
                            SafelinkuApi.createShortlink(safelinkToken, mediafireLink)
                        }
                        step(ProcessStep.KEY_SHORTLINK, ProcessStep.DONE, shortlink.orEmpty())
                    } catch (e: Exception) {
                        AppLog.log("SAFELINKU", "Gagal: ${e.javaClass.simpleName}: ${e.message}")
                        step(
                            ProcessStep.KEY_SHORTLINK,
                            ProcessStep.FAILED,
                            "Gagal, pakai link MediaFire: ${e.message.orEmpty()}"
                        )
                    }
                } else {
                    step(ProcessStep.KEY_SHORTLINK, ProcessStep.SKIPPED, "Token Safelinku kosong")
                }
            }

            // 4. Unduh video (SnapAny untuk YouTube, HTTP langsung untuk URL video biasa).
            val cfg = MediaFireBridge.config(ctx)
            val format = SnapAnyApi.normalizeFormat(job.format ?: cfg.streamFormat)
            step(ProcessStep.KEY_DOWNLOAD_VIDEO, ProcessStep.RUNNING, "Menyiapkan unduhan...")
            val result = SnapAnyApi.downloadVideo(
                videoUrl = job.videoUrl,
                dest = videoFile,
                format = format,
                locale = SnapAnyApi.DEFAULT_LOCALE,
                onProgress = { msg ->
                    ProcessStore.update(
                        ctx, id,
                        stepKey = ProcessStep.KEY_DOWNLOAD_VIDEO,
                        stepState = ProcessStep.RUNNING,
                        stepDetail = msg
                    )
                }
            )
            val actualVideo = result.file
            step(
                ProcessStep.KEY_DOWNLOAD_VIDEO,
                ProcessStep.DONE,
                "${result.actualFormat ?: SnapAnyApi.formatLabel(format)} • ${MineIdClient.formatSize(actualVideo.length())}"
            )

            // Audio: simpan saja, tidak masuk antrian upload YouTube.
            if (SnapAnyApi.isAudioFormat(format)) {
                step(ProcessStep.KEY_UPLOAD_VIDEO, ProcessStep.SKIPPED, "File audio tidak diupload")
                step(ProcessStep.KEY_THUMBNAIL, ProcessStep.SKIPPED, "File audio tidak punya thumbnail")
                ProcessStore.update(
                    ctx, id,
                    title = result.title.ifBlank { "Audio YouTube" },
                    status = ProcessInfo.STATUS_DONE,
                    error = ""
                )
                notifyStatus(ctx, "Audio tersimpan: ${actualVideo.absolutePath}")
                return Result.success()
            }

            // 5. Siapkan thumbnail 16:9 (dipasang nanti oleh UploadWorker).
            if (!isDirect && !job.thumbnailUrl.isNullOrBlank()) {
                try {
                    val thumbSrc = withContext(Dispatchers.IO) {
                        if (MediaFireBridge.downloadThumbnailUrl(job.thumbnailUrl!!, thumbTmp)) thumbTmp else null
                    }
                    if (thumbSrc != null) {
                        val bmp = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(thumbSrc.absolutePath) }
                        val wm = WatermarkManager.load(ctx).firstOrNull()
                        val wmBmp = wm?.let { withContext(Dispatchers.IO) { BitmapFactory.decodeFile(it.filePath) } }
                        val hasWm = wm != null && wmBmp != null
                        if (bmp != null) {
                            var out: android.graphics.Bitmap? = null
                            try {
                                val cropped = withContext(Dispatchers.IO) {
                                    out = ThumbnailEditor.render(
                                        bmp, wmBmp, ThumbnailEditor.OUT_W, ThumbnailEditor.OUT_H,
                                        0.5f,
                                        wm?.scale ?: 0.2f,
                                        wm?.xPct ?: 0.05f,
                                        wm?.yPct ?: 0.05f,
                                        wm?.opacity ?: 0.8f,
                                        hasWm
                                    )
                                    ThumbnailEditor.saveJpeg(ctx, out!!, "addon_thumb_${UUID.randomUUID()}.jpg")
                                }
                                thumbPath = UploadQueue.storeThumb(ctx, cropped)
                                cropped.delete()
                                if (wm != null) watermarkId = wm.id
                            } finally {
                                out?.recycle()
                                bmp.recycle()
                                wmBmp?.recycle()
                            }
                        }
                    }
                } catch (e: Exception) {
                    AppLog.log("THUMB", "Gagal siapkan thumbnail: ${e.message.orEmpty()}")
                }
                runCatching { thumbTmp.delete() }
            }

            // Buat item antrian upload.
            val finalTitle = if (isDirect) {
                job.title.ifBlank { result.title.ifBlank { "Video YouTube" } }
            } else {
                val tmpl = loadFirstTitleTemplate(ctx)
                if (tmpl.isNotBlank()) tmpl.replace("{nama_addon}", job.title) else job.title
            }

            val queueItem = QueueItem(
                id = id,
                videoPath = actualVideo.absolutePath,
                title = finalTitle,
                desc = job.description,
                addonLink = mediafireLink,
                addonShortlink = shortlink,
                descTemplate = if (isDirect) "" else loadFirstDescTemplate(ctx),
                thumbPath = thumbPath,
                watermarkId = watermarkId
            )
            UploadQueue.add(ctx, queueItem)
            ProcessStore.update(
                ctx, id,
                title = finalTitle,
                status = ProcessInfo.STATUS_QUEUED,
                error = ""
            )
            UploadWorker.schedule(ctx)
            notifyStatus(ctx, "Masuk antrian upload: $finalTitle")
            return Result.success()
        } catch (e: CancellationException) {
            AppLog.log("PROCESS", "Persiapan dibatalkan sistem: ${job.title}")
            throw e
        } catch (e: Exception) {
            AppLog.log(
                "PROCESS",
                "Gagal persiapan ${job.title}: ${e.javaClass.simpleName}: ${e.message}\n${e.stackTraceToString().take(2000)}"
            )
            val message = e.message.orEmpty().ifBlank { e.javaClass.simpleName }
            val running = ProcessStore.get(ctx, id)?.currentStep()?.key ?: currentStep
            if (running != null) {
                ProcessStore.update(
                    ctx, id,
                    status = ProcessInfo.STATUS_FAILED,
                    error = message,
                    stepKey = running,
                    stepState = ProcessStep.FAILED,
                    stepDetail = message
                )
            } else {
                ProcessStore.update(ctx, id, status = ProcessInfo.STATUS_FAILED, error = message)
            }
            runCatching { pkgTmp.delete() }
            runCatching { videoFile.delete() }
            runCatching { thumbTmp.delete() }
            notifyStatus(ctx, "Gagal persiapan ${job.title}: $message")
            return Result.failure()
        }
    }

    private suspend fun setForegroundInfo(job: PrepareJob) {
        val ctx = applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel("fg_process") == null) {
                nm.createNotificationChannel(
                    NotificationChannel("fg_process", "Proses upload", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
        val notif = NotificationCompat.Builder(ctx, "fg_process")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("YT Uploader")
            .setContentText("Memproses: ${job.title.ifBlank { "Video YouTube" }}")
            .setOngoing(true)
            .build()
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(9997, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(9997, notif)
        }
        setForeground(info)
    }

    private fun notifyStatus(ctx: Context, text: String) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel("upload_queue", "Antrian Upload", NotificationManager.IMPORTANCE_DEFAULT)
            nm.createNotificationChannel(ch)
        }
        val n = NotificationCompat.Builder(ctx, "upload_queue")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("YT Uploader")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .build()
        nm.notify(8801, n)
    }

    private fun loadFirstDescTemplate(ctx: Context): String {
        return try {
            val raw = AccountPrefs.get(ctx).getString("desc_templates", "[]").orEmpty()
            val arr = JSONArray(raw)
            if (arr.length() > 0) arr.getString(0) else ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun loadFirstTitleTemplate(ctx: Context): String {
        return try {
            val prefs = AccountPrefs.get(ctx)
            val raw = prefs.getString("title_templates", "[]").orEmpty()
            val arr = JSONArray(raw)
            if (arr.length() > 0) arr.getString(0) else
                prefs.getString("title_template", "").orEmpty()
        } catch (_: Exception) {
            AccountPrefs.get(ctx).getString("title_template", "").orEmpty()
        }
    }

    companion object {
        private const val UNIQUE_PREFIX = "prepare_job_"

        fun enqueue(ctx: Context, job: PrepareJob) {
            PrepareJobs.write(ctx, job)
            val data = androidx.work.Data.Builder().putString("id", job.id).build()
            val req = androidx.work.OneTimeWorkRequestBuilder<PrepareWorker>()
                .setInputData(data)
                .build()
            androidx.work.WorkManager.getInstance(ctx)
                .enqueueUniqueWork(UNIQUE_PREFIX + job.id, androidx.work.ExistingWorkPolicy.REPLACE, req)
        }
    }
}
