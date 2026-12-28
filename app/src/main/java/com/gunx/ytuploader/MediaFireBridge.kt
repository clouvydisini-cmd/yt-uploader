package com.gunx.ytuploader

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Konfigurasi bridge diambil dari menu Pengaturan (tidak ditulis di kode). */
data class BridgeConfig(
    val listUrl: String,
    val dlcBaseUrl: String,
    val streamBaseUrl: String,
    val streamApiKey: String,
    val dlcApiKey: String
)

data class AddonItem(
    val id: String,
    val title: String,
    val description: String,
    val videoUrl: String,
    val thumbnailUrl: String?
)

/**
 * Port dari modul mediafire_bridge_kotlin: ambil daftar item, unduh video MP4 lewat stream job,
 * dan unduh thumbnail. Hanya item yang punya source video yang ditampilkan.
 */
object MediaFireBridge {

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    fun config(ctx: Context): BridgeConfig {
        val p = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        return BridgeConfig(
            listUrl = p.getString("addon_list_url", "").orEmpty().trim(),
            dlcBaseUrl = p.getString("addon_dlc_base_url", "").orEmpty().trim(),
            streamBaseUrl = p.getString("addon_stream_base_url", "").orEmpty().trim(),
            streamApiKey = p.getString("addon_stream_api_key", "").orEmpty().trim(),
            dlcApiKey = p.getString("addon_dlc_api_key", "").orEmpty().trim()
        )
    }

