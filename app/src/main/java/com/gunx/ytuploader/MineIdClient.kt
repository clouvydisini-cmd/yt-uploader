package com.gunx.ytuploader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Port Kotlin dari `mineid-dlc-sdk` untuk katalog, detail, filter, kreator, dan helper format
 * MineID DLC API (`https://api.mineid.my.id`).
 *
 * Catatan: Modul ini hanya menangani metadata API, pencarian, daftar varian, dan helper tampilan.
 * Dekripsi DRM arsip Marketplace terenkripsi dan modifikasi flag berbayar tidak disertakan.
 */
object MineIdClient {

    const val DEFAULT_BASE_URL = "https://api.mineid.my.id"
    const val DEFAULT_LANG = "id-ID"

    data class LanguageOption(val code: String, val label: String)

    /** Kode bahasa yang didukung MineID DLC API. */
    val LANGUAGES = listOf(
        LanguageOption("id-ID", "Indonesia"),
        LanguageOption("en-US", "English (US)"),
        LanguageOption("en-GB", "English (UK)"),
        LanguageOption("ja-JP", "Jepang"),
        LanguageOption("ko-KR", "Korea"),
        LanguageOption("zh-CN", "China (Sederhana)"),
        LanguageOption("zh-TW", "China (Tradisional)"),
        LanguageOption("es-ES", "Spanyol (Spanyol)"),
        LanguageOption("es-MX", "Spanyol (Meksiko)"),
        LanguageOption("pt-BR", "Portugis (Brasil)"),
        LanguageOption("pt-PT", "Portugis (Portugal)"),
        LanguageOption("fr-FR", "Prancis (Prancis)"),
        LanguageOption("fr-CA", "Prancis (Kanada)"),
        LanguageOption("de-DE", "Jerman"),
        LanguageOption("it-IT", "Italia"),
        LanguageOption("ru-RU", "Rusia"),
        LanguageOption("uk-UA", "Ukraina"),
        LanguageOption("tr-TR", "Turki"),
        LanguageOption("nl-NL", "Belanda"),
        LanguageOption("pl-PL", "Polandia"),
        LanguageOption("sv-SE", "Swedia"),
        LanguageOption("nb-NO", "Norwegia"),
        LanguageOption("da-DK", "Denmark"),
        LanguageOption("fi-FI", "Finlandia"),
        LanguageOption("cs-CZ", "Ceko"),
        LanguageOption("sk-SK", "Slowakia"),
        LanguageOption("hu-HU", "Hungaria"),
        LanguageOption("el-GR", "Yunani"),
        LanguageOption("bg-BG", "Bulgaria")
    )

