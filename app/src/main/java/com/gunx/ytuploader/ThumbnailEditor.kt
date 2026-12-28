package com.gunx.ytuploader

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import kotlin.math.roundToInt

/**
 * Crop thumbnail ke 16:9 (1280x720, JPEG <= 2 MB) dan popup preview interaktif posisi watermark.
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
        if (cropped !== src && cropped !== scaled) cropped.recycle()
        val result = scaled.copy(Bitmap.Config.ARGB_8888, true)
        if (scaled !== result) scaled.recycle()

        if (hasWm && wmBmp != null && !wmBmp.isRecycled) {
            val canvas = Canvas(result)
            val tw = (outW * wmScale.coerceAtLeast(0.05f)).toInt().coerceAtLeast(1)
            val th = (wmBmp.height * tw / wmBmp.width.coerceAtLeast(1)).coerceAtLeast(1)
            val wmScaled = Bitmap.createScaledBitmap(wmBmp, tw, th, true)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                alpha = (wmOpacity.coerceIn(0.1f, 1f) * 255).toInt().coerceIn(0, 255)
            }
            canvas.drawBitmap(wmScaled, outW * wmX.coerceIn(0f, 1f), outH * wmY.coerceIn(0f, 1f), paint)
            if (wmScaled !== wmBmp) wmScaled.recycle()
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
     * Popup preview thumbnail 16:9 interaktif: crop atas-bawah + drag watermark langsung di atas kanvas.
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
        var currentBg: Bitmap? = null

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * density).toInt()
            setPadding(pad, pad, pad, pad)
        }

        val preview = WatermarkPreviewView(activity).apply {
            interactive = hasWm
            showBadge = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            wmScale = wmScale
            wmOpacity = wmOpacity
            wmXPct = wmX
            wmYPct = wmY
            if (hasWm) setWatermarkBitmap(wmBmp)
        }
        root.addView(preview)

        fun refreshCrop() {
            val next = render(src, null, PREVIEW_W, PREVIEW_H, offsetY, 0f, 0f, 0f, 1f, false)
            preview.setBackgroundBitmap(next)
            currentBg?.recycle()
            currentBg = next
        }

        fun addSlider(label: String, initial: Float, min: Float, onChange: (Float) -> Unit): Pair<TextView, SeekBar> {
            val tv = TextView(activity).apply {
                setTextColor(activity.getColor(R.color.text_muted))
                textSize = 12f
                setPadding(0, (10 * density).toInt(), 0, 0)
            }
            val sb = SeekBar(activity).apply {
                max = 100
                progress = (initial.coerceIn(min, 1f) * 100).roundToInt()
            }
            tv.text = "$label: ${sb.progress}%"
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    tv.text = "$label: $p%"
                    if (fromUser) onChange((p / 100f).coerceAtLeast(min))
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
            root.addView(tv)
            root.addView(sb)
            return tv to sb
        }

        root.addView(TextView(activity).apply {
            text = if (hasWm) {
                "Seret watermark langsung di preview 16:9 atau gunakan slider."
            } else {
                "Preview 16:9 (1280×720). Geser untuk memilih bagian gambar."
            }
            textSize = 11f
            setTextColor(activity.getColor(R.color.text_muted))
            setPadding(0, (6 * density).toInt(), 0, 0)
        })

        addSlider("Crop atas-bawah", offsetY, 0f) {
            offsetY = it
            refreshCrop()
        }

        if (hasWm) {
            val (xLabel, xSeek) = addSlider("Posisi X watermark", wmX, 0f) {
                wmX = it
                preview.wmXPct = wmX
            }
            val (yLabel, ySeek) = addSlider("Posisi Y watermark", wmY, 0f) {
                wmY = it
                preview.wmYPct = wmY
            }
            addSlider("Ukuran watermark", wmScale, 0.05f) {
                wmScale = it
                preview.wmScale = wmScale
                wmX = preview.wmXPct
                wmY = preview.wmYPct
                xSeek.progress = (wmX * 100).roundToInt()
                ySeek.progress = (wmY * 100).roundToInt()
                xLabel.text = "Posisi X watermark: ${xSeek.progress}%"
                yLabel.text = "Posisi Y watermark: ${ySeek.progress}%"
            }
            addSlider("Transparansi watermark", wmOpacity, 0.1f) {
                wmOpacity = it
                preview.wmOpacity = wmOpacity
            }
            preview.onPositionChanged = { nx, ny ->
                wmX = nx
                wmY = ny
                xSeek.progress = (nx * 100).roundToInt()
                ySeek.progress = (ny * 100).roundToInt()
                xLabel.text = "Posisi X watermark: ${xSeek.progress}%"
                yLabel.text = "Posisi Y watermark: ${ySeek.progress}%"
            }
        }

        refreshCrop()

        val scroll = ScrollView(activity).apply { addView(root) }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("Preview Thumbnail 16:9")
            .setView(scroll)
            .setPositiveButton("Pakai", null)
            .setNegativeButton("Batal") { _, _ -> onReady(null) }
            .setOnDismissListener {
                currentBg?.recycle()
                currentBg = null
                wmBmp?.recycle()
            }
            .create()

        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val finalBmp = render(
                    src, wmBmp, OUT_W, OUT_H,
                    offsetY, wmScale, wmX, wmY, wmOpacity, hasWm
                )
                val file = saveJpeg(activity, finalBmp, "thumb_final_${System.currentTimeMillis()}.jpg")
                finalBmp.recycle()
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
