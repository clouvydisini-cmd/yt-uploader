package com.gunx.ytuploader

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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
    val thumbnailUrl: String?,
    val category: String,
    val packageUrl: String? = null,
    val packageVariant: String? = null,
    val packageExt: String = "bin",
    val packageFileName: String = ""
)

/**
 * Port dari modul mediafire_bridge_kotlin: ambil daftar item, saring kategori
 * (addon / resourcepack / worldpack) + status tersedia + punya source video,
 * lalu unduh file paket utama (DLC), thumbnail, dan video MP4.
 */
object MediaFireBridge {

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    private val allowedCategories = mapOf(
        "addon" to "addon",
        "addons" to "addon",
        "resourcepack" to "resourcepack",
        "resourcepacks" to "resourcepack",
        "worldpack" to "worldpack",
        "worldpacks" to "worldpack"
    )

    private val categoryKeys = listOf(
        "category", "categoryName", "categorySlug", "categories",
        "type", "kind", "contentType", "itemType", "tags", "tag", "group", "section"
    )

    private val blockedStatuses = setOf(
        "unavailable", "inactive", "disabled", "hidden", "draft", "deleted", "removed",
        "archived", "comingsoon", "pending", "processing", "rejected", "banned", "suspended",
        "soldout", "outofstock", "notavailable", "unreleased", "blocked", "queued",
        "failed", "error", "private", "trash", "trashed", "expired", "offline", "closed"
    )

    private val trueBooleans = setOf("true", "1", "yes", "ya", "y", "on", "active", "available", "enabled")
    private val falseBooleans = setOf("false", "0", "no", "tidak", "n", "off", "inactive", "unavailable", "disabled")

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

    /** Ambil daftar addon/resourcepack/worldpack yang tersedia dan punya source video. */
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

    /** Unduh file paket utama dari endpoint DLC (atau URL paket langsung). */
    suspend fun downloadPackage(
        ctx: Context,
        item: AddonItem,
        dest: File,
        onProgress: (String) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        val cfg = config(ctx)
        dest.parentFile?.mkdirs()
        val direct = item.packageUrl?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        val url = if (direct != null) {
            direct
        } else {
            require(cfg.dlcBaseUrl.isNotBlank()) { "DLC Base URL belum diisi di Pengaturan" }
            val builder = "${cfg.dlcBaseUrl.trimEnd('/')}/dlc".toHttpUrlOrNull()?.newBuilder()
                ?: error("DLC Base URL tidak valid")
            builder.addPathSegment(item.id)
            builder.addPathSegment("download")
            item.packageVariant?.takeIf { it.isNotBlank() }?.let { builder.addQueryParameter("variant", it) }
            builder.build().toString()
        }
        val auth = cfg.dlcApiKey.takeIf { it.isNotBlank() }?.let { "Bearer $it" }
        onProgress("Mengunduh file paket ${item.packageFileName}...")
        downloadToFile(url, dest, auth) { loaded, total ->
            if (total > 0) onProgress("Mengunduh paket ${loaded * 100 / total}%")
        }
        dest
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
        if (!isItemAvailable(obj, data)) return null

        val category = parseCategory(obj, data) ?: return null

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
            data.optString("itemId"),
            data.optString("uuid")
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

        // File paket utama: URL langsung bila ada, atau lewat endpoint DLC + variant.
        val packageUrl = firstNonBlank(
            data.optString("packageUrl"),
            data.optString("packageDownloadUrl"),
            data.optString("packageFileUrl"),
            data.optString("mainFileUrl"),
            data.optString("dlcUrl"),
            data.optString("downloadUrl"),
            obj.optString("packageUrl"),
            obj.optString("packageDownloadUrl"),
            obj.optString("packageFileUrl"),
            obj.optString("mainFileUrl"),
            obj.optString("dlcUrl"),
            obj.optString("downloadUrl")
        )
        val variants = extractDownloadVariants(data, obj)
        val explicitVariant = firstNonBlank(
            data.optString("variant"),
            data.optString("defaultVariant"),
            data.optString("selectedVariant"),
            data.optString("packageVariant"),
            obj.optString("variant"),
            obj.optString("defaultVariant"),
            obj.optString("selectedVariant"),
            obj.optString("packageVariant")
        )
        val packageVariant = pickVariant(category, variants, explicitVariant)

        val originalName = firstNonBlank(
            data.optString("packageFileName"),
            data.optString("fileName"),
            data.optString("filename"),
            obj.optString("packageFileName"),
            obj.optString("fileName"),
            obj.optString("filename")
        )
        val ext = firstNonBlank(
            extFromVariant(packageVariant),
            extOf(originalName),
            extOf(packageUrl),
            defaultExt(category)
        ) ?: "bin"
        val baseName = originalName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
            ?: safeFileName(title)
        val packageFileName = if (originalName != null && originalName.contains('.')) {
            safeFileName(originalName)
        } else {
            "$baseName.$ext"
        }

        return AddonItem(
            id = id,
            title = title,
            description = description,
            videoUrl = videoUrl,
            thumbnailUrl = thumbnailUrl,
            category = category,
            packageUrl = packageUrl,
            packageVariant = packageVariant,
            packageExt = ext,
            packageFileName = packageFileName
        )
    }