    fun normalizeLang(raw: String?): String {
        val cleaned = raw.orEmpty().trim()
        if (cleaned.isEmpty()) return DEFAULT_LANG
        return LANGUAGES.firstOrNull { it.code.equals(cleaned, ignoreCase = true) }?.code ?: cleaned
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    data class DownloadVariant(
        val id: String,
        val label: String,
        val count: Int = 0
    )

    data class DlcSummary(
        val id: String,
        val title: String,
        val titleId: String?,
        val type: String?,
        val packType: String?,
        val category: String?,
        val creator: String?,
        val price: Long?,
        val rating: Double?,
        val ratingCount: Int?,
        val hasKeys: Boolean,
        val keysCount: Int,
        val thumbnail: String?,
        val packIcon: String?,
        val panorama: String?,
        val releaseDate: String?
    )

    data class DlcDetail(
        val id: String,
        val title: String,
        val titleId: String?,
        val description: String,
        val titleMap: Map<String, String>,
        val descriptionMap: Map<String, String>,
        val type: String?,
        val packType: String?,
        val category: String?,
        val creator: String?,
        val price: Long?,
        val rating: Double?,
        val ratingCount: Int?,
        val hasKeys: Boolean,
        val fileSizeBytes: Long?,
        val minMinecraftVersion: String?,
        val maxMinecraftVersion: String?,
        val videoUrl: String?,
        val thumbnail: String?,
        val packIcon: String?,
        val panorama: String?,
        val images: List<String>,
        val downloadVariants: List<DownloadVariant>,
        val rawJson: JSONObject
    )

    data class DirectFileSpec(
        val url: String,
        val name: String?
    )

    data class DirectSpec(
        val id: String,
        val title: String,
        val packType: String?,
        val files: List<DirectFileSpec>,
        val rawJson: JSONObject
    )

    data class CreatorSummary(
        val filterId: String,
        val filterName: String,
        val bannerUrl: String?
    )

    fun normalizeBaseUrl(raw: String?): String {
        val cleaned = raw.orEmpty().trim().trimEnd('/')
        return cleaned.ifEmpty { DEFAULT_BASE_URL }
    }

    /** Format harga Minecoins ke string ringan. */
    fun formatPrice(coins: Long?): String {
        val n = coins ?: 0L
        if (n <= 0L) return "Gratis"
        return String.format(Locale.US, "%,d Minecoins", n)
    }

    /** Format ukuran file dalam B / KB / MB / GB. */
    fun formatSize(bytes: Long?): String {
        val n = bytes ?: 0L
        if (n <= 0L) return "0 B"
        if (n < 1024L) return "$n B"
        val kb = n / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, if (kb >= 100) "%.0f KB" else "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, if (mb >= 100) "%.0f MB" else "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    /** Format rentang versi Minecraft. */
    fun formatMinecraftVersion(min: String?, max: String?): String? {
        val lo = min?.trim().orEmpty()
        val hi = max?.trim().orEmpty()
        return when {
            lo.isNotEmpty() && hi.isNotEmpty() -> if (lo == hi) lo else "$lo – $hi"
            lo.isNotEmpty() -> lo
            hi.isNotEmpty() -> hi
            else -> null
        }
    }

    /** URL gambar/banner yang sudah di-resize lewat proxy `/img` MineID. */
    fun getImageUrl(
        remoteUrl: String,
        width: Int = 640,
        quality: Int = 82,
        baseUrl: String = DEFAULT_BASE_URL
    ): String {
        val base = normalizeBaseUrl(baseUrl)
        val builder = "$base/img".toHttpUrlOrNull()?.newBuilder() ?: return remoteUrl
        return builder
            .addQueryParameter("u", remoteUrl)
            .addQueryParameter("w", width.toString())
            .addQueryParameter("q", quality.toString())
            .build()
            .toString()
    }

    suspend fun catalog(
        baseUrl: String = DEFAULT_BASE_URL,
        apiKey: String = "",
        query: String? = null,
        type: String? = null,
        category: String? = null,
        collection: String? = null,
        price: String? = null,
        subscription: String? = null,
        availability: String? = "available",
        onlyReady: Boolean? = true,
        showSkins: Boolean? = false,
        sort: String? = "newest",
        page: Int = 1,
        limit: Int = 20,
        lang: String? = null,
        refresh: Boolean = false
    ): List<DlcSummary> = withContext(Dispatchers.IO) {
        val path = if (!query.isNullOrBlank()) "/search" else "/catalog"
        val json = requestJson(
            baseUrl = baseUrl,
            path = path,
            apiKey = apiKey,
            params = mapOf(
                "q" to query?.trim()?.takeIf { it.isNotEmpty() },
                "type" to type?.trim()?.takeIf { it.isNotEmpty() },
                "category" to category?.trim()?.takeIf { it.isNotEmpty() },
                "collection" to collection?.trim()?.takeIf { it.isNotEmpty() },
                "price" to price?.trim()?.takeIf { it.isNotEmpty() },
                "subscription" to subscription?.trim()?.takeIf { it.isNotEmpty() },
                "availability" to availability?.trim()?.takeIf { it.isNotEmpty() },
                "onlyReady" to onlyReady?.toString(),
                "showSkins" to showSkins?.toString(),
                "sort" to sort?.trim()?.takeIf { it.isNotEmpty() },
                "page" to page.toString(),
                "limit" to limit.toString(),
                "lang" to lang?.trim()?.takeIf { it.isNotEmpty() },
                "refresh" to if (refresh) "1" else null
            )
        )
        val arr = json.optJSONArray("data") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { add(parseSummary(it)) }
            }
        }
    }

    suspend fun getDlcDetail(
        id: String,
        baseUrl: String = DEFAULT_BASE_URL,
        apiKey: String = "",
        lang: String? = null
    ): DlcDetail = withContext(Dispatchers.IO) {
        val json = requestJson(
            baseUrl = baseUrl,
            path = "/detail/${java.net.URLEncoder.encode(id.trim(), "UTF-8")}",
            apiKey = apiKey,
            params = mapOf("lang" to lang?.trim()?.takeIf { it.isNotEmpty() })
        )
        val data = json.optJSONObject("data") ?: json
        parseDetail(data, lang)
    }

