package com.gunx.ytuploader

import android.content.Context
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Pengelola terpusat token OAuth Google YouTube (dipakai MainActivity, DashboardActivity, UploadWorker).
 */
object TokenManager {

    private const val TOKEN_URL = "https://oauth2.googleapis.com/token"
    private const val EXPIRY_WINDOW_MS = 50L * 60 * 1000

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    fun getStoredToken(ctx: Context): String? {
        val prefs = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val token = prefs.getString("yt_access_token", "").orEmpty()
        val savedAt = prefs.getLong("yt_token_time", 0L)
        if (token.isNotEmpty() && System.currentTimeMillis() - savedAt < EXPIRY_WINDOW_MS) {
            return token
        }
        val refreshToken = prefs.getString("yt_refresh_token", "").orEmpty()
        val clientId = prefs.getString("oauth_client_id", "").orEmpty()
        if (refreshToken.isNotEmpty() && clientId.isNotEmpty()) {
            val fresh = refreshAccessToken(clientId, refreshToken)
            if (fresh != null) {
                saveAccessToken(ctx, fresh)
                AppLog.log("TOKEN", "Access token diperbarui lewat refresh token")
                return fresh
            }
            AppLog.log("TOKEN", "Refresh token gagal (lihat baris TOKEN sebelumnya)")
        } else {
            AppLog.log("TOKEN", "Access token kedaluwarsa dan refresh token / client ID kosong")
        }
        return null
    }

    fun saveAccessToken(ctx: Context, token: String) {
        ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE).edit()
            .putString("yt_access_token", token)
            .putLong("yt_token_time", System.currentTimeMillis())
            .apply()
    }

    fun refreshAccessToken(clientId: String, refreshToken: String): String? {
        return try {
            val body = FormBody.Builder()
                .add("client_id", clientId.trim())
                .add("refresh_token", refreshToken.trim())
                .add("grant_type", "refresh_token")
                .build()
            val req = Request.Builder()
                .url(TOKEN_URL)
                .post(body)
                .build()
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    AppLog.log("TOKEN", "Refresh HTTP ${resp.code}: ${text.take(800)}")
                    return null
                }
                val json = JSONObject(text)
                json.optString("access_token").takeIf { it.isNotBlank() }
            }
        } catch (e: Exception) {
            AppLog.log("TOKEN", "Refresh error: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }
}