    /** Ambil daftar addon/skinpack, saring hanya yang punya source video. */
    suspend fun fetchAddons(ctx: Context): List<AddonItem> = withContext(Dispatchers.IO) {
        val cfg = config(ctx)
        require(cfg.listUrl.isNotBlank()) { "URL daftar addon belum diisi di Pengaturan" }
        val reqBuilder = Request.Builder().url(cfg.listUrl).get()
        if (cfg.dlcApiKey.isNotBlank()) {
            reqBuilder.addHeader("Authorization", "Bearer ${cfg.dlcApiKey}")
        }
        http.newCall(reqBuilder.build()).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            check(res.isSuccessful) { "HTTP ${res.code}: ${raw.take(200)}" }
            val root: Any = if (raw.trimStart().startsWith("[")) JSONArray(raw) else JSONObject(raw)
            extractItems(root).mapNotNull { parseItem(it) }
        }
    }

    /** Unduh video MP4 lewat stream job (submit + poll + download). */
    suspend fun downloadVideo(
        ctx: Context,
        item: AddonItem,
        dest: File,
        onProgress: (String) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        val cfg = config(ctx)
        require(cfg.streamBaseUrl.isNotBlank()) { "Stream Base URL belum diisi di Pengaturan" }
        require(cfg.streamApiKey.isNotBlank()) { "Stream API Key belum diisi di Pengaturan" }
        dest.parentFile?.mkdirs()

        onProgress("Mengirim job video...")
        val body = JSONObject()
            .put("url", item.videoUrl)
            .put("format", "mp4")
            .toString()
            .toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
        val req = Request.Builder()
            .url("${cfg.streamBaseUrl.trimEnd('/')}/download")
            .addHeader("Authorization", "Bearer ${cfg.streamApiKey}")
            .addHeader("Idempotency-Key", UUID.randomUUID().toString())
            .post(body)
            .build()

        var jobId = ""
        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            val json = runCatching { JSONObject(raw) }.getOrNull()
            if (!res.isSuccessful) {
                val code = json?.optString("code").orEmpty().ifBlank { "HTTP_${res.code}" }
                val msg = json?.optString("error").orEmpty().ifBlank { raw.take(200) }
                error("Stream gagal $code: $msg")
            }
            jobId = json?.optString("jobId").orEmpty().ifBlank {
                json?.optJSONObject("data")?.optString("jobId").orEmpty()
            }.ifBlank { error("jobId tidak ditemukan") }
        }
        check(jobId.isNotBlank()) { "jobId tidak ditemukan" }

        onProgress("Menunggu video siap...")
        var mp4Url: String? = null
        repeat(120) {
            delay(3_000L)
            val pollReq = Request.Builder()
                .url("${cfg.streamBaseUrl.trimEnd('/')}/download/$jobId")
                .addHeader("Authorization", "Bearer ${cfg.streamApiKey}")
                .get()
                .build()
            http.newCall(pollReq).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject()
                if (!res.isSuccessful) {
                    val code = json.optString("code").ifBlank { "HTTP_${res.code}" }
                    error("Stream gagal $code: ${json.optString("error", raw.take(200))}")
                }
                when (json.optString("status").uppercase()) {
                    "COMPLETED", "DONE" -> {
                        val url = json.optString("downloadUrl")
                        if (url.isNotBlank()) mp4Url = url
                    }
                    "FAILED", "ERROR" -> {
                        error("Job gagal [${json.optString("errorCode")}]: ${json.optString("error")}")
                    }
                }
            }
            if (mp4Url != null) return@repeat
        }
        val finalUrl = mp4Url ?: error("Timeout menunggu video siap")

        onProgress("Mengunduh video...")
        downloadToFile(finalUrl, dest, null) { loaded, total ->
            if (total > 0) onProgress("Mengunduh video ${loaded * 100 / total}%")
        }
        dest
    }

    /** Unduh thumbnail, null bila gagal. */
    suspend fun downloadThumbnail(ctx: Context, item: AddonItem, dest: File): File? =
        withContext(Dispatchers.IO) {
            val url = item.thumbnailUrl ?: return@withContext null
            try {
                dest.parentFile?.mkdirs()
                downloadToFile(url, dest, null)
                dest
            } catch (_: Exception) {
                null
            }
        }

    private fun downloadToFile(
        url: String,
        target: File,
        authHeader: String?,
        onProgress: ((Long, Long) -> Unit)? = null
    ) {
        val builder = Request.Builder().url(url).get()
        if (!authHeader.isNullOrBlank()) builder.addHeader("Authorization", authHeader)
        http.newCall(builder.build()).execute().use { res ->
            check(res.isSuccessful) { "Unduh gagal (HTTP ${res.code})" }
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
    }

    private fun extractItems(root: Any): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        when (root) {
            is JSONArray -> for (i in 0 until root.length()) {
                root.optJSONObject(i)?.let { out.add(it) }
            }
            is JSONObject -> {
                for (key in listOf("items", "data", "results", "addons", "list", "records", "content", "docs")) {
                    val v = root.opt(key) ?: continue
                    val found = extractItems(v)
                    if (found.isNotEmpty()) return found
                }
            }
        }
        return out
    }

    private fun parseItem(obj: JSONObject): AddonItem? {
        val data = obj.optJSONObject("data") ?: obj
        val available = data.optBoolean("available", true) && obj.optBoolean("available", true)
        if (!available) return null
        if (obj.has("hasVideo") && !obj.optBoolean("hasVideo", true)) return null
        if (data.has("hasVideo") && !data.optBoolean("hasVideo", true)) return null

        val videoUrl = firstNonBlank(
            data.optString("videoUrl"),
            data.optString("sourceMediaUrl"),
            data.optString("sourceVideoUrl"),
            obj.optString("videoUrl"),
            obj.optString("sourceMediaUrl"),
            obj.optString("sourceVideoUrl"),
            obj.optString("video"),
            obj.optString("source")
        ) ?: return null

        val id = firstNonBlank(
            obj.optString("id"),
            obj.optString("itemId"),
            obj.optString("uuid"),
            data.optString("id"),
            data.optString("itemId")
        ) ?: videoUrl.hashCode().toString()

        val titleMap = data.optJSONObject("titleMap") ?: obj.optJSONObject("titleMap")
        val descMap = data.optJSONObject("descriptionMap") ?: obj.optJSONObject("descriptionMap")
        val title = pickLocalized(titleMap)
            ?: firstNonBlank(obj.optString("title"), obj.optString("name"), data.optString("title"), data.optString("name"))
            ?: id
        val description = pickLocalized(descMap)
            ?: firstNonBlank(obj.optString("description"), data.optString("description"))
            ?: ""

        val panorama = firstNonBlank(obj.optString("panorama"), data.optString("panorama"))
        val imagesFirst = firstImage(obj) ?: firstImage(data)
        val thumbnailUrl = firstNonBlank(
            panorama,
            obj.optString("thumbnailUrl"),
            obj.optString("thumbnail"),
            data.optString("thumbnailUrl"),
            data.optString("thumbnail"),
            imagesFirst
        )

        return AddonItem(
            id = id,
            title = title,
            description = description,
            videoUrl = videoUrl,
            thumbnailUrl = thumbnailUrl
        )
    }

    private fun firstImage(obj: JSONObject): String? {
        val arr = obj.optJSONArray("images") ?: return null
        for (i in 0 until arr.length()) {
            val v = arr.optString(i)
            if (v.isNotBlank()) return v
        }
        return null
    }

    private fun pickLocalized(o: JSONObject?): String? {
        if (o == null) return null
        for (k in listOf("id", "en")) {
            val v = o.optString(k)
            if (v.isNotBlank()) return v
        }
        val keys = o.keys()
        while (keys.hasNext()) {
            val v = o.optString(keys.next())
            if (v.isNotBlank()) return v
        }
        return null
    }

    private fun firstNonBlank(vararg values: String?): String? =
        values.firstOrNull { !it.isNullOrBlank() }?.trim()
}