    suspend fun getDirectSpec(
        id: String,
        variant: String? = null,
        baseUrl: String = DEFAULT_BASE_URL,
        apiKey: String = ""
    ): DirectSpec = withContext(Dispatchers.IO) {
        val json = requestJson(
            baseUrl = baseUrl,
            path = "/direct/${java.net.URLEncoder.encode(id.trim(), "UTF-8")}",
            apiKey = apiKey,
            params = mapOf("variant" to variant?.trim()?.takeIf { it.isNotEmpty() })
        )
        val data = json.optJSONObject("data") ?: json
        val filesArr = data.optJSONArray("files") ?: JSONArray()
        val files = buildList {
            for (i in 0 until filesArr.length()) {
                val f = filesArr.optJSONObject(i) ?: continue
                val url = f.optString("url")
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    add(
                        DirectFileSpec(
                            url = url,
                            name = f.optString("fileName").ifBlank { f.optString("name").ifBlank { null } }
                        )
                    )
                }
            }
        }
        DirectSpec(
            id = data.optString("id").ifBlank { id },
            title = data.optString("title").ifBlank { id },
            packType = data.optString("packType").ifBlank { null },
            files = files,
            rawJson = data
        )
    }

    suspend fun listCreators(
        baseUrl: String = DEFAULT_BASE_URL,
        apiKey: String = "",
        query: String? = null,
        page: Int = 1,
        limit: Int = 20
    ): List<CreatorSummary> = withContext(Dispatchers.IO) {
        val json = requestJson(
            baseUrl = baseUrl,
            path = "/creators",
            apiKey = apiKey,
            params = mapOf(
                "q" to query?.trim()?.takeIf { it.isNotEmpty() },
                "page" to page.toString(),
                "limit" to limit.toString()
            )
        )
        val arr = json.optJSONArray("data") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    CreatorSummary(
                        filterId = o.optString("filterId"),
                        filterName = o.optString("filterName"),
                        bannerUrl = o.optString("bannerUrl").ifBlank { null }
                    )
                )
            }
        }
    }

    fun parseSummary(o: JSONObject): DlcSummary = DlcSummary(
        id = o.optString("id"),
        title = o.optString("title"),
        titleId = o.optString("titleId").ifBlank { null },
        type = o.optString("type").ifBlank { null },
        packType = o.optString("packType").ifBlank { null },
        category = o.optString("category").ifBlank { null },
        creator = o.optString("creator").ifBlank { null },
        price = if (o.has("price") && !o.isNull("price")) o.optLong("price") else null,
        rating = if (o.has("rating") && !o.isNull("rating")) o.optDouble("rating") else null,
        ratingCount = if (o.has("ratingCount") && !o.isNull("ratingCount")) o.optInt("ratingCount") else null,
        hasKeys = o.optBoolean("hasKeys", false),
        keysCount = o.optInt("keysCount", 0),
        thumbnail = o.optString("thumbnail").ifBlank { null },
        packIcon = o.optString("packIcon").ifBlank { null },
        panorama = o.optString("panorama").ifBlank { null },
        releaseDate = o.optString("releaseDate").ifBlank { null }
    )

    fun parseDetail(o: JSONObject, lang: String? = null): DlcDetail {
        val titleMap = readStringMap(o.optJSONObject("titleMap"))
        val descMap = readStringMap(o.optJSONObject("descriptionMap"))
        val variantsArr = o.optJSONArray("downloadVariants") ?: JSONArray()
        val variants = buildList {
            for (i in 0 until variantsArr.length()) {
                when (val entry = variantsArr.opt(i)) {
                    is JSONObject -> {
                        val id = entry.optString("id")
                            .ifBlank { entry.optString("key") }
                            .ifBlank { entry.optString("variant") }
                            .ifBlank { entry.optString("label") }
                            .ifBlank { entry.optString("name") }
                        if (id.isNotBlank()) {
                            add(
                                DownloadVariant(
                                    id = id,
                                    label = entry.optString("label").ifBlank { entry.optString("name").ifBlank { id } },
                                    count = entry.optInt("count", 0)
                                )
                            )
                        }
                    }
                    is String -> if (entry.isNotBlank()) add(DownloadVariant(entry, entry, 0))
                }
            }
        }
        val imagesArr = o.optJSONArray("images") ?: JSONArray()
        val images = buildList {
            for (i in 0 until imagesArr.length()) {
                when (val entry = imagesArr.opt(i)) {
                    is String -> if (entry.startsWith("http")) add(entry)
                    is JSONObject -> {
                        val u = entry.optString("url").ifBlank { entry.optString("src") }
                        if (u.startsWith("http")) add(u)
                    }
                }
            }
        }
        val title = pickLocalized(titleMap, lang)
            ?: o.optString("titleId").ifBlank { null }
            ?: o.optString("title").ifBlank { o.optString("id") }
        val desc = pickLocalized(descMap, lang)
            ?: o.optString("description")

        return DlcDetail(
            id = o.optString("id"),
            title = title,
            titleId = o.optString("titleId").ifBlank { null },
            description = desc,
            titleMap = titleMap,
            descriptionMap = descMap,
            type = o.optString("type").ifBlank { null },
            packType = o.optString("packType").ifBlank { null },
            category = o.optString("category").ifBlank { null },
            creator = o.optString("creator").ifBlank { null },
            price = if (o.has("price") && !o.isNull("price")) o.optLong("price") else null,
            rating = if (o.has("rating") && !o.isNull("rating")) o.optDouble("rating") else null,
            ratingCount = if (o.has("ratingCount") && !o.isNull("ratingCount")) o.optInt("ratingCount") else null,
            hasKeys = o.optBoolean("hasKeys", false),
            fileSizeBytes = if (o.has("fileSizeBytes") && !o.isNull("fileSizeBytes")) o.optLong("fileSizeBytes") else null,
            minMinecraftVersion = o.optString("minMinecraftVersion").ifBlank { null },
            maxMinecraftVersion = o.optString("maxMinecraftVersion").ifBlank { null },
            videoUrl = o.optString("videoUrl").takeIf { !o.isNull("videoUrl") && it.isNotBlank() && it != "null" },
            thumbnail = o.optString("thumbnail").ifBlank { null },
            packIcon = o.optString("packIcon").ifBlank { null },
            panorama = o.optString("panorama").ifBlank { null },
            images = images,
            downloadVariants = variants,
            rawJson = o
        )
    }

    /** Pilih teks sesuai bahasa yang diminta, lalu jatuh ke Indonesia/Inggris. */
    private fun pickLocalized(map: Map<String, String>, lang: String?): String? {
        if (map.isEmpty()) return null
        val want = normalizeLang(lang)
        val prefix = want.substringBefore('-')
        return map[want]
            ?: map.entries.firstOrNull { it.key.equals(want, ignoreCase = true) }?.value
            ?: map.entries.firstOrNull { it.key.substringBefore('-').equals(prefix, ignoreCase = true) }?.value
            ?: map["id-ID"] ?: map["en-US"] ?: map["NEUTRAL"] ?: map["neutral"]
    }

    private fun readStringMap(obj: JSONObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        val map = LinkedHashMap<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.optString(k)
            if (v.isNotBlank() && v != "null") map[k] = v
        }
        return map
    }

    private fun requestJson(
        baseUrl: String,
        path: String,
        apiKey: String = "",
        params: Map<String, String?> = emptyMap()
    ): JSONObject {
        val base = normalizeBaseUrl(baseUrl)
        val urlBuilder = "$base$path".toHttpUrlOrNull()?.newBuilder()
            ?: throw IOException("URL MineID tidak valid: $base$path")
        for ((k, v) in params) {
            if (!v.isNullOrBlank()) urlBuilder.addQueryParameter(k, v)
        }
        val reqBuilder = Request.Builder()
            .url(urlBuilder.build())
            .header("Accept", "application/json")
            .get()
        if (apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
        }
        http.newCall(reqBuilder.build()).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            val json = try {
                JSONObject(raw)
            } catch (_: Exception) {
                throw IOException("Respons bukan JSON dari $path (HTTP ${res.code})")
            }
            if (!res.isSuccessful || json.optBoolean("success", true) == false) {
                val msg = json.optString("message").ifBlank { "HTTP ${res.code} dari $path" }
                throw IOException(msg)
            }
            return json
        }
    }
}
