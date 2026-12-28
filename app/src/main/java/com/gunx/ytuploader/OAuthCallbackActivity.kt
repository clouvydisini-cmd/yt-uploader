package com.gunx.ytuploader

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class OAuthCallbackActivity : AppCompatActivity() {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        val uri: Uri? = intent.data
        val code = uri?.getQueryParameter("code")
        val error = uri?.getQueryParameter("error")
        if (error != null) {
            Toast.makeText(this, "OAuth error: $error", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        if (code == null) {
            Toast.makeText(this, "Tidak ada code OAuth", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val clientId = prefs.getString("oauth_client_id", "").orEmpty()
        val verifier = prefs.getString("pkce_verifier", "").orEmpty()
        if (clientId.isBlank() || verifier.isBlank()) {
            Toast.makeText(this, "Client ID / verifier hilang", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        MainScope().launch {
            try {
                val (accessToken, refreshToken) = withContext(Dispatchers.IO) {
                    val body = FormBody.Builder()
                        .add("client_id", clientId)
                        .add("code", code)
                        .add("code_verifier", verifier)
                        .add("grant_type", "authorization_code")
                        .add("redirect_uri", "com.gunx.ytuploader://oauth2redirect")
                        .build()
                    val req = Request.Builder()
                        .url("https://oauth2.googleapis.com/token")
                        .post(body)
                        .build()
                    client.newCall(req).execute().use { resp ->
                        val text = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) throw Exception("HTTP ${resp.code}: $text")
                        val json = JSONObject(text)
                        val at = json.optString("access_token")
                        val rt = json.optString("refresh_token")
                        Pair(at, rt)
                    }
                }
                if (accessToken.isNotBlank()) {
                    prefs.edit().putString("yt_access_token", accessToken)
                        .putLong("yt_token_time", System.currentTimeMillis()).apply()
                }
                if (refreshToken.isNotBlank()) {
                    prefs.edit().putString("yt_refresh_token", refreshToken).apply()
                }
                Toast.makeText(this@OAuthCallbackActivity, "Refresh token tersimpan", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(this@OAuthCallbackActivity, "Gagal tukar token: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                prefs.edit().remove("pkce_verifier").apply()
                finish()
            }
        }
    }
}