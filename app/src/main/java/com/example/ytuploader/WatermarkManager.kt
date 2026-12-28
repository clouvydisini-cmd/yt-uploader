package com.example.ytuploader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class Watermark(
    val id: String,
    val name: String,
    val filePath: String,
    var scale: Float,
    var xPct: Float,
    var yPct: Float,
    var opacity: Float
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("filePath", filePath)
        put("scale", scale.toDouble())
        put("xPct", xPct.toDouble())
        put("yPct", yPct.toDouble())
        put("opacity", opacity.toDouble())
    }

    companion object {
        fun fromJson(o: JSONObject): Watermark = Watermark(
            id = o.optString("id"),
            name = o.optString("name"),
            filePath = o.optString("filePath"),
            scale = o.optDouble("scale", 0.2).toFloat(),
            xPct = o.optDouble("xPct", 0.05).toFloat(),
            yPct = o.optDouble("yPct", 0.05).toFloat(),
            opacity = o.optDouble("opacity", 0.8).toFloat()
        )
    }
}

object WatermarkManager {

    private const val PREFS = "prefs"
    private const val KEY = "watermarks"

    fun load(ctx: Context): MutableList<Watermark> {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY, "[]").orEmpty()
        val list = mutableListOf<Watermark>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                list.add(Watermark.fromJson(arr.getJSONObject(i)))
            }
        } catch (_: Exception) {
        }
        return list
    }

    fun save(ctx: Context, list: List<Watermark>) {
        val arr = JSONArray()
        for (w in list) arr.put(w.toJson())
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }

    fun add(ctx: Context, name: String, sourceFile: File): Watermark {
        val dir = File(ctx.filesDir, "watermarks").apply { mkdirs() }
        val id = UUID.randomUUID().toString()
        val dest = File(dir, "$id.png")
        sourceFile.copyTo(dest, overwrite = true)
        val wm = Watermark(id, name, dest.absolutePath, 0.2f, 0.05f, 0.05f, 0.8f)
        val list = load(ctx)
        list.add(wm)
        save(ctx, list)
        return wm
    }

    fun remove(ctx: Context, id: String) {
        val list = load(ctx)
        val w = list.firstOrNull { it.id == id }
        w?.let { File(it.filePath).delete() }
        save(ctx, list.filter { it.id != id })
    }

    fun update(ctx: Context, wm: Watermark) {
        val list = load(ctx)
        val idx = list.indexOfFirst { it.id == wm.id }
        if (idx >= 0) list[idx] = wm
        save(ctx, list)
    }

    fun apply(base: Bitmap, wm: Watermark): Bitmap {
        val result = base.copy(Bitmap.Config.ARGB_8888, true)
        val wmBmp = BitmapFactory.decodeFile(wm.filePath) ?: return result
        val canvas = Canvas(result)
        val targetW = (result.width * wm.scale).toInt().coerceAtLeast(1)
        val targetH = (wmBmp.height * targetW / wmBmp.width).coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(wmBmp, targetW, targetH, true)
        val x = (result.width * wm.xPct).toInt()
        val y = (result.height * wm.yPct).toInt()
        val paint = Paint().apply { alpha = (wm.opacity * 255).toInt().coerceIn(0, 255) }
        canvas.drawBitmap(scaled, x.toFloat(), y.toFloat(), paint)
        return result
    }

    fun saveBitmap(ctx: Context, bmp: Bitmap, name: String): File {
        val f = File(ctx.cacheDir, name)
        f.outputStream().use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
        return f
    }
}