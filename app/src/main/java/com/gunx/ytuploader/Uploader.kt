package com.gunx.ytuploader

import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

object Uploader {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val JSON = "application/json; charset=UTF-8".toMediaType()

    class UploadException(message: String) : IOException(message)

    /**
     * Unduh file video dari link langsung ke [dest].
     * Hasil: Pair(mime, ukuran file).
     */
    fun download(url: String, dest: File, onProgress: (Long, Long) -> Unit): Pair<String, Long> {
        // Link halaman MediaFire diubah dulu ke link unduhan langsung.
        val direct = MediaFireApi.resolveDownloadUrl(url)
        val req = Request.Builder()
            .url(direct)
            .header("User-Agent", "Mozilla/5.0")
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw UploadException("Gagal mengunduh (HTTP ${resp.code})")
            }
            val body = resp.body ?: throw UploadException("Respons unduhan kosong")
            val mime = body.contentType()?.toString() ?: "video/mp4"
            if (mime.contains("text/html") || mime.contains("application/json")) {
                throw UploadException("Link bukan file video langsung")
            }

            val total = body.contentLength()
            dest.outputStream().use { out ->
                body.byteStream().use { input ->
                    val buf = ByteArray(256 * 1024)
                    var done = 0L
                    var last = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n == -1) break
                        out.write(buf, 0, n)
                        done += n
                        if (done - last > 512 * 1024 || done == total) {
                            last = done
                            onProgress(done, total)
                        }
                    }
                }
            }
            val finalMime = if (mime.startsWith("video/")) mime else "video/mp4"
            return Pair(finalMime, dest.length())
        }
    }

    /**
     * Upload video dengan resumable upload satu kali kirim.
     * Hasil: video ID YouTube.
     */
    fun upload(
        accessToken: String,
        file: File,
        mime: String,
        title: String,
        description: String,
        privacy: String,
        onProgress: (Long, Long) -> Unit
    ): String {
        val size = file.length()
        val metadata = JSONObject()
            .put(
                "snippet",
                JSONObject()
                    .put("title", title)
                    .put("description", description)
                    .put("categoryId", "22")
            )
            .put(
                "status",
                JSONObject()
                    .put("privacyStatus", privacy)
                    .put("selfDeclaredMadeForKids", false)
            )
            .toString()

        // Coba beberapa host resmi Google bila DNS host utama gagal di jaringan seluler.
        val hosts = listOf("www.googleapis.com", "youtube.googleapis.com", "googleapis.com")
        var uploadUrl: String? = null
        var lastNetError: Exception? = null
        for (host in hosts) {
            val initReq = Request.Builder()
                .url("https://$host/upload/youtube/v3/videos?uploadType=resumable&part=snippet,status")
                .header("Authorization", "Bearer $accessToken")
                .header("X-Upload-Content-Length", size.toString())
                .header("X-Upload-Content-Type", mime)
                .post(metadata.toRequestBody(JSON))
                .build()
            try {
                uploadUrl = client.newCall(initReq).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw UploadException("Gagal memulai upload (HTTP ${resp.code}): ${resp.body?.string().orEmpty()}")
                    }
                    resp.header("Location") ?: throw UploadException("Server tidak memberi alamat upload")
                }
                break
            } catch (e: java.net.UnknownHostException) {
                lastNetError = e
            } catch (e: java.net.ConnectException) {
                lastNetError = e
            }
        }
        val finalUploadUrl: String = uploadUrl ?: throw UploadException(
            "Tidak bisa terhubung ke server YouTube (${lastNetError?.message.orEmpty()}). " +
                "Periksa koneksi internet, nanti antrian dicoba lagi otomatis."
        )

        val body = object : RequestBody() {
            override fun contentType(): MediaType? = mime.toMediaTypeOrNull()
            override fun contentLength(): Long = size

            override fun writeTo(sink: BufferedSink) {
                file.inputStream().use { input ->
                    val buf = ByteArray(256 * 1024)
                    var done = 0L
                    var last = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n == -1) break
                        sink.write(buf, 0, n)
                        done += n
                        if (done - last > 512 * 1024 || done == size) {
                            last = done
                            onProgress(done, size)
                        }
                    }
                }
            }
        }

        val putReq = Request.Builder()
            .url(finalUploadUrl)
            .header("Authorization", "Bearer $accessToken")
            .put(body)
            .build()

        client.newCall(putReq).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw UploadException("Upload gagal (HTTP ${resp.code}): $text")
            }
            val id = JSONObject(text).optString("id")
            if (id.isEmpty()) {
                throw UploadException("ID video tidak ditemukan di respons: $text")
            }
            return id
        }
    }

    /** Ambil jumlah tayangan (viewCount) untuk daftar videoId. Hasil: map videoId -> views. */
    fun fetchViewCounts(accessToken: String, videoIds: List<String>): Map<String, Long> {
        val result = mutableMapOf<String, Long>()
        if (videoIds.isEmpty()) return result
        val chunks = videoIds.distinct().chunked(50)
        for (chunk in chunks) {
            val ids = chunk.joinToString(",")
            val req = Request.Builder()
                .url("https://www.googleapis.com/youtube/v3/videos?part=statistics&id=$ids")
                .header("Authorization", "Bearer $accessToken")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val text = resp.body?.string().orEmpty()
                try {
                    val json = org.json.JSONObject(text)
                    val items = json.optJSONArray("items") ?: return@use
                    for (i in 0 until items.length()) {
                        val o = items.getJSONObject(i)
                        val id = o.optString("id")
                        val stats = o.optJSONObject("statistics")
                        val views = stats?.optString("viewCount")?.toLongOrNull() ?: 0L
                        if (id.isNotEmpty()) result[id] = views
                    }
                } catch (_: Exception) {
                }
            }
        }
        return result
    }

    /** Upload thumbnail untuk video yang sudah diunggah. */
    fun uploadThumbnail(accessToken: String, videoId: String, file: File): Boolean {
        val ext = file.name.substringAfterLast('.', "").lowercase()
        val mime = if (ext == "jpg" || ext == "jpeg") "image/jpeg" else "image/png"
        val body = file.asRequestBody(mime.toMediaTypeOrNull())
        val req = Request.Builder()
            .url("https://www.googleapis.com/upload/youtube/v3/thumbnails/set?videoId=$videoId&uploadType=media")
            .header("Authorization", "Bearer $accessToken")
            .post(body)
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                val err = resp.body?.string().orEmpty()
                throw UploadException("Thumbnail gagal (HTTP ${resp.code}): $err")
            }
            return true
        }
    }
}
