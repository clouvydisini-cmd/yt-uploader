package com.example.ytuploader

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * REST API Safelinku untuk membuat shortlink.
 * Endpoint: POST https://safelinku.com/api/v1/links
 * Header: Authorization: Bearer <token>
 */
object SafelinkuApi {

    private const val ENDPOINT = "https://safelinku.com/api/v1/links"
    private val JSON = "application/json; charset=UTF-8".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    class ApiException(message: String) : IOException(message)

    /** Hasil: link pendek Safelinku. */
    fun createShortlink(token: String, url: String, alias: String = "", passcode: String = ""): String {
        val body = JSONObject().put("url", url)
        if (alias.isNotBlank()) body.put("alias", alias.trim())
        if (passcode.isNotBlank()) body.put("passcode", passcode)

        val req = Request.Builder()
            .url(ENDPOINT)
            .header("Authorization", "Bearer ${token.trim()}")
            .header("Accept", "application/json")
            .post(body.toString().toRequestBody(JSON))
            .build()

        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (resp.code == 201 || resp.code == 200) {
                return extractUrl(text)
                    ?: throw ApiException("Respons Safelinku tidak berisi link: ${text.take(200)}")
            }
            throw ApiException(
                when (resp.code) {
                    400 -> "Safelinku: body tidak valid. Cek link download."
                    401 -> "Token API Safelinku salah atau tidak diizinkan."
                    429 -> "Batas Safelinku tercapai (60 permintaan/menit). Coba lagi nanti."
                    else -> "Safelinku gagal (HTTP ${resp.code}): ${text.take(200)}"
                }
            )
        }
    }

    private fun extractUrl(text: String): String? {
        val t = text.trim()
        if (t.startsWith("{")) {
            try {
                val json = JSONObject(t)
                val keys = listOf("short_url", "shortUrl", "shortlink", "short_link", "link", "url", "result")
                for (k in keys) {
                    val v = json.optString(k)
                    if (v.startsWith("http://") || v.startsWith("https://")) return v
                }
                val data = json.optJSONObject("data")
                if (data != null) {
                    for (k in keys) {
                        val v = data.optString(k)
                        if (v.startsWith("http://") || v.startsWith("https://")) return v
                    }
                }
            } catch (_: Exception) {
            }
        }
        return Regex("https?://[^\\s\"'<>]+").find(t)?.value?.trimEnd('.', ',', ')')
    }
}
