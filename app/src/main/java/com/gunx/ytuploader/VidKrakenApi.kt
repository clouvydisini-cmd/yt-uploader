package com.gunx.ytuploader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Client Kotlin untuk Vid Kraken REST API v2 (https://vidkraken.com/api/v2).
 *
 * Endpoint yang didukung:
 * - POST /download & GET /download/{jobId} (submit, poll progress, download CDN URL)
 * - POST /info & GET /info/{jobId} (metadata video tanpa queue download)
 * - GET /me (info akun & saldo kuota bandwidth/download)
 */
object VidKrakenApi {

    const val DEFAULT_BASE_URL = "https://vidkraken.com/api/v2"
    const val DEFAULT_FORMAT = "720"

    val VIDEO_FORMATS = listOf("1080", "720", "480", "360", "2160", "1440")
    val AUDIO_FORMATS = listOf("audio", "audio-aac", "audio-mp3")
    val SUPPORTED_FORMATS = VIDEO_FORMATS + AUDIO_FORMATS
    private val FULL_VIDEO_ONLY_FORMATS = setOf("2160", "1440")

    private val JSON_MEDIA_TYPE = "application/json; charset=UTF-8".toMediaType()
    private val YOUTUBE_ID_REGEX = Regex("^[A-Za-z0-9_-]{6,20}$")

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    class ApiException(
        val code: String,
        val httpStatus: Int,
        override val message: String,
        val retryAfterSeconds: Long? = null
    ) : IOException(message)

    data class FeatureBalance(
        val granted: Long,
        val used: Long,
        val remaining: Long,
        val unlimited: Boolean,
        val resetsAt: Long?
    )

    data class AccountInfo(
        val name: String,
        val email: String,
        val planId: String,
        val renewsAt: Long?,
        val bandwidthMb: FeatureBalance?,
        val downloadCount: FeatureBalance?
    )

    data class DownloadProgress(
        val stage: String,
        val percent: Int,
        val bytesDownloaded: Long,
        val totalBytes: Long?,
        val totalBytesIsEstimate: Boolean,
        val etaSeconds: Int?,
        val queuePosition: Int?
    )

    data class DownloadTicket(
        val jobId: String,
        val status: String,
        val title: String,
        val duration: Int,
        val estimatedBandwidthMb: Int?,
        val idempotentReplayed: Boolean,
        val remainingPending: Int?
    )

    data class DownloadStatus(
        val jobId: String,
        val status: String,
        val title: String,
        val duration: Int,
        val format: String,
        val actualFormat: String?,
        val downloadUrl: String?,
        val fileSize: Long?,
        val billedBandwidthMb: Int?,
        val errorCode: String?,
        val errorMessage: String?,
        val progress: DownloadProgress?
    )

    data class VideoInfoResult(
        val jobId: String,
        val title: String,
        val duration: Int,
        val rawJson: JSONObject
    )

    fun normalizeBaseUrl(raw: String?): String {
        var cleaned = raw.orEmpty().trim().trimEnd('/')
        if (cleaned.isEmpty()) return DEFAULT_BASE_URL
        if (!cleaned.startsWith("http://") && !cleaned.startsWith("https://")) {
            cleaned = "https://$cleaned"
        }
        for (suffix in listOf("/download", "/info", "/me")) {
            if (cleaned.endsWith(suffix)) cleaned = cleaned.removeSuffix(suffix).trimEnd('/')
        }
        val v2 = "/api/v2"
        val idx = cleaned.indexOf(v2)
        return if (idx >= 0) {
            cleaned.substring(0, idx + v2.length)
        } else {
            cleaned.trimEnd('/') + v2
        }
    }

    fun normalizeFormat(raw: String?): String {
        val f = raw.orEmpty().trim().lowercase()
        return if (f in SUPPORTED_FORMATS) f else DEFAULT_FORMAT
    }

    fun isYouTubeUrl(url: String?): Boolean {
        val raw = url.orEmpty().trim()
        if (raw.isEmpty()) return false
        return try {
            val host = URI(raw).host?.lowercase().orEmpty()
            host == "youtu.be" || host.endsWith(".youtu.be") ||
                host == "youtube.com" || host.endsWith(".youtube.com") ||
                host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com")
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Normalisasi berbagai bentuk URL YouTube (watch, youtu.be, shorts, live, m.youtube, embed)
     * menjadi format yang didukung Vid Kraken (`https://www.youtube.com/watch?v=ID` / `/live/ID`).
     */
    fun normalizeYouTubeUrl(url: String): String {
        val raw = url.trim()
        val uri = try {
            URI(raw)
        } catch (_: Exception) {
            return raw
        }
        val host = uri.host?.lowercase().orEmpty()
        val path = uri.path.orEmpty().trim('/')

        if (host == "youtu.be" || host.endsWith(".youtu.be")) {
            val id = path.substringBefore('/').takeIf { YOUTUBE_ID_REGEX.matches(it) }
            if (id != null) return "https://youtu.be/$id"
        }

        if (host == "youtube.com" || host.endsWith(".youtube.com") || host.endsWith("youtube-nocookie.com")) {
            val queryParams = uri.rawQuery.orEmpty()
                .split('&')
                .mapNotNull { part ->
                    val idx = part.indexOf('=')
                    if (idx <= 0) null
                    else part.substring(0, idx) to part.substring(idx + 1)
                }
                .toMap()

            if (path == "watch" || path.startsWith("watch")) {
                val id = queryParams["v"]?.takeIf { YOUTUBE_ID_REGEX.matches(it) }
                if (id != null) return "https://www.youtube.com/watch?v=$id"
            }

            val segments = path.split('/')
            if (segments.size >= 2) {
                val kind = segments[0].lowercase()
                val id = segments[1].takeIf { YOUTUBE_ID_REGEX.matches(it) }
                if (id != null) {
                    return when (kind) {
                        "live" -> "https://www.youtube.com/live/$id"
                        "shorts", "embed", "v" -> "https://www.youtube.com/watch?v=$id"
                        else -> raw
                    }
                }
            }
        }
        return raw
    }

    fun formatLabel(format: String): String = when (format) {
        "2160" -> "MP4 2160p (4K)"
        "1440" -> "MP4 1440p (2K)"
        "1080" -> "MP4 1080p (Full HD)"
        "720" -> "MP4 720p (HD)"
        "480" -> "MP4 480p (SD)"
        "360" -> "MP4 360p (Hemat)"
        "audio" -> "Audio Original (M4A/Opus)"
        "audio-aac" -> "Audio AAC (M4A)"
        "audio-mp3" -> "Audio MP3 (320 kbps)"
        else -> format
    }

    fun isAudioFormat(format: String): Boolean = format in AUDIO_FORMATS

    fun extensionForFormat(format: String): String = when (format) {
        "audio-mp3" -> "mp3"
        "audio-aac", "audio" -> "m4a"
        else -> "mp4"
    }

    /** Cek akun & saldo kuota Vid Kraken (`GET /me`, gratis). */
    suspend fun getAccount(
        apiKey: String,
        baseUrl: String = DEFAULT_BASE_URL
    ): AccountInfo = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        require(key.isNotEmpty()) { "API key Vid Kraken belum diisi di Pengaturan." }
        val base = normalizeBaseUrl(baseUrl)
        val req = Request.Builder()
            .url("$base/me")
            .header("Authorization", "Bearer $key")
            .header("Accept", "application/json")
            .get()
            .build()

        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            val json = parseJsonOrNull(raw)
            if (!res.isSuccessful) throw parseApiError(res.code, json, raw, res.header("Retry-After"))
            val obj = json ?: throw ApiException("INVALID_RESPONSE", res.code, "Respons /me bukan JSON valid.")
            val planObj = obj.optJSONObject("plan")
            val balancesObj = obj.optJSONObject("balances")
            AccountInfo(
                name = obj.optString("name"),
                email = obj.optString("email"),
                planId = planObj?.optString("id").orEmpty().ifBlank { "unknown" },
                renewsAt = planObj?.optLong("renewsAt")?.takeIf { !planObj.isNull("renewsAt") && it > 0L },
                bandwidthMb = parseBalance(balancesObj?.optJSONObject("bandwidth_mb")),
                downloadCount = parseBalance(balancesObj?.optJSONObject("download_count"))
            )
        }
    }

    /** Ambil metadata video YouTube (`POST /info` + poll `GET /info/{jobId}`). */
    suspend fun fetchVideoInfo(
        apiKey: String,
        videoUrl: String,
        includeAudioTracks: Boolean = false,
        baseUrl: String = DEFAULT_BASE_URL,
        maxPollAttempts: Int = 30
    ): VideoInfoResult = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        require(key.isNotEmpty()) { "API key Vid Kraken belum diisi di Pengaturan." }
        val base = normalizeBaseUrl(baseUrl)
        val cleanUrl = normalizeYouTubeUrl(videoUrl)

        val payload = JSONObject().put("url", cleanUrl)
        if (includeAudioTracks) payload.put("includeAudioTracks", true)

        val req = Request.Builder()
            .url("$base/info")
            .header("Authorization", "Bearer $key")
            .header("Accept", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val jobId = http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            val json = parseJsonOrNull(raw)
            if (!res.isSuccessful) throw parseApiError(res.code, json, raw, res.header("Retry-After"))
            json?.optString("jobId").orEmpty().ifBlank {
                throw ApiException("INVALID_RESPONSE", res.code, "Respons /info tidak berisi jobId.")
            }
        }

        repeat(maxPollAttempts) {
            delay(1_500L)
            val pollReq = Request.Builder()
                .url("$base/info/$jobId")
                .header("Authorization", "Bearer $key")
                .header("Accept", "application/json")
                .get()
                .build()
            http.newCall(pollReq).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                val json = parseJsonOrNull(raw)
                if (!res.isSuccessful) throw parseApiError(res.code, json, raw, res.header("Retry-After"))
                val obj = json ?: JSONObject()
                val status = obj.optString("status").lowercase()
                if (status == "success" || status == "completed") {
                    val result = obj.optJSONObject("result") ?: obj
                    return@withContext VideoInfoResult(
                        jobId = jobId,
                        title = result.optString("title"),
                        duration = result.optInt("duration", 0),
                        rawJson = result
                    )
                }
                if (status == "failed" || status == "error") {
                    val code = obj.optString("errorCode").ifBlank { obj.optString("code", "FAILED") }
                    val msg = obj.optString("error").ifBlank { errorCodeMessage(code) }
                    throw ApiException(code, res.code, msg)
                }
            }
        }
        throw ApiException("TIMEOUT", 504, "Timeout menunggu info video dari Vid Kraken.")
    }

    /** Submit job download ke `POST /api/v2/download`. */
    fun submitDownload(
        apiKey: String,
        videoUrl: String,
        format: String = DEFAULT_FORMAT,
        startTime: Int? = null,
        endTime: Int? = null,
        language: String? = null,
        storageId: String? = null,
        idempotencyKey: String = UUID.randomUUID().toString(),
        baseUrl: String = DEFAULT_BASE_URL
    ): DownloadTicket {
        val key = apiKey.trim()
        require(key.isNotEmpty()) { "API key Vid Kraken belum diisi di Pengaturan." }
        val base = normalizeBaseUrl(baseUrl)
        val cleanUrl = normalizeYouTubeUrl(videoUrl)
        val fmt = format.trim().lowercase()
        require(fmt in SUPPORTED_FORMATS) {
            "Format Vid Kraken tidak valid: '$format'. Pilih salah satu: ${SUPPORTED_FORMATS.joinToString(", ")}."
        }
        if ((startTime != null || endTime != null) && fmt in FULL_VIDEO_ONLY_FORMATS) {
            throw IllegalArgumentException("Format $fmt hanya untuk video penuh; clip maksimal 1080p.")
        }
        if (startTime != null && endTime != null && endTime <= startTime) {
            throw IllegalArgumentException("endTime harus lebih besar dari startTime.")
        }

        val payload = JSONObject()
            .put("url", cleanUrl)
            .put("format", fmt)
        startTime?.let { payload.put("startTime", it) }
        endTime?.let { payload.put("endTime", it) }
        language?.trim()?.takeIf { it.isNotEmpty() }?.let { payload.put("language", it) }
        storageId?.trim()?.takeIf { it.isNotEmpty() }?.let { payload.put("storageId", it) }

        val req = Request.Builder()
            .url("$base/download")
            .header("Authorization", "Bearer $key")
            .header("Accept", "application/json")
            .header("Idempotency-Key", idempotencyKey)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            val json = parseJsonOrNull(raw)
            if (!res.isSuccessful) throw parseApiError(res.code, json, raw, res.header("Retry-After"))
            val obj = json ?: throw ApiException("INVALID_RESPONSE", res.code, "Respons /download bukan JSON valid.")
            val jobId = obj.optString("jobId").ifBlank {
                obj.optJSONObject("data")?.optString("jobId").orEmpty()
            }
            if (jobId.isBlank()) {
                throw ApiException("INVALID_RESPONSE", res.code, "jobId tidak ditemukan di respons Vid Kraken.")
            }
            val remainingPending = parseRateLimitRemaining(res.header("RateLimit"))
            return DownloadTicket(
                jobId = jobId,
                status = obj.optString("status").ifBlank { "IN_QUEUE" },
                title = obj.optString("title"),
                duration = obj.optInt("duration", 0),
                estimatedBandwidthMb = if (obj.has("estimatedBandwidthMb") && !obj.isNull("estimatedBandwidthMb")) {
                    obj.optInt("estimatedBandwidthMb")
                } else null,
                idempotentReplayed = res.header("Idempotent-Replayed").equals("true", ignoreCase = true),
                remainingPending = remainingPending
            )
        }
    }

    /** Poll status job `GET /api/v2/download/{jobId}` (gratis). */
    fun getDownloadStatus(
        apiKey: String,
        jobId: String,
        baseUrl: String = DEFAULT_BASE_URL
    ): DownloadStatus {
        val key = apiKey.trim()
        require(key.isNotEmpty()) { "API key Vid Kraken belum diisi di Pengaturan." }
        val base = normalizeBaseUrl(baseUrl)

        val req = Request.Builder()
            .url("$base/download/$jobId")
            .header("Authorization", "Bearer $key")
            .header("Accept", "application/json")
            .get()
            .build()

        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            val json = parseJsonOrNull(raw)
            if (!res.isSuccessful) throw parseApiError(res.code, json, raw, res.header("Retry-After"))
            val obj = json ?: throw ApiException("INVALID_RESPONSE", res.code, "Respons status bukan JSON valid.")
            val pObj = obj.optJSONObject("progress")
            val progress = pObj?.let {
                DownloadProgress(
                    stage = it.optString("stage"),
                    percent = it.optInt("percent", 0),
                    bytesDownloaded = it.optLong("bytesDownloaded", 0L),
                    totalBytes = if (it.has("totalBytes") && !it.isNull("totalBytes")) it.optLong("totalBytes") else null,
                    totalBytesIsEstimate = it.optBoolean("totalBytesIsEstimate", false),
                    etaSeconds = if (it.has("etaSeconds") && !it.isNull("etaSeconds")) it.optInt("etaSeconds") else null,
                    queuePosition = if (it.has("queuePosition") && !it.isNull("queuePosition")) it.optInt("queuePosition") else null
                )
            }
            return DownloadStatus(
                jobId = obj.optString("jobId").ifBlank { jobId },
                status = obj.optString("status").uppercase(),
                title = obj.optString("title"),
                duration = obj.optInt("duration", 0),
                format = obj.optString("format"),
                actualFormat = obj.optString("actualFormat").ifBlank { null },
                downloadUrl = obj.optString("downloadUrl").ifBlank { null },
                fileSize = if (obj.has("fileSize") && !obj.isNull("fileSize")) obj.optLong("fileSize") else null,
                billedBandwidthMb = if (obj.has("billedBandwidthMb") && !obj.isNull("billedBandwidthMb")) obj.optInt("billedBandwidthMb") else null,
                errorCode = obj.optString("errorCode").ifBlank { null },
                errorMessage = obj.optString("error").ifBlank { null },
                progress = progress
            )
        }
    }

    /**
     * Alur lengkap: submit -> poll progress (dengan retry transient) -> unduh file dari CDN `downloadUrl`.
     */
    suspend fun downloadAndWait(
        apiKey: String,
        videoUrl: String,
        dest: File,
        format: String = DEFAULT_FORMAT,
        baseUrl: String = DEFAULT_BASE_URL,
        startTime: Int? = null,
        endTime: Int? = null,
        language: String? = null,
        maxPollAttempts: Int = 180,
        pollIntervalMs: Long = 2_500L,
        onProgress: (String) -> Unit = {}
    ): DownloadStatus = withContext(Dispatchers.IO) {
        dest.parentFile?.mkdirs()
        val chosenFormat = normalizeFormat(format)
        val idempotencyKey = UUID.randomUUID().toString()

        onProgress("Mengirim job Vid Kraken (${formatLabel(chosenFormat)})...")
        val ticket = retrySubmit(
            apiKey = apiKey,
            videoUrl = videoUrl,
            format = chosenFormat,
            baseUrl = baseUrl,
            startTime = startTime,
            endTime = endTime,
            language = language,
            idempotencyKey = idempotencyKey,
            onProgress = onProgress
        )

        val labelPrefix = ticket.title.takeIf { it.isNotBlank() }?.let { "${it.take(36)} — " }.orEmpty()
        onProgress("${labelPrefix}Masuk antrian Vid Kraken...")

        var completed: DownloadStatus? = null
        var transientErrors = 0
        for (attempt in 1..maxPollAttempts) {
            delay(pollIntervalMs)
            val status = try {
                getDownloadStatus(apiKey, ticket.jobId, baseUrl).also { transientErrors = 0 }
            } catch (e: ApiException) {
                if (e.httpStatus in setOf(429, 500, 502, 503, 504) && transientErrors < 5) {
                    transientErrors++
                    val waitMs = ((e.retryAfterSeconds ?: (transientErrors * 2L)) * 1000L).coerceAtMost(15_000L)
                    onProgress("Koneksi sementara (${e.code}), coba lagi...")
                    delay(waitMs)
                    continue
                }
                throw e
            } catch (e: IOException) {
                if (transientErrors < 5) {
                    transientErrors++
                    onProgress("Jaringan terganggu, mencoba ulang ($transientErrors/5)...")
                    delay(2_000L * transientErrors)
                    continue
                }
                throw e
            }

            when (status.status) {
                "COMPLETED", "DONE" -> {
                    completed = status
                    break
                }
                "FAILED", "ERROR" -> {
                    val code = status.errorCode ?: "FAILED"
                    val msg = status.errorMessage ?: errorCodeMessage(code)
                    throw ApiException(code, 200, "Vid Kraken gagal [$code]: $msg")
                }
                else -> {
                    val p = status.progress
                    val msg = if (p != null) {
                        val stageLabel = when (p.stage.lowercase()) {
                            "queued" -> p.queuePosition?.let { "Antrian #$it" } ?: "Dalam antrian"
                            "starting" -> "Memulai"
                            "extracting" -> "Ekstraksi stream"
                            "downloading" -> "Unduh server"
                            "processing" -> "Proses media"
                            "uploading" -> "Menyiapkan CDN"
                            else -> p.stage.ifBlank { status.status }
                        }
                        val eta = p.etaSeconds?.takeIf { it > 0 }?.let { " (~${it}d)" }.orEmpty()
                        "${labelPrefix}$stageLabel ${p.percent}%$eta"
                    } else {
                        "${labelPrefix}Menunggu server (${status.status})..."
                    }
                    onProgress(msg)
                }
            }
        }

        val finalStatus = completed ?: throw ApiException("TIMEOUT", 504, "Timeout menunggu video siap dari Vid Kraken.")
        val cdnUrl = finalStatus.downloadUrl
            ?: throw ApiException("NO_DOWNLOAD_URL", 200, "Job selesai tetapi downloadUrl kosong (cek konfigurasi storage).")

        onProgress("${labelPrefix}Mengunduh file ke HP...")
        downloadCdnFile(cdnUrl, dest) { loaded, total ->
            if (total > 0L) {
                val pct = (loaded * 100L / total).toInt().coerceIn(0, 100)
                onProgress("${labelPrefix}Mengunduh $pct% (${MineIdClient.formatSize(loaded)} / ${MineIdClient.formatSize(total)})")
            } else {
                onProgress("${labelPrefix}Mengunduh ${MineIdClient.formatSize(loaded)}...")
            }
        }
        finalStatus
    }

    private suspend fun retrySubmit(
        apiKey: String,
        videoUrl: String,
        format: String,
        baseUrl: String,
        startTime: Int?,
        endTime: Int?,
        language: String?,
        idempotencyKey: String,
        onProgress: (String) -> Unit
    ): DownloadTicket {
        var lastError: Exception? = null
        repeat(3) { attempt ->
            try {
                return submitDownload(
                    apiKey = apiKey,
                    videoUrl = videoUrl,
                    format = format,
                    startTime = startTime,
                    endTime = endTime,
                    language = language,
                    idempotencyKey = idempotencyKey,
                    baseUrl = baseUrl
                )
            } catch (e: ApiException) {
                lastError = e
                val retryable = e.code in setOf("TOO_MANY_PENDING", "IDEMPOTENCY_CONFLICT", "INTERNAL_ERROR", "UNAVAILABLE")
                if (!retryable || attempt == 2) throw e
                val waitSec = (e.retryAfterSeconds ?: ((attempt + 1) * 3L)).coerceIn(1L, 30L)
                onProgress("Server sibuk (${e.code}), tunggu ${waitSec}d...")
                delay(waitSec * 1000L)
            }
        }
        throw lastError ?: ApiException("SUBMIT_FAILED", 500, "Gagal mengirim job ke Vid Kraken.")
    }

    private fun downloadCdnFile(
        url: String,
        dest: File,
        onProgress: (Long, Long) -> Unit
    ) {
        val req = Request.Builder().url(url).get().build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                throw ApiException("CDN_HTTP_${res.code}", res.code, "Gagal mengunduh file CDN (HTTP ${res.code}).")
            }
            val body = res.body ?: throw ApiException("EMPTY_BODY", res.code, "Respons CDN kosong.")
            val total = body.contentLength()
            var loaded = 0L
            val buf = ByteArray(64 * 1024)
            body.byteStream().use { input ->
                FileOutputStream(dest).use { out ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        loaded += n
                        onProgress(loaded, total)
                    }
                }
            }
        }
    }

    private fun parseBalance(obj: JSONObject?): FeatureBalance? {
        if (obj == null) return null
        return FeatureBalance(
            granted = obj.optLong("granted", 0L),
            used = obj.optLong("used", 0L),
            remaining = obj.optLong("remaining", 0L),
            unlimited = obj.optBoolean("unlimited", false),
            resetsAt = obj.optLong("resetsAt").takeIf { !obj.isNull("resetsAt") && it > 0L }
        )
    }

    private fun parseRateLimitRemaining(header: String?): Int? {
        if (header.isNullOrBlank()) return null
        return Regex("r=(\\d+)").find(header)?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun parseJsonOrNull(raw: String): JSONObject? =
        runCatching { JSONObject(raw) }.getOrNull()

    private fun parseApiError(
        status: Int,
        json: JSONObject?,
        raw: String,
        retryAfterHeader: String?
    ): ApiException {
        val code = json?.optString("code").orEmpty().ifBlank { "HTTP_$status" }
        val apiMsg = json?.optString("error").orEmpty().ifBlank { raw.take(240) }
        val details = json?.optString("details").orEmpty()
        val retryAfter = retryAfterHeader?.trim()?.toLongOrNull()
        val friendly = when (code) {
            "UNAUTHORIZED" -> "API key Vid Kraken tidak valid atau kosong."
            "LIMIT_REACHED" -> "Kuota akun Vid Kraken habis. Cek saldo di Pengaturan."
            "TOO_MANY_PENDING" -> "Terlalu banyak antrian job Vid Kraken (maks 100 pending)."
            "VIDEO_NOT_FOUND" -> "Video tidak ditemukan (private, terhapus, atau ID salah)."
            "INVALID_REQUEST" -> "Request tidak valid: $apiMsg"
            else -> when {
                status == 404 && json == null ->
                    "Endpoint tidak ditemukan (HTTP 404). Pastikan Base URL Vid Kraken benar, misalnya https://vidkraken.com/api/v2"
                details.isNotBlank() -> "$apiMsg ($details)"
                else -> apiMsg
            }
        }
        return ApiException(code, status, "Vid Kraken [$code]: $friendly", retryAfter)
    }

    fun errorCodeMessage(code: String): String = when (code.uppercase()) {
        "AGE_RESTRICTED" -> "Video dibatasi usia (membutuhkan login YouTube)."
        "MEMBERS_ONLY" -> "Video khusus member channel."
        "PAYMENT_REQUIRED" -> "Video berbayar / sewa."
        "PRIVATE_VIDEO" -> "Video bersifat private."
        "VIDEO_PREMIERE" -> "Premiere belum tayang; coba lagi nanti."
        "GEO_RESTRICTED" -> "Video dibatasi wilayah."
        "VIDEO_PROCESSING" -> "Video masih diproses YouTube; coba lagi nanti."
        "VIDEO_UNAVAILABLE" -> "Video tidak tersedia."
        "DRM_PROTECTED" -> "Video dilindungi DRM."
        "VIDEO_NOT_FOUND" -> "Video tidak ditemukan atau sudah dihapus."
        "FORMAT_UNAVAILABLE" -> "Format/resolusi yang diminta tidak tersedia."
        "LIVE_STREAM_IN_PROGRESS" -> "Live stream masih berlangsung; tunggu selesai."
        "COPYRIGHTED_MUSIC" -> "Ditolak karena musik berhak cipta."
        "NO_DOWNLOAD_OPT_OUT" -> "Kreator menonaktifkan unduhan (#nodownload)."
        "FILE_TOO_LARGE" -> "Ukuran file melebihi batas; pilih resolusi lebih rendah."
        "NETWORK_ERROR" -> "Gangguan jaringan sementara di server; coba lagi."
        "CANCELLED" -> "Job dibatalkan sebelum dimulai."
        else -> code
    }
}
