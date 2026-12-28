package com.gunx.ytuploader

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.io.File

/**
 * Crop thumbnail ke 16:9 (1280x720, JPEG <= 2 MB) dan preview posisi watermark.
 * YouTube menyarankan thumbnail 1280x720; file di atas 2 MB bisa ditolak.
 */
object ThumbnailEditor {

    const val OUT_W = 1280
    const val OUT_H = 720
    private const val PREVIEW_W = 640
    private const val PREVIEW_H = 360

    fun loadBitmap(ctx: Context, uri: Uri): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / sample > 2560 || bounds.outHeight / sample > 2560) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            ctx.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Potong gambar ke rasio outW:outH lalu skala. offsetY 0..1 memilih bagian vertikal. */
    fun render(
        src: Bitmap,
        wmBmp: Bitmap?,
        outW: Int,
        outH: Int,
        offsetY: Float,
        wmScale: Float,
        wmX: Float,
        wmY: Float,
        wmOpacity: Float,
        hasWm: Boolean
    ): Bitmap {
        val targetRatio = outW.toFloat() / outH.toFloat()
        val srcRatio = src.width.toFloat() / src.height.coerceAtLeast(1).toFloat()
        val cropW: Int
        val cropH: Int
        val x: Int
        val y: Int
        if (srcRatio > targetRatio) {
            cropH = src.height
            cropW = (src.height * targetRatio).toInt().coerceAtLeast(1)
            x = (src.width - cropW) / 2
            y = 0
        } else {
            cropW = src.width
            cropH = (src.width / targetRatio).toInt().coerceAtLeast(1)
            val maxY = (src.height - cropH).coerceAtLeast(0)
            x = 0
            y = (maxY * offsetY.coerceIn(0f, 1f)).toInt()
        }
        val cropped = Bitmap.createBitmap(src, x, y, cropW, cropH)
        val scaled = Bitmap.createScaledBitmap(cropped, outW, outH, true)
        val result = scaled.copy(Bitmap.Config.ARGB_8888, true)
        if (hasWm && wmBmp != null) {
            val canvas = Canvas(result)
            val tw = (outW * wmScale.coerceAtLeast(0.05f)).toInt().coerceAtLeast(1)
            val th = (wmBmp.height * tw / wmBmp.width.coerceAtLeast(1)).coerceAtLeast(1)
            val wmScaled = Bitmap.createScaledBitmap(wmBmp, tw, th, true)
            val paint = Paint().apply {
                alpha = (wmOpacity.coerceIn(0.1f, 1f) * 255).toInt().coerceIn(0, 255)
            }
            canvas.drawBitmap(wmScaled, outW * wmX.coerceIn(0f, 1f), outH * wmY.coerceIn(0f, 1f), paint)
        }
        return result
    }

    /** Simpan JPEG, turunkan kualitas bila lebih dari 2 MB (batas thumbnail YouTube). */
    fun saveJpeg(ctx: Context, bmp: Bitmap, name: String): File {
        val f = File(ctx.cacheDir, name)
        var quality = 95
        while (true) {
            f.outputStream().use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, quality, out) }
            if (f.length() <= 2L * 1024 * 1024 || quality <= 60) break
            quality -= 10
        }
        return f
    }

    /**
     * Tampilkan popup preview 16:9: crop thumbnail + posisi/ukuran/transparansi watermark.
     * Hasil: File JPEG final, atau null bila dibatalkan.
     */
    fun showPreviewDialog(activity: Activity, src: Bitmap, wm: Watermark?, onReady: (File?) -> Unit) {
        val density = activity.resources.displayMetrics.density
        val wmBmp = wm?.let { BitmapFactory.decodeFile(it.filePath) }
        val hasWm = wm != null && wmBmp != null

        var offsetY = 0.5f
        var wmScale = wm?.scale ?: 0.2f
        var wmX = wm?.xPct ?: 0.05f
        var wmY = wm?.yPct ?: 0.05f
        var wmOpacity = wm?.opacity ?: 0.8f

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * density).toInt()
            setPadding(pad, pad, pad, pad)
        }

        val previewWidth = (activity.resources.displayMetrics.widthPixels - (72 * density).toInt())
            .coerceAtLeast(240).coerceAtMost(720)
        val previewHeight = previewWidth * 9 / 16
        val preview = ImageView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(previewWidth, previewHeight)
            scaleType = ImageView.ScaleType.FIT_XY
        }
        root.addView(preview)

        fun updatePreview() {
            val bmp = render(
                src, wmBmp, PREVIEW_W, PREVIEW_H,
                offsetY, wmScale, wmX, wmY, wmOpacity, hasWm
            )
            preview.setImageBitmap(bmp)
        }

        fun addSlider(label: String, initial: Float, min: Float, onChange: (Float) -> Unit) {
            val tv = TextView(activity)
            val sb = SeekBar(activity).apply {
                max = 100
                progress = (initial.coerceIn(min, 1f) * 100).toInt()
            }
            fun showLabel() { tv.text = "$label: ${sb.progress}%" }
            showLabel()
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    showLabel()
                    onChange((p / 100f).coerceAtLeast(min))
                    updatePreview()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
            root.addView(tv)
            root.addView(sb)
        }

        root.addView(TextView(activity).apply {
            text = "Preview 16:9 (1280x720). Geser untuk memilih bagian gambar."
        })
        addSlider("Crop atas-bawah", offsetY, 0f) { offsetY = it }

        if (hasWm) {
            root.addView(TextView(activity).apply {
                text = "Watermark: ${wm?.name.orEmpty()}"
            })
            addSlider("Posisi X watermark", wmX, 0f) { wmX = it }
            addSlider("Posisi Y watermark", wmY, 0f) { wmY = it }
            addSlider("Ukuran watermark", wmScale, 0.05f) { wmScale = it }
            addSlider("Transparansi watermark", wmOpacity, 0.1f) { wmOpacity = it }
        }

        updatePreview()

        val scroll = ScrollView(activity).apply { addView(root) }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Preview thumbnail 16:9")
            .setView(scroll)
            .setPositiveButton("Pakai", null)
            .setNegativeButton("Batal") { _, _ -> onReady(null) }
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val finalBmp = render(
                    src, wmBmp, OUT_W, OUT_H,
                    offsetY, wmScale, wmX, wmY, wmOpacity, hasWm
                )
                val file = saveJpeg(activity, finalBmp, "thumb_final_${System.currentTimeMillis()}.jpg")
                if (wm != null) {
                    wm.scale = wmScale
                    wm.xPct = wmX
                    wm.yPct = wmY
                    wm.opacity = wmOpacity
                    WatermarkManager.update(activity, wm)
                }
                dialog.dismiss()
                onReady(file)
            }
        }
        dialog.show()
    }
}
