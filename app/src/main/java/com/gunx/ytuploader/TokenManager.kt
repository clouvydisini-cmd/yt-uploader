package com.gunx.ytuploader

import android.content.Context
import com.google.android.gms.auth.GoogleAuthUtil
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Pengelola terpusat token OAuth Google YouTube (dipakai DashboardActivity, SettingsActivity, UploadWorker).
 */
object TokenManager {

    private const val TOKEN_URL = "https://oauth2.googleapis.com/token"
    private const val EXPIRY_WINDOW_MS = 50L * 60 * 1000

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private const val SCOPE_STR = "oauth2:https://www.googleapis.com/auth/youtube.upload https://www.googleapis.com/auth/youtube.readonly"

    fun getStoredToken(ctx: Context): String? {
        val prefs = AccountPrefs.get(ctx)
        val email = AccountManager.currentAccount(ctx)?.email?.ifBlank { null }
            ?: prefs.getString("yt_account_email", "").orEmpty().ifBlank { null }
        // Fallback ke token tersimpan jika email tidak ada.
        if (email == null) {
            val token = prefs.getString("yt_access_token", "").orEmpty()
            val savedAt = prefs.getLong("yt_token_time", 0L)
            if (token.isNotEmpty() && System.currentTimeMillis() - savedAt < EXPIRY_WINDOW_MS) {
                return token
            }
            return null
        }
        return try {
            GoogleAuthUtil.getToken(ctx, email, SCOPE_STR)
        } catch (e: Exception) {
            AppLog.log("TOKEN", "GoogleAuthUtil.getToken error: ${e.javaClass.simpleName}: ${e.message.orEmpty()}")
            // Fallback ke token tersimpan
            val token = prefs.getString("yt_access_token", "").orEmpty()
            val savedAt = prefs.getLong("yt_token_time", 0L)
            if (token.isNotEmpty() && System.currentTimeMillis() - savedAt < EXPIRY_WINDOW_MS) token else null
        }
    }

    fun saveAccessToken(ctx: Context, token: String) {
        AccountPrefs.get(ctx).edit()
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
