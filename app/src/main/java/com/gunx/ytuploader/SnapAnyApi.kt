package com.gunx.ytuploader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Client Kotlin untuk SnapAny Downloader API (https://api.snapany.com).
 *
 * Porting dari k79l6z.js (SnapAny Downloader by IzzXd).
 * Tidak memerlukan API key pengguna — authentikasi pakai HMAC header dengan kunci
 * yang ada di sumber scraper.
 *
 * Endpoint:
 * - POST {baseUrl}/v1/extract/post  -> ekstraksi media dari URL (YouTube dan lain-lain)
 */
object SnapAnyApi {

    const val DEFAULT_BASE_URL = "https://api.snapany.com"
    const val DEFAULT_LOCALE = "en"
    const val HMAC_KEY = "a5wU-SVyy5gXIyMbPQIfIz7UP7rCBp76U8Z8i-FtDMU"

    private val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Safari/537.36"
    private val ORIGIN = "https://snapany.com"
    private val REFERER = "https://snapany.com/"

    private val JSON_MEDIA_TYPE = "application/json; charset=UTF-8".toMediaType()
    private val YOUTUBE_ID_REGEX = Regex("^[A-Za-z0-9_-]{6,20}$")

    val VIDEO_FORMATS = listOf("2160", "1440", "1080", "720", "480", "360")
    val AUDIO_FORMATS = listOf("audio", "audio-aac", "audio-mp3")
    val SUPPORTED_FORMATS = listOf("best") + VIDEO_FORMATS + AUDIO_FORMATS

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    class ApiException(
        val httpStatus: Int,
        message: String,
        val data: Any? = null
    ) : IOException(message)

    /* ---------- Data classes ---------- */

    data class SnapSubtitleUrl(val url: String, val format: String)

    data class SnapSubtitle(
        val languageName: String,
        val languageTag: String,
        val urls: List<SnapSubtitleUrl>
    )

    data class SnapAudio(val url: String, val proxyUrl: String)

    data class SnapVariant(
        val quality: Int?,
        val qualityLabel: String,
        val fps: Int?,
        val ext: String,
        val codec: String,
        val filesize: Long?,
        val url: String,
        val proxyUrl: String,
        val audioUrl: String,
        val audioExt: String,
        val audioCodec: String,
        val audioFilesize: Long?,
        val audioProxyUrl: String
    )

    data class SnapMedia(
        val mediaType: String,
        val previewUrl: String,
        val duration: Long?,
        val resourceUrl: String,
        val resourceProxyUrl: String,
        val videos: List<SnapVariant>,
        val subtitles: List<SnapSubtitle>,
        val audio: SnapAudio?
    )

    data class SnapResult(
        val id: String,
        val site: String,
        val title: String,
        val postUrl: String,
        val author: String?,
        val overseas: Boolean?,
        val thumbnail: String,
        val duration: Long?,
        val videos: List<SnapVariant>,
        val audio: SnapAudio?,
        val subtitles: List<SnapSubtitle>,
        val medias: List<SnapMedia>
    )

    /**
     * Hasil unduh video dari SnapAny, kompatibel dengan antrian YouTube di AddonActivity.
     */
    data class SnapDownloadResult(
        val file: File,
        val title: String,
        val actualFormat: String?,
        val site: String?,
        val duration: Long?
    )

    /* ---------- URL helpers ---------- */

    fun isYouTubeUrl(url: String?): Boolean {
        val raw = url.orEmpty().trim()
        if (raw.isEmpty()) return false
        return try {
            val host = URI(raw).host?.lowercase().orEmpty()
            host == "youtu.be" || host.endsWith(".youtu.be") ||
                host == "youtube.com" || host.endsWith(".youtube.com") ||
                host == "youtube-nocookie.com" || host.endsWith("youtube-nocookie.com")
        } catch (_: Exception) {
            false
        }
    }

    fun normalizeYouTubeUrl(url: String): String {
        val raw = url.trim()
        return try {
            val uri = URI(raw)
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
                        if (idx <= 0) null else part.substring(0, idx) to part.substring(idx + 1)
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
            raw
        } catch (_: Exception) {
            raw
        }
    }

    fun normalizeBaseUrl(raw: String?): String {
        var cleaned = raw.orEmpty().trim().trimEnd('/')
        if (cleaned.isEmpty()) return DEFAULT_BASE_URL
        if (!cleaned.startsWith("http://") && !cleaned.startsWith("https://")) {
            cleaned = "https://$cleaned"
        }
        for (suffix in listOf("/v1/extract/post", "/extract")) {
            if (cleaned.endsWith(suffix)) cleaned = cleaned.removeSuffix(suffix).trimEnd('/')
        }
        return cleaned.trimEnd('/')
    }

    fun normalizeFormat(raw: String?): String {
        val f = raw.orEmpty().trim().lowercase()
        return if (f.isNotEmpty()) f else "best"
    }

    fun formatLabel(format: String): String = when (format.lowercase()) {
        "best" -> "Otomatis (kualitas terbaik)"
        "2160" -> "2160p (4K)"
        "1440" -> "1440p (2K)"
        "1080" -> "1080p (Full HD)"
        "720" -> "720p (HD)"
        "480" -> "480p"
        "360" -> "360p"
        "audio", "m4a", "opus" -> "Audio (M4A)"
        "audio-aac" -> "Audio (AAC)"
        "audio-mp3", "mp3" -> "Audio (MP3)"
        else -> format
    }

    fun extensionForFormat(format: String): String = when (format.lowercase()) {
        "audio", "m4a", "opus" -> "m4a"
        "mp3" -> "mp3"
        else -> "mp4"
    }

    fun isAudioFormat(format: String): Boolean =
        format.lowercase() in listOf("audio", "m4a", "opus", "mp3")

    /* ---------- HMAC & headers ---------- */

    private fun hmacSha256(key: String, data: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(data.toByteArray(StandardCharsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    private fun buildHeaders(link: String, locale: String): Map<String, String> {
        val ts = System.currentTimeMillis().toString()
        val footer = hmacSha256(HMAC_KEY, link + locale + ts)
        return mapOf(
            "user-agent" to UA,
            "accept" to "application/json",
            "content-type" to "application/json",
            "accept-language" to locale,
            "g-timestamp" to ts,
            "g-footer" to footer,
            "g-api-version" to "2",
            "g-timezone" to "Asia/Jakarta",
            "x-no-error-toast" to "1",
            "origin" to ORIGIN,
            "referer" to REFERER
        )
    }

    /* ---------- Core request ---------- */

    private suspend fun requestExtract(link: String, locale: String): SnapResult = withContext(Dispatchers.IO) {
        val base = normalizeBaseUrl(null)
        val headers = buildHeaders(link, locale)
        val payload = JSONObject().put("link", link)

        val req = Request.Builder()
            .url("$base/v1/extract/post")
            .headers(okhttp3.Headers.Builder().apply { headers.forEach { (k,v) -> add(k,v) } }.build())
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            val json = parseJsonOrNull(raw)
            if (!res.isSuccessful) {
                val msg = json?.optString("message")?.takeIf { it.isNotEmpty() }
                    ?: json?.optString("detail")?.takeIf { it.isNotEmpty() }
                    ?: "HTTP ${res.code}"
                throw ApiException(res.code, msg, json)
            }
            val obj = json ?: throw ApiException(res.code, "invalid json response")
            @Suppress("UNCHECKED_CAST")
            parseResult(obj)
        }
    }

    /**
     * Ekstrak metadata video dari URL (YouTube didukung).
     */
    suspend fun extract(link: String, locale: String = DEFAULT_LOCALE): SnapResult =
        requestExtract(link, locale)

    /**
     * Pilih varian video terbaik sesuai kualitas yang diinginkan (contoh "720", "720p", "best").
     */
    fun pickVideo(result: SnapResult, quality: String?): SnapVariant? {
        val list = result.videos
        if (list.isEmpty()) return null
        val q = quality?.trim()?.lowercase().orEmpty()
        if (q in listOf("best", "")) return list.first()
        if (q.startsWith("audio")) return null
        val wanted = q.removeSuffix("p")
        // Hanya varian dengan resolusi yang dipilih. Jangan fallback ke resolusi lain.
        return list.firstOrNull({
            it.qualityLabel.lowercase().removeSuffix("p") == wanted ||
                it.quality?.toString()?.lowercase() == wanted
        })
    }

    /**
     * Unduh video ke berkas `dest`:
     * - URL YouTube -> ekstraksi via SnapAny, pilih varian, unduh `video_url` dengan `video_proxy_url` sebagai fallback.
     * - URL langsung non-YouTube -> unduh file langsung via HTTP.
     *
     * Mengembalikan [SnapDownloadResult] dengan file, title, dan format yang dipakai.
     */
    suspend fun downloadVideo(
        videoUrl: String,
        dest: File,
        format: String = "best",
        locale: String = DEFAULT_LOCALE,
        onProgress: (String) -> Unit = {}
    ): SnapDownloadResult = withContext(Dispatchers.IO) {
        dest.parentFile?.mkdirs()
        val cleanUrl = if (isYouTubeUrl(videoUrl)) normalizeYouTubeUrl(videoUrl) else videoUrl
        val chosenFormat = normalizeFormat(format)

        if (isYouTubeUrl(cleanUrl)) {
            var lastErr: Exception? = null
            // Coba dua kali: bila link hasil ekstraksi ditolak (403/kedaluwarsa), ambil link baru.
            repeat(2) { attempt ->
                onProgress("Mengambil metadata video lewat SnapAny...")
                val result = try {
                    extract(cleanUrl, locale)
                } catch (e: Exception) {
                    lastErr = e
                    return@repeat
                }

                if (isAudioFormat(chosenFormat)) {
                    val audio = result.audio
                    val audioCandidates = listOfNotNull(
                        audio?.proxyUrl?.takeIf { it.isNotBlank() },
                        audio?.url?.takeIf { it.isNotBlank() },
                        result.videos.firstOrNull()?.audioProxyUrl?.takeIf { it.isNotBlank() },
                        result.videos.firstOrNull()?.audioUrl?.takeIf { it.isNotBlank() }
                    ).distinct()
                    if (audioCandidates.isNotEmpty()) {
                        onProgress("Mengunduh audio...")
                        try {
                            downloadToFile(audioCandidates.first(), audioCandidates.drop(1).firstOrNull(), dest) { loaded, total ->
                                if (total > 0) onProgress("Mengunduh audio ${loaded * 100 / total}%")
                                else onProgress("Mengunduh audio ${formatSize(loaded)}...")
                            }
                            return@withContext SnapDownloadResult(
                                file = dest,
                                title = result.title.ifBlank { "Audio YouTube" },
                                actualFormat = chosenFormat,
                                site = result.site.ifBlank { null },
                                duration = result.duration
                            )
                        } catch (e: Exception) {
                            lastErr = e
                        }
                    }
                }

                val chosen = pickVideo(result, chosenFormat)
                if (chosen == null) {
                    val available = result.videos
                        .map { it.qualityLabel.ifBlank { it.quality?.toString().orEmpty() } }
                        .filter { it.isNotBlank() }
                        .distinct()
                    throw ApiException(
                        404,
                        "Resolusi ${formatLabel(chosenFormat)} tidak tersedia di video ini." +
                            if (available.isNotEmpty()) " Pilihan yang ada: ${available.joinToString(", ")}." else ""
                    )
                }

                // Hanya unduh varian resolusi yang dipilih (proxy dulu, lalu URL langsung).
                val urls = listOf(chosen.proxyUrl, chosen.url)
                    .filter { it.isNotBlank() }.distinct()
                if (urls.isEmpty()) {
                    lastErr = ApiException(404, "Tidak ada link video untuk resolusi yang dipilih.")
                    return@repeat
                }
                val label = chosen.qualityLabel.ifBlank { chosen.quality?.toString() ?: "best" }
                val ext = chosen.ext.takeIf { it.isNotEmpty() } ?: extensionForFormat(chosenFormat)
                val actualDest = if (dest.extension.isEmpty() && !dest.name.contains('.')) {
                    File(dest.parentFile, "${result.title.ifBlank { "media" }}.$ext")
                } else dest
                onProgress("Mengunduh video $label...")
                try {
                    downloadToFile(urls.first(), urls.drop(1).firstOrNull(), actualDest) { loaded, total ->
                        if (total > 0) onProgress("Mengunduh video $label ${loaded * 100 / total}%")
                        else onProgress("Mengunduh video $label ${formatSize(loaded)}...")
                    }
                    return@withContext SnapDownloadResult(
                        file = actualDest,
                        title = result.title.ifBlank { "Video YouTube" },
                        actualFormat = label,
                        site = result.site.ifBlank { null },
                        duration = result.duration
                    )
                } catch (e: Exception) {
                    lastErr = e
                }
                if (attempt == 0) onProgress("Link ditolak, mencoba ambil link baru...")
            }
            throw lastErr ?: ApiException(403, "Unduh gagal: semua link video ditolak (HTTP 403).")
        }

        // URL langsung (.mp4 / .webm / .mov)
        onProgress("Mengunduh video langsung...")
        downloadToFile(cleanUrl, null, dest) { loaded, total ->
            if (total > 0) onProgress("Mengunduh video ${loaded * 100 / total}%")
            else onProgress("Mengunduh video ${formatSize(loaded)}...")
        }
        return@withContext SnapDownloadResult(
            file = dest,
            title = dest.name.substringBeforeLast('.').ifBlank { "Video" },
            actualFormat = chosenFormat,
            site = null,
            duration = null
        )
    }

    /* ---------- Parsing ---------- */

    @Suppress("UNCHECKED_CAST")
    private fun parseResult(obj: JSONObject): SnapResult {
        val medias = (obj.optJSONArray("medias") ?: JSONArray()).toList().mapNotNull { v ->
            val o = v as? JSONObject ?: return@mapNotNull null
            normalizeMedia(o)
        }
        val videoMedia = medias.find { it.mediaType == "video" } ?: null
        val audioMedia = medias.find { it.mediaType == "audio" } ?: null

        return SnapResult(
            id = obj.optString("id").ifBlank { "" },
            site = obj.optString("site").ifBlank { "" },
            title = obj.optString("title").ifBlank { "" },
            postUrl = obj.optString("post_url").ifBlank { "" },
            author = obj.optString("author").takeIf { it.isNotEmpty() },
            overseas = if (obj.has("overseas") && !obj.isNull("overseas")) obj.optBoolean("overseas") else null,
            thumbnail = (videoMedia?.previewUrl ?: audioMedia?.previewUrl ?: obj.optString("thumbnail")).ifBlank { "" },
            duration = (videoMedia?.duration ?: audioMedia?.duration),
            videos = videoMedia?.videos ?: emptyList(),
            audio = audioMedia?.audio,
            subtitles = videoMedia?.subtitles ?: emptyList(),
            medias = medias
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun normalizeMedia(o: JSONObject): SnapMedia? {
        val variants = (o.optJSONArray("variants") ?: JSONArray()).toList().mapNotNull { v ->
            val vo = v as? JSONObject ?: return@mapNotNull null
            SnapVariant(
                quality = if (vo.has("quality") && !vo.isNull("quality")) vo.optInt("quality") else null,
                qualityLabel = vo.optString("quality_label").ifBlank {
                    vo.optString("quality").takeIf { q -> q.isNotEmpty() }?.let { "$it p" }.orEmpty()
                },
                fps = if (vo.has("fps") && !vo.isNull("fps")) vo.optInt("fps") else null,
                ext = vo.optString("video_ext").ifBlank { "mp4" },
                codec = vo.optString("video_codec").ifBlank { "" },
                filesize = if (vo.has("video_filesize") && !vo.isNull("video_filesize")) vo.optLong("video_filesize") else null,
                url = vo.optString("video_url").ifBlank { "" },
                proxyUrl = vo.optString("video_proxy_url").ifBlank { "" },
                audioUrl = vo.optString("audio_url").ifBlank { "" },
                audioExt = vo.optString("audio_ext").ifBlank { "" },
                audioCodec = vo.optString("audio_codec").ifBlank { "" },
                audioFilesize = if (vo.has("audio_filesize") && !vo.isNull("audio_filesize")) vo.optLong("audio_filesize") else null,
                audioProxyUrl = vo.optString("audio_proxy_url").ifBlank { "" }
            )
        }.sortedByDescending { it.quality ?: 0 }

        val subtitles = (o.optJSONArray("subtitles") ?: JSONArray()).toList().mapNotNull { s ->
            val so = s as? JSONObject ?: return@mapNotNull null
            val urls = (so.optJSONArray("urls") ?: JSONArray()).toList().mapNotNull { u ->
                val uo = u as? JSONObject ?: return@mapNotNull null
                SnapSubtitleUrl(uo.optString("url").ifBlank { "" }, uo.optString("format").ifBlank { "" })
            }.filter { it.url.isNotEmpty() }
            SnapSubtitle(
                so.optString("language_name").ifBlank { "" },
                so.optString("language_tag").ifBlank { "" },
                urls
            )
        }.filter { it.urls.isNotEmpty() }

        val audioObj = o.optJSONObject("audio")
        val audio = if (audioObj != null) {
            SnapAudio(
                url = audioObj.optString("url").ifBlank { o.optString("resource_url").ifBlank { "" } },
                proxyUrl = audioObj.optString("proxy_url").ifBlank { o.optString("resource_proxy_url").ifBlank { "" } }
            )
        } else null

        return SnapMedia(
            mediaType = o.optString("media_type").ifBlank { "video" },
            previewUrl = o.optString("preview_url").ifBlank { "" },
            duration = if (o.has("duration") && !o.isNull("duration")) o.optLong("duration") else null,
            resourceUrl = o.optString("resource_url").ifBlank { "" },
            resourceProxyUrl = o.optString("resource_proxy_url").ifBlank { "" },
            videos = variants,
            subtitles = subtitles,
            audio = audio
        )
    }

    private fun parseJsonOrNull(raw: String): JSONObject? =
        try { JSONObject(raw) } catch (_: Exception) { null }

    /* ---------- Download to file ---------- */

    /** Unduh `url` (dengan fallback) ke berkas `target`, mencoba beberapa variasi header. */
    private suspend fun downloadToFile(url: String, fallbackUrl: String?, target: File, onProgress: ((Long, Long) -> Unit)?) {
        val candidates = listOfNotNull(url, fallbackUrl).filter { it.isNotBlank() }.distinct()
        val headerSets = listOf(
            mapOf(
                "user-agent" to UA,
                "accept" to "*/*",
                "accept-language" to "en-US,en;q=0.9",
                "referer" to REFERER,
                "origin" to ORIGIN
            ),
            mapOf(
                "user-agent" to UA,
                "accept" to "*/*",
                "referer" to REFERER
            ),
            mapOf(
                "user-agent" to UA,
                "accept" to "*/*"
            )
        )
        var lastErr: Exception? = null
        for (u in candidates) {
            for (headers in headerSets) {
                try {
                    val builder = Request.Builder().url(u).get()
                    for ((k, v) in headers) builder.header(k, v)
                    http.newCall(builder.build()).execute().use { res ->
                        check(res.isSuccessful) {
                            val host = try { URI(u).host.orEmpty() } catch (_: Exception) { "" }
                            "Unduh gagal (HTTP ${res.code}${if (host.isNotEmpty()) " dari $host" else ""})"
                        }
                        val body = res.body ?: error("Body kosong")
                        val total = body.contentLength()
                        var loaded = 0L
                        val buf = ByteArray(64 * 1024)
                        body.byteStream().use { input ->
                            FileOutputStream(target).use { out ->
                                while (true) {
                                    val n = input.read(buf)
                                    if (n <= 0) break
                                    out.write(buf, 0, n)
                                    loaded += n
                                    onProgress?.invoke(loaded, total)
                                }
                            }
                        }
                    }
                    if (target.exists() && target.length() > 0L) return // sukses
                    lastErr = ApiException(0, "File hasil unduh kosong.")
                    try { target.delete() } catch (_: Exception) { }
                } catch (e: Exception) {
                    lastErr = e
                    try { if (target.exists()) target.delete() } catch (_: Exception) { }
                }
            }
        }
        throw lastErr ?: ApiException(0, "Download gagal tanpa keterangan.")
    }

    private fun org.json.JSONArray.toList(): List<Any?> =
        (0 until length()).map { opt(it) }

    private fun formatSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024
        if (kb < 1024) return "$kb KB"
        val mb = kb / 1024
        if (mb < 1024) return "$mb MB"
        return "${mb / 1024} GB"
    }
}
