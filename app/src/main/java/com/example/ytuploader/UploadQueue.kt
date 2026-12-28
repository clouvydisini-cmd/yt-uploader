package com.example.ytuploader

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class QueueItem(
    val id: String = UUID.randomUUID().toString(),
    val link: String,
    val title: String,
    val desc: String,
    val privacy: String,
    val safelinkOn: Boolean,
    val apiToken: String,
    val downloadUrl: String,
    val descTemplate: String,
    val autoTag: Boolean,
    val thumbPath: String? = null,
    val watermarkId: String? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("link", link)
        put("title", title)
        put("desc", desc)
        put("privacy", privacy)
        put("safelinkOn", safelinkOn)
        put("apiToken", apiToken)
        put("downloadUrl", downloadUrl)
        put("descTemplate", descTemplate)
        put("autoTag", autoTag)
        put("thumbPath", thumbPath ?: "")
        put("watermarkId", watermarkId ?: "")
        put("createdAt", createdAt)
    }

    companion object {
        fun fromJson(o: JSONObject): QueueItem = QueueItem(
            id = o.optString("id"),
            link = o.optString("link"),
            title = o.optString("title"),
            desc = o.optString("desc"),
            privacy = o.optString("privacy").ifBlank { "unlisted" },
            safelinkOn = o.optBoolean("safelinkOn"),
            apiToken = o.optString("apiToken"),
            downloadUrl = o.optString("downloadUrl"),
            descTemplate = o.optString("descTemplate"),
            autoTag = o.optBoolean("autoTag"),
            thumbPath = o.optString("thumbPath").ifBlank { null },
            watermarkId = o.optString("watermarkId").ifBlank { null },
            createdAt = o.optLong("createdAt", System.currentTimeMillis())
        )
    }
}

object UploadQueue {
    private const val KEY = "upload_queue"

    fun load(ctx: Context): MutableList<QueueItem> {
        val raw = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE).getString(KEY, "[]").orEmpty()
        val list = mutableListOf<QueueItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) list.add(QueueItem.fromJson(arr.getJSONObject(i)))
        } catch (_: Exception) {
        }
        return list
    }

    fun save(ctx: Context, list: List<QueueItem>) {
        val arr = JSONArray()
        for (q in list) arr.put(q.toJson())
        ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    fun add(ctx: Context, item: QueueItem) {
        val list = load(ctx)
        list.add(item)
        save(ctx, list)
    }

    fun remove(ctx: Context, id: String) {
        val list = load(ctx).filter { it.id != id }
        save(ctx, list)
    }

    fun count(ctx: Context): Int = load(ctx).size

    /** Simpan thumbnail ke storage internal, kembalikan path-nya. */
    fun storeThumb(ctx: Context, src: File): String {
        val dir = File(ctx.filesDir, "queue_thumbs").apply { mkdirs() }
        val dest = File(dir, "${UUID.randomUUID()}.png")
        src.copyTo(dest, overwrite = true)
        return dest.absolutePath
    }
}
