package com.example.ytuploader

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object AutoUpdater {

    private const val API = "https://api.github.com/repos/clouvydisini-cmd/yt-uploader/releases/latest"
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun check(activity: Activity) {
        val info = withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url(API).header("Accept", "application/json").build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val text = resp.body?.string().orEmpty()
                    val json = JSONObject(text)
                    Triple(
                        json.optString("tag_name"),
                        json.optString("html_url"),
                        json.optString("name")
                    )
                }
            } catch (_: Exception) {
                null
            }
        } ?: return

        val (tag, url, name) = info
        if (tag.isBlank()) return
        val prefs = activity.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val seen = prefs.getString("seen_release", "").orEmpty()
        if (tag == seen) return

        activity.runOnUiThread {
            AlertDialog.Builder(activity)
                .setTitle("Update tersedia")
                .setMessage("Versi baru: $tag\n$name")
                .setPositiveButton("Unduh") { _, _ ->
                    prefs.edit().putString("seen_release", tag).apply()
                    val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    activity.startActivity(i)
                }
                .setNegativeButton("Nanti") { _, _ ->
                    prefs.edit().putString("seen_release", tag).apply()
                }
                .show()
        }
    }
}