package com.example.ytuploader

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class UploadedVideo(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val videoId: String,
    val shortlink: String? = null,
    val uploadedAt: Long = System.currentTimeMillis(),
    val safelinkClicks: Long = -1L
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("videoId", videoId)
        put("shortlink", shortlink ?: "")
        put("uploadedAt", uploadedAt)
        put("safelinkClicks", safelinkClicks)
    }

    companion object {
        fun fromJson(o: JSONObject): UploadedVideo = UploadedVideo(
            id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
            title = o.optString("title"),
            videoId = o.optString("videoId"),
            shortlink = o.optString("shortlink").ifBlank { null },
            uploadedAt = o.optLong("uploadedAt", System.currentTimeMillis()),
            safelinkClicks = o.optLong("safelinkClicks", -1L)
        )
    }
}

object UploadHistory {
    private const val KEY = "upload_history"

    fun load(ctx: Context): MutableList<UploadedVideo> {
        val raw = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE).getString(KEY, "[]").orEmpty()
        val list = mutableListOf<UploadedVideo>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) list.add(UploadedVideo.fromJson(arr.getJSONObject(i)))
        } catch (_: Exception) {
        }
        return list
    }

    fun save(ctx: Context, list: List<UploadedVideo>) {
        val arr = JSONArray()
        for (v in list) arr.put(v.toJson())
        ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    fun add(ctx: Context, title: String, videoId: String, shortlink: String?) {
        if (videoId.isBlank()) return
        val list = load(ctx)
        list.add(0, UploadedVideo(title = title.ifBlank { "Video" }, videoId = videoId, shortlink = shortlink))
        // Keep last 100 entries.
        while (list.size > 100) list.removeAt(list.lastIndex)
        save(ctx, list)
    }

    fun updateClicks(ctx: Context, id: String, clicks: Long) {
        val list = load(ctx)
        val idx = list.indexOfFirst { it.id == id }
        if (idx >= 0) {
            list[idx] = list[idx].copy(safelinkClicks = clicks)
            save(ctx, list)
        }
    }
}