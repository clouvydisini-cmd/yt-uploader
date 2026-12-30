package com.gunx.ytuploader

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/** Konfigurasi bridge/API yang disimpan di Pengaturan (tanpa hardcode kredensial). */
data class BridgeConfig(
    val listUrl: String,
    val dlcBaseUrl: String,
    val streamFormat: String,
    val dlcApiKey: String,
    val dlcLang: String = MineIdClient.DEFAULT_LANG
)

data class AddonItem(
    val id: String,
    val title: String,
    val description: String,
    val videoUrl: String,
    val thumbnailUrl: String?,
    val thumbnailOptions: List<String> = emptyList(),
    val category: String,
    val packageUrl: String? = null,
    val packageVariant: String? = null,
    val packageExt: String = "mcaddon",
    val packageFileName: String = "",
    val creator: String? = null,
    val price: Long? = null,
    val fileSizeBytes: Long? = null,
    val versionRange: String? = null,
    val hasKeys: Boolean = false
) {
    val videoIsYouTube: Boolean get() = SnapAnyApi.isYouTubeUrl(videoUrl)
}

data class AddonPage(val items: List<AddonItem>, val hasMore: Boolean)

/**
 * Penghubung daftar DLC (MineID API / custom JSON list) dengan SnapAny Downloader API.
 *
 * Perbaikan utama dari versi sebelumnya:
 * - Memakai endpoint asli MineID (`/catalog` atau `/search` lalu `/detail/{id}`) agar `videoUrl`,
 *   `downloadVariants`, `description`, `packType`, dan `panorama` benar-benar terbaca.
 * - Downloader YouTube memakai `SnapAnyApi` (https://api.snapany.com) —
 *   tanpa API key pengguna, tanpa polling, unduh langsung dari `video_url` / `video_proxy_url`.
 * - Mendukung kategori MineID: `addon`, `texture` / `resourcepack`, `world` / `worldpack`, `mashup`.
 * - Memperbaiki bug `extFromVariant("default")` yang sebelumnya menghasilkan ekstensi `.default`.
 * - Tidak menyertakan dekripsi DRM atau bypass flag berbayar Marketplace.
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
        "texture" to "resourcepack",
        "texturepack" to "resourcepack",
        "texturepacks" to "resourcepack",
        "worldpack" to "worldpack",
        "worldpacks" to "worldpack",
        "world" to "worldpack",
        "worlds" to "worldpack",
        "mashup" to "mashup",
        "mashups" to "mashup"
    )

    private val knownExtensions = setOf("mcaddon", "mcpack", "mcworld", "zip", "mctemplate")

    private val categoryKeys = listOf(
        "category", "categoryName", "categorySlug", "categories",
        "type", "packType", "kind", "contentType", "itemType", "tags", "tag", "group", "section"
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
        val rawDlcBase = p.getString("addon_dlc_base_url", "").orEmpty().trim()
        val rawFormat = p.getString("snapany_format", "best").orEmpty()
        return BridgeConfig(
            listUrl = p.getString("addon_list_url", "").orEmpty().trim(),
            dlcBaseUrl = MineIdClient.normalizeBaseUrl(rawDlcBase),
            streamFormat = SnapAnyApi.normalizeFormat(rawFormat),
            dlcApiKey = p.getString("addon_dlc_api_key", "").orEmpty().trim(),
            dlcLang = MineIdClient.normalizeLang(p.getString("addon_dlc_lang", ""))
        )
    }

    /**
     * Ambil daftar item yang tersedia & punya `videoUrl`.
     * - Jika `listUrl` kosong -> gunakan `MineIdClient` (`/catalog` or `/search` + `/detail/{id}`).
     * - Jika `listUrl` diisi manual -> baca JSON dari URL tersebut.
     */
    suspend fun fetchAddons(
        ctx: Context,
        query: String? = null,
        typeFilter: String? = null,
        page: Int = 1,
        limit: Int = 20,
        onStatus: ((String) -> Unit)? = null
    ): AddonPage = withContext(Dispatchers.IO) {
        val cfg = config(ctx)
        if (cfg.listUrl.isNotBlank()) {
            onStatus?.invoke("Memuat dari URL daftar custom...")
            return@withContext AddonPage(fetchFromCustomListUrl(cfg, query), hasMore = false)
        }

        val mineIdType = typeFilter?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "all" }
        onStatus?.invoke("Memuat katalog MineID...")
        val allSummaries = MineIdClient.catalog(
            baseUrl = cfg.dlcBaseUrl,
            apiKey = cfg.dlcApiKey,
            query = query,
            type = mineIdType,
            availability = "available",
            onlyReady = true,
            showSkins = false,
            sort = "newest",
            page = page,
            limit = limit,
            lang = cfg.dlcLang
        )
        val hasMore = allSummaries.size >= limit
        // Katalog "Semua" juga berisi SkinPack; hanya proses kategori yang didukung.
        val summaries = allSummaries.filter { s ->
            val raw = firstNonBlank(s.packType, s.type, s.category)
            raw != null && normalizeCategory(raw) != null
        }
        if (summaries.isEmpty()) return@withContext AddonPage(emptyList(), hasMore)

        onStatus?.invoke("Mengambil detail & source video (${summaries.size} item)...")
        val gate = Semaphore(6)
        val items = coroutineScope {
            summaries.map { summary ->
                async {
                    gate.withPermit {
                        runCatching {
                            val detail = MineIdClient.getDlcDetail(
                                id = summary.id,
                                baseUrl = cfg.dlcBaseUrl,
                                apiKey = cfg.dlcApiKey,
                                lang = cfg.dlcLang
                            )
                            addonFromMineIdDetail(detail)
                        }.getOrNull()
                    }
                }
            }.awaitAll().filterNotNull()
        }
        AddonPage(items, hasMore)
    }

    private fun fetchFromCustomListUrl(cfg: BridgeConfig, query: String?): List<AddonItem> {
        val reqBuilder = Request.Builder().url(cfg.listUrl).get()
        if (cfg.dlcApiKey.isNotBlank()) {
            reqBuilder.addHeader("Authorization", "Bearer ${cfg.dlcApiKey}")
        }
        http.newCall(reqBuilder.build()).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            check(res.isSuccessful) { "HTTP ${res.code}: ${raw.take(200)}" }
            val root: Any = if (raw.trimStart().startsWith("[")) JSONArray(raw) else JSONObject(raw)
            val items = extractItems(root).mapNotNull { parseCustomItem(it) }
            val q = query?.trim().orEmpty()
            if (q.isEmpty()) return items
            // Cari di seluruh item daftar custom, bukan hanya yang sudah dimuat di layar.
            return items.filter { item ->
                item.title.contains(q, ignoreCase = true) ||
                    item.description.contains(q, ignoreCase = true) ||
                    item.creator?.contains(q, ignoreCase = true) == true
            }
        }
    }

    suspend fun addonFromMineIdDetail(detail: MineIdClient.DlcDetail): AddonItem? {
        val rawCategory = firstNonBlank(detail.packType, detail.type, detail.category) ?: return null
        val category = normalizeCategory(rawCategory) ?: return null
        val videoUrl = detail.videoUrl?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return null

        val variant = pickMineIdVariant(detail.downloadVariants)
        val ext = defaultExt(category)
        val packageFileName = "${safeFileName(detail.title)}.$ext"
        val thumbOptions = linkedSetOf<String>()
        detail.panorama?.takeIf { it.startsWith("http") }?.let { thumbOptions.add(it) }
        detail.thumbnail?.takeIf { it.startsWith("http") }?.let { thumbOptions.add(it) }
        detail.images.forEach { if (it.startsWith("http")) thumbOptions.add(it) }
        detail.packIcon?.takeIf { it.startsWith("http") }?.let { thumbOptions.add(it) }
        val thumb = thumbOptions.firstOrNull()

        // Ambil URL file paket langsung dari endpoint /direct (jika tersedia).
        val packageUrl = try {
            val direct = MineIdClient.getDirectSpec(id = detail.id, variant = variant)
            direct.files.firstOrNull()?.url?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        } catch (_: Exception) {
            null
        }

        return AddonItem(
            id = detail.id,
            title = detail.title,
            description = detail.description,
            videoUrl = videoUrl,
            thumbnailUrl = thumb,
            thumbnailOptions = thumbOptions.toList(),
            category = category,
            packageUrl = packageUrl,
            packageVariant = variant,
            packageExt = ext,
            packageFileName = packageFileName,
            creator = detail.creator,
            price = detail.price,
            fileSizeBytes = detail.fileSizeBytes,
            versionRange = MineIdClient.formatMinecraftVersion(detail.minMinecraftVersion, detail.maxMinecraftVersion),
            hasKeys = detail.hasKeys
        )
    }

    /**
     * Unduh file paket langsung jika item menyediakan `packageUrl` HTTP/HTTPS yang tidak terenkripsi.
     * Tidak melakukan dekripsi DRM atau modifikasi flag lisensi Marketplace.
     */
    suspend fun downloadPackage(
        ctx: Context,
        item: AddonItem,
        dest: File,
        onProgress: (String) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        val cfg = config(ctx)
        val direct = item.packageUrl?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            ?: error("Tidak ada URL file paket langsung (unencrypted) untuk item ini. Dekripsi DRM Marketplace tidak didukung — gunakan file paket milikmu sendiri atau lanjutkan tanpa upload paket.")
        dest.parentFile?.mkdirs()
        val auth = cfg.dlcApiKey.takeIf { it.isNotBlank() }?.let { "Bearer $it" }
        onProgress("Mengunduh file paket ${item.packageFileName}...")
        downloadToFile(direct, dest, auth) { loaded, total ->
            if (total > 0) onProgress("Mengunduh paket ${loaded * 100 / total}%")
        }
        dest
    }

    /** Unduh file paket langsung dari URL (dipakai worker latar belakang). */
    suspend fun downloadPackageUrl(
        ctx: Context,
        packageUrl: String,
        dest: File,
        fileName: String,
        onProgress: (String) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        val cfg = config(ctx)
        val direct = packageUrl.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            ?: error("URL file paket tidak valid")
        dest.parentFile?.mkdirs()
        val auth = cfg.dlcApiKey.takeIf { it.isNotBlank() }?.let { "Bearer $it" }
        onProgress("Mengunduh file paket $fileName...")
        downloadToFile(direct, dest, auth) { loaded, total ->
            if (total > 0) onProgress("Mengunduh paket ${loaded * 100 / total}%")
        }
        dest
    }

    /** Unduh gambar thumbnail dari URL langsung, kembalikan true bila berhasil. */
    suspend fun downloadThumbnailUrl(url: String, dest: File): Boolean =
        withContext(Dispatchers.IO) {
            try {
                dest.parentFile?.mkdirs()
                downloadToFile(url, dest, null)
                dest.exists() && dest.length() > 0L
            } catch (_: Exception) {
                false
            }
        }

    /**
     * Unduh video ke `dest`:
     * - URL YouTube -> gunakan `SnapAnyApi` (ekstraksi via https://api.snapany.com, unduh langsung)
     * - URL langsung non-YouTube -> unduh file video langsung via HTTP
     */
    suspend fun downloadVideo(
        ctx: Context,
        item: AddonItem,
        dest: File,
        formatOverride: String? = null,
        onProgress: (String) -> Unit = {}
    ): File = downloadVideoUrl(
        ctx = ctx,
        videoUrl = item.videoUrl,
        dest = dest,
        formatOverride = formatOverride,
        onProgress = onProgress
    )

    suspend fun downloadVideoUrl(
        ctx: Context,
        videoUrl: String,
        dest: File,
        formatOverride: String? = null,
        onProgress: (String) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        val cfg = config(ctx)
        dest.parentFile?.mkdirs()
        val format = SnapAnyApi.normalizeFormat(formatOverride ?: cfg.streamFormat)

        if (SnapAnyApi.isYouTubeUrl(videoUrl)) {
            return@withContext SnapAnyApi.downloadVideo(
                videoUrl = videoUrl,
                dest = dest,
                format = format,
                locale = SnapAnyApi.DEFAULT_LOCALE,
                onProgress = onProgress
            ).file
        }

        // URL langsung (.mp4 / .webm / .mov)
        onProgress("Mengunduh video langsung...")
        downloadToFile(videoUrl, dest, null) { loaded, total ->
            if (total > 0) {
                onProgress("Mengunduh video ${loaded * 100 / total}%")
            } else {
                onProgress("Mengunduh video ${MineIdClient.formatSize(loaded)}...")
            }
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

    private fun parseCustomItem(obj: JSONObject): AddonItem? {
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
        val thumbOpts = linkedSetOf<String>()
        panorama?.let { if (it.startsWith("http")) thumbOpts.add(it) }
        for (v in listOf(obj.optString("thumbnailUrl"), obj.optString("thumbnail"),
                         data.optString("thumbnailUrl"), data.optString("thumbnail"))) {
            if (v.startsWith("http")) thumbOpts.add(v)
        }
        allImages(obj).forEach { thumbOpts.add(it) }
        allImages(data).forEach { thumbOpts.add(it) }
        val thumbnailUrl = thumbOpts.firstOrNull()

        val packageUrl = firstNonBlank(
            data.optString("packageUrl"),
            data.optString("packageDownloadUrl"),
            data.optString("packageFileUrl"),
            data.optString("mainFileUrl"),
            obj.optString("packageUrl"),
            obj.optString("packageDownloadUrl"),
            obj.optString("packageFileUrl"),
            obj.optString("mainFileUrl")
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
        ) ?: "mcaddon"
        val baseName = originalName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
            ?: safeFileName(title)
        val packageFileName = if (originalName != null && originalName.contains('.')) {
            safeFileName(originalName)
        } else {
            "$baseName.$ext"
        }

        val price = when {
            data.has("price") && !data.isNull("price") -> data.optLong("price")
            obj.has("price") && !obj.isNull("price") -> obj.optLong("price")
            else -> null
        }
        val sizeBytes = when {
            data.has("fileSizeBytes") && !data.isNull("fileSizeBytes") -> data.optLong("fileSizeBytes")
            obj.has("fileSizeBytes") && !obj.isNull("fileSizeBytes") -> obj.optLong("fileSizeBytes")
            else -> null
        }
        val verRange = MineIdClient.formatMinecraftVersion(
            firstNonBlank(data.optString("minMinecraftVersion"), obj.optString("minMinecraftVersion")),
            firstNonBlank(data.optString("maxMinecraftVersion"), obj.optString("maxMinecraftVersion"))
        )

        return AddonItem(
            id = id,
            title = title,
            description = description,
            videoUrl = videoUrl,
            thumbnailUrl = thumbnailUrl,
            thumbnailOptions = thumbOpts.toList(),
            category = category,
            packageUrl = packageUrl,
            packageVariant = packageVariant,
            packageExt = ext,
            packageFileName = packageFileName,
            creator = firstNonBlank(data.optString("creator"), obj.optString("creator")),
            price = price,
            fileSizeBytes = sizeBytes,
            versionRange = verRange,
            hasKeys = boolValue(data, "hasKeys") == true || boolValue(obj, "hasKeys") == true
        )
    }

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

    internal fun normalizeCategory(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val norm = raw.lowercase().replace(Regex("[^a-z0-9]"), "")
        return allowedCategories[norm]
    }

    private fun parseCategory(obj: JSONObject, data: JSONObject): String? {
        val raw = mutableListOf<String>()
        for (o in listOf(obj, data)) {
            for (k in categoryKeys) {
                if (o.has(k) && !o.isNull(k)) collectCategoryValues(o.opt(k), raw)
            }
            for ((k, cat) in listOf(
                "isAddon" to "addon", "isAddons" to "addon",
                "isResourcePack" to "resourcepack", "isResourcepack" to "resourcepack",
                "isTexturePack" to "resourcepack", "isWorldPack" to "worldpack",
                "isWorldpack" to "worldpack", "isMashup" to "mashup"
            )) {
                if (boolValue(o, k) == true) raw.add(cat)
            }
        }
        for (value in raw) {
            normalizeCategory(value)?.let { return it }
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
                        v.optString("id"), v.optString("key"),
                        v.optString("variant"), v.optString("label"),
                        v.optString("name"), v.optString("fileName"),
                        v.optString("url")
                    ).orEmpty()
                    else -> v?.toString().orEmpty()
                }
                if (s.isNotBlank()) out.add(s.trim())
            }
            if (out.isNotEmpty()) break
        }
        return out
    }

    private fun pickMineIdVariant(variants: List<MineIdClient.DownloadVariant>): String? {
        if (variants.isEmpty()) return null
        return variants.firstOrNull { it.id.equals("default", ignoreCase = true) }?.id
            ?: variants.first().id
    }

    private fun pickVariant(category: String, variants: List<String>, explicit: String?): String? {
        if (!explicit.isNullOrBlank()) return explicit
        if (variants.isEmpty()) return null
        val preferred = defaultExt(category)
        return variants.firstOrNull { extOf(it).equals(preferred, true) } ?: variants.first()
    }

    internal fun defaultExt(category: String): String = when (category) {
        "addon", "mashup" -> "mcaddon"
        "resourcepack" -> "mcpack"
        "worldpack" -> "mcworld"
        else -> "mcaddon"
    }

    /**
     * Hanya menerima ekstensi paket yang dikenal — mencegah variant ID seperti `"default"`
     * atau `"optimized-1.26.60"` berubah menjadi ekstensi file palsu.
     */
    internal fun extFromVariant(variant: String?): String? {
        if (variant.isNullOrBlank()) return null
        val e = extOf(variant)
        if (!e.isNullOrBlank() && e in knownExtensions) return e
        val cleaned = variant.lowercase().replace(Regex("[^a-z0-9]"), "")
        return cleaned.takeIf { it in knownExtensions }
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
            if (v.startsWith("http")) return v
        }
        return null
    }
    private fun allImages(obj: JSONObject): List<String> {
        val arr = obj.optJSONArray("images") ?: return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val v = arr.optString(i)
            if (v.startsWith("http")) out.add(v)
        }
        return out
    }

    private fun pickLocalized(o: JSONObject?): String? {
        if (o == null) return null
        for (k in listOf("id-ID", "id", "en-US", "en")) {
            val v = o.optString(k)
            if (v.isNotBlank() && v != "null") return v
        }
        val keys = o.keys()
        while (keys.hasNext()) {
            val v = o.optString(keys.next())
            if (v.isNotBlank() && v != "null") return v
        }
        return null
    }

    private fun firstNonBlank(vararg values: String?): String? =
        values.firstOrNull { !it.isNullOrBlank() && it != "null" }?.trim()
}
