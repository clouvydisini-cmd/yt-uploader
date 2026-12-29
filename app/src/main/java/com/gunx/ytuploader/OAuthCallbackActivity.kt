package com.gunx.ytuploader

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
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

        val globalPrefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val clientId = globalPrefs.getString("oauth_client_id", "").orEmpty()
        val verifier = globalPrefs.getString("pkce_verifier", "").orEmpty()
        if (clientId.isBlank() || verifier.isBlank()) {
            Toast.makeText(this, "Client ID / verifier hilang", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        lifecycleScope.launch {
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
                        Pair(json.optString("access_token"), json.optString("refresh_token"))
                    }
                }
                if (accessToken.isNotBlank()) {
                    TokenManager.saveAccessToken(this@OAuthCallbackActivity, accessToken)
                }
                if (refreshToken.isNotBlank()) {
                    AccountPrefs.get(this@OAuthCallbackActivity).edit().putString("yt_refresh_token", refreshToken).apply()
                }
                Toast.makeText(this@OAuthCallbackActivity, "Refresh token tersimpan", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(this@OAuthCallbackActivity, "Gagal tukar token: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                globalPrefs.edit().remove("pkce_verifier").apply()
                finish()
            }
        }
    }
}