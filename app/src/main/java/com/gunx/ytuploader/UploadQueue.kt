package com.gunx.ytuploader

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class QueueItem(
    val id: String = UUID.randomUUID().toString(),
    val videoPath: String,
    val title: String,
    val desc: String,
    val addonLink: String = "",
    val addonShortlink: String? = null,
    val descTemplate: String = "",
    val thumbPath: String? = null,
    val watermarkId: String? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("videoPath", videoPath)
        put("title", title)
        put("desc", desc)
        put("addonLink", addonLink)
        put("addonShortlink", addonShortlink ?: "")
        put("descTemplate", descTemplate)
        put("thumbPath", thumbPath ?: "")
        put("watermarkId", watermarkId ?: "")
        put("createdAt", createdAt)
    }

    companion object {
        fun fromJson(o: JSONObject): QueueItem = QueueItem(
            id = o.optString("id"),
            videoPath = o.optString("videoPath").ifBlank { o.optString("link") },
            title = o.optString("title"),
            desc = o.optString("desc"),
            addonLink = o.optString("addonLink").ifBlank { o.optString("downloadUrl") },
            addonShortlink = o.optString("addonShortlink").ifBlank { null },
            descTemplate = o.optString("descTemplate"),
            thumbPath = o.optString("thumbPath").ifBlank { null },
            watermarkId = o.optString("watermarkId").ifBlank { null },
            createdAt = o.optLong("createdAt", System.currentTimeMillis())
        )
    }
}

object UploadQueue {
    private const val KEY = "upload_queue"

    fun load(ctx: Context): MutableList<QueueItem> {
        val raw = AccountPrefs.get(ctx).getString(KEY, "[]").orEmpty()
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
        AccountPrefs.get(ctx).edit().putString(KEY, arr.toString()).apply()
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

    /**
     * Antrian aktif: buang item yang prosesnya sudah gagal/selesai supaya tidak
     * dihitung lagi dan item setelahnya bisa lanjut diproses.
     */
    fun active(ctx: Context): MutableList<QueueItem> {
        val all = load(ctx)
        val inactive = ProcessStore.load(ctx)
            .filter { it.status == ProcessInfo.STATUS_FAILED || it.status == ProcessInfo.STATUS_DONE }
            .map { it.id }
            .toSet()
        if (inactive.isEmpty()) return all
        val keep = mutableListOf<QueueItem>()
        val removed = mutableListOf<QueueItem>()
        for (item in all) {
            if (item.id in inactive) removed.add(item) else keep.add(item)
        }
        if (removed.isNotEmpty()) {
            save(ctx, keep)
            for (item in removed) deleteFiles(ctx, item)
        }
        return keep
    }

    fun count(ctx: Context): Int = active(ctx).size

    /** Simpan thumbnail ke storage internal dengan ekstensi asli, kembalikan path-nya. */
    fun storeThumb(ctx: Context, src: File): String {
        val dir = File(ctx.filesDir, "queue_thumbs").apply { mkdirs() }
        val ext = src.extension.lowercase().replace(Regex("[^a-z0-9]"), "").ifEmpty { "jpg" }
        val dest = File(dir, "${UUID.randomUUID()}.$ext")
        src.copyTo(dest, overwrite = true)
        return dest.absolutePath
    }

    /** Salin file video dari perangkat ke storage internal, kembalikan path-nya. */
    fun storeVideo(ctx: Context, src: File, ext: String): String {
        val dir = File(ctx.filesDir, "queue_videos").apply { mkdirs() }
        val safeExt = ext.lowercase().replace(Regex("[^a-z0-9]"), "").ifEmpty { "mp4" }
        val dest = File(dir, "${UUID.randomUUID()}.$safeExt")
        src.copyTo(dest, overwrite = true)
        return dest.absolutePath
    }

    /** Hapus file video dan thumbnail milik item antrian. */
    fun deleteFiles(ctx: Context, item: QueueItem) {
        try {
            File(item.videoPath).delete()
        } catch (_: Exception) {
        }
        item.thumbPath?.let {
            try {
                File(it).delete()
            } catch (_: Exception) {
            }
        }
    }
}