    /** Status tersedia: tolak item yang tidak tersedia / nonaktif / belum rilis. */
    private fun isItemAvailable(obj: JSONObject, data: JSONObject): Boolean {
        for (o in listOf(obj, data)) {
            for (k in listOf("hasVideo", "hasSourceVideo")) {
                if (boolValue(o, k) == false) return false
            }
            for (k in listOf(
                "unavailable", "isUnavailable", "disabled", "isDisabled", "hidden", "isHidden",
                "deleted", "isDeleted", "removed", "isRemoved", "archived", "isArchived",
                "comingSoon", "isComingSoon", "soldOut", "isSoldOut", "outOfStock", "isOutOfStock",
                "takenDown", "isTakenDown", "blocked", "isBlocked", "suspended", "isSuspended",
                "banned", "isBanned"
            )) {
                if (boolValue(o, k) == true) return false
            }
            for (k in listOf(
                "available", "isAvailable", "active", "isActive", "enabled", "isEnabled",
                "published", "isPublished", "live", "isLive", "ready", "isReady",
                "approved", "isApproved"
            )) {
                if (boolValue(o, k) == false) return false
            }
            for (k in listOf(
                "status", "availability", "state", "publishStatus", "moderationStatus",
                "reviewStatus", "itemStatus", "lifecycleStatus"
            )) {
                val raw = o.optString(k).trim().lowercase().replace(Regex("[^a-z0-9]"), "")
                if (raw.isNotEmpty() && raw in blockedStatuses) return false
            }
        }
        return true
    }

    private fun boolValue(o: JSONObject, key: String): Boolean? {
        if (!o.has(key) || o.isNull(key)) return null
        return when (val v = o.opt(key)) {
            is Boolean -> v
            is Number -> v.toInt() != 0
            is String -> when (v.trim().lowercase()) {
                in trueBooleans -> true
                in falseBooleans -> false
                else -> null
            }
            else -> null
        }
    }

    /** Kategori wajib salah satu: addon, resourcepack, worldpack. */
    private fun parseCategory(obj: JSONObject, data: JSONObject): String? {
        val raw = mutableListOf<String>()
        for (o in listOf(obj, data)) {
            for (k in categoryKeys) {
                if (o.has(k) && !o.isNull(k)) collectCategoryValues(o.opt(k), raw)
            }
            for ((k, cat) in listOf(
                "isAddon" to "addon", "isAddons" to "addon",
                "isResourcePack" to "resourcepack", "isResourcepack" to "resourcepack",
                "isWorldPack" to "worldpack", "isWorldpack" to "worldpack"
            )) {
                if (boolValue(o, k) == true) raw.add(cat)
            }
        }
        for (value in raw) {
            val norm = value.lowercase().replace(Regex("[^a-z0-9]"), "")
            allowedCategories[norm]?.let { return it }
        }
        return null
    }

    private fun collectCategoryValues(v: Any?, out: MutableList<String>) {
        when (v) {
            null, JSONObject.NULL -> {}
            is String -> if (v.isNotBlank()) out.add(v.trim())
            is JSONArray -> for (i in 0 until v.length()) collectCategoryValues(v.opt(i), out)
            is JSONObject -> {
                var found = false
                for (k in listOf("name", "slug", "id", "title", "label", "code", "key", "value")) {
                    val x = v.opt(k)
                    if (x is String && x.isNotBlank()) {
                        out.add(x.trim())
                        found = true
                    }
                }
                if (!found) {
                    val keys = v.keys()
                    while (keys.hasNext()) {
                        val x = v.opt(keys.next())
                        if (x is String && x.isNotBlank()) out.add(x.trim())
                    }
                }
            }
            else -> out.add(v.toString())
        }
    }

    private fun extractDownloadVariants(vararg objs: JSONObject): List<String> {
        val out = mutableListOf<String>()
        for (o in objs) {
            val arr = o.optJSONArray("downloadVariants") ?: continue
            for (i in 0 until arr.length()) {
                val v = arr.opt(i)
                val s = when (v) {
                    is String -> v
                    is JSONObject -> firstNonBlank(
                        v.optString("variant"), v.optString("name"),
                        v.optString("fileName"), v.optString("url")
                    ).orEmpty()
                    else -> v?.toString().orEmpty()
                }
                if (s.isNotBlank()) out.add(s.trim())
            }
            if (out.isNotEmpty()) break
        }
        return out
    }

    private fun pickVariant(category: String, variants: List<String>, explicit: String?): String? {
        if (!explicit.isNullOrBlank()) return explicit
        if (variants.isEmpty()) return null
        val preferred = defaultExt(category)
        return variants.firstOrNull { extOf(it).equals(preferred, true) } ?: variants.first()
    }

    private fun defaultExt(category: String): String = when (category) {
        "addon" -> "mcaddon"
        "resourcepack" -> "mcpack"
        "worldpack" -> "mcworld"
        else -> "bin"
    }

    private fun extFromVariant(variant: String?): String? {
        if (variant.isNullOrBlank()) return null
        val e = extOf(variant)
        if (!e.isNullOrBlank()) return e
        val cleaned = variant.lowercase().replace(Regex("[^a-z0-9]"), "")
        return cleaned.takeIf { it.length in 2..8 }
    }

    private fun extOf(name: String?): String? {
        if (name.isNullOrBlank()) return null
        val base = name.substringBefore('?').substringAfterLast('/')
        if (!base.contains('.')) return null
        val e = base.substringAfterLast('.').lowercase().replace(Regex("[^a-z0-9]"), "")
        return e.takeIf { it.isNotBlank() }
    }

    private fun safeFileName(name: String): String {
        val cleaned = name.trim().replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
        return cleaned.take(120).ifBlank { "addon_package" }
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
