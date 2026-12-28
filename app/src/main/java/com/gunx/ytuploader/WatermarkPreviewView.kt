package com.gunx.ytuploader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.roundToInt

/**
 * Preview thumbnail berasio 16:9 (1280x720) untuk menampilkan dan mengatur posisi watermark
 * secara interaktif (drag-and-drop langsung di atas kanvas).
 *
 * Koordinat `xPct`, `yPct`, `scale`, dan `opacity` identik dengan `WatermarkManager.apply()`
 * serta `ThumbnailEditor.render()`.
 */
class WatermarkPreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var interactive: Boolean = true
    var showBadge: Boolean = true

    private var backgroundBmp: Bitmap? = null
    private var watermarkBmp: Bitmap? = null

    var wmScale: Float = 0.2f
        set(value) {
            field = value.coerceIn(0.05f, 1.0f)
            clampPosition()
            invalidate()
        }

    var wmXPct: Float = 0.05f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    var wmYPct: Float = 0.05f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    var wmOpacity: Float = 0.8f
        set(value) {
            field = value.coerceIn(0.1f, 1.0f)
            invalidate()
        }

    var onPositionChanged: ((xPct: Float, yPct: Float) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val cornerRadius = 12f * density
    private val clipPath = Path()
    private val boundsRect = RectF()
    private val drawRect = RectF()
    private val srcRect = Rect()
    private val wmDstRect = RectF()

    private val checkerLight = Paint().apply { color = Color.parseColor("#1E293B") }
    private val checkerDark = Paint().apply { color = Color.parseColor("#141E30") }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(65, 241, 245, 249)
        strokeWidth = 1f * density
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(6f * density, 6f * density), 0f)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#334155")
        strokeWidth = 1.5f * density
        style = Paint.Style.STROKE
    }
    private val wmOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#14B8A6")
        strokeWidth = 1.5f * density
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(5f * density, 4f * density), 0f)
    }
    private val wmPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(175, 11, 17, 32)
    }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F1F5F9")
        textSize = 10f * density
        isFakeBoldText = true
    }

    private var dragging = false
    private var grabOffsetX = 0f
    private var grabOffsetY = 0f

    fun setBackgroundBitmap(bmp: Bitmap?) {
        backgroundBmp = bmp
        invalidate()
    }

    fun setWatermarkBitmap(bmp: Bitmap?) {
        watermarkBmp = bmp
        clampPosition()
        invalidate()
    }

    /** Atur posisi watermark ke 1 dari 7 titik preset cepat dengan margin aman. */
    fun snapTo(preset: String, marginPct: Float = 0.04f) {
        val wm = watermarkBmp ?: return
        val wRatio = wmScale.coerceIn(0.05f, 1.0f)
        val hRatio = computeHeightRatio(wm, wRatio)
        val xLeft = marginPct.coerceIn(0f, (1f - wRatio).coerceAtLeast(0f))
        val xCenter = ((1f - wRatio) / 2f).coerceAtLeast(0f)
        val xRight = (1f - wRatio - marginPct).coerceAtLeast(0f)
        val yTop = marginPct.coerceIn(0f, (1f - hRatio).coerceAtLeast(0f))
        val yCenter = ((1f - hRatio) / 2f).coerceAtLeast(0f)
        val yBottom = (1f - hRatio - marginPct).coerceAtLeast(0f)

        val (nx, ny) = when (preset) {
            "tl" -> xLeft to yTop
            "tc" -> xCenter to yTop
            "tr" -> xRight to yTop
            "c" -> xCenter to yCenter
            "bl" -> xLeft to yBottom
            "bc" -> xCenter to yBottom
            "br" -> xRight to yBottom
            else -> wmXPct to wmYPct
        }
        wmXPct = nx
        wmYPct = ny
        onPositionChanged?.invoke(wmXPct, wmYPct)
    }

    private fun computeHeightRatio(wm: Bitmap, widthRatio: Float): Float {
        if (wm.width <= 0 || wm.height <= 0) return 0f
        // Pada rasio kanvas 16:9, tinggi relatif = (wm.height / wm.width) * widthRatio * (16 / 9)
        return (wm.height.toFloat() / wm.width.toFloat()) * widthRatio * (16f / 9f)
    }

    private fun clampPosition() {
        val wm = watermarkBmp ?: return
        val maxX = (1f - wmScale).coerceAtLeast(0f)
        val maxY = (1f - computeHeightRatio(wm, wmScale)).coerceAtLeast(0f)
        wmXPct = wmXPct.coerceIn(0f, maxX)
        wmYPct = wmYPct.coerceIn(0f, maxY)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = (w * 9f / 16f).roundToInt().coerceAtLeast(1)
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        boundsRect.set(0f, 0f, w.toFloat(), h.toFloat())
        clipPath.reset()
        clipPath.addRoundRect(boundsRect, cornerRadius, cornerRadius, Path.Direction.CW)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.save()
        canvas.clipPath(clipPath)

        val bg = backgroundBmp
        if (bg != null && !bg.isRecycled) {
            drawCenterCrop(canvas, bg, w, h)
        } else {
            drawCheckerboard(canvas, w, h)
        }

        if (interactive) {
            // Garis bantu sepertiga (rule of thirds)
            canvas.drawLine(w / 3f, 0f, w / 3f, h, guidePaint)
            canvas.drawLine(w * 2f / 3f, 0f, w * 2f / 3f, h, guidePaint)
            canvas.drawLine(0f, h / 3f, w, h / 3f, guidePaint)
            canvas.drawLine(0f, h * 2f / 3f, w, h * 2f / 3f, guidePaint)
        }

        val wm = watermarkBmp
        if (wm != null && !wm.isRecycled) {
            val tw = (w * wmScale).coerceAtLeast(1f)
            val th = (wm.height.toFloat() * tw / wm.width.coerceAtLeast(1)).coerceAtLeast(1f)
            val left = w * wmXPct
            val top = h * wmYPct
            wmDstRect.set(left, top, left + tw, top + th)
            wmPaint.alpha = (wmOpacity * 255f).roundToInt().coerceIn(0, 255)
            canvas.drawBitmap(wm, null, wmDstRect, wmPaint)
            if (interactive) {
                canvas.drawRect(wmDstRect, wmOutlinePaint)
            }
        }

        if (showBadge) {
            val label = "16:9"
            val tw = badgeTextPaint.measureText(label)
            val px = 7f * density
            val py = 4f * density
            val bx = 8f * density
            val by = 8f * density
            drawRect.set(bx, by, bx + tw + px * 2f, by + badgeTextPaint.textSize + py * 1.8f)
            canvas.drawRoundRect(drawRect, 6f * density, 6f * density, badgeBgPaint)
            canvas.drawText(label, bx + px, by + badgeTextPaint.textSize + py * 0.6f, badgeTextPaint)
        }

        canvas.restore()
        canvas.drawRoundRect(
            RectF(1f, 1f, w - 1f, h - 1f),
            cornerRadius,
            cornerRadius,
            borderPaint
        )
    }

    private fun drawCheckerboard(canvas: Canvas, w: Float, h: Float) {
        val tile = (if (interactive) 18f else 10f) * density
        val cols = (w / tile).toInt() + 1
        val rows = (h / tile).toInt() + 1
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val p = if ((r + c) % 2 == 0) checkerLight else checkerDark
                canvas.drawRect(c * tile, r * tile, (c + 1) * tile, (r + 1) * tile, p)
            }
        }
    }

    private fun drawCenterCrop(canvas: Canvas, bmp: Bitmap, dstW: Float, dstH: Float) {
        val targetRatio = dstW / dstH
        val srcRatio = bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()
        if (srcRatio > targetRatio) {
            val cw = (bmp.height * targetRatio).toInt().coerceAtLeast(1)
            val sx = ((bmp.width - cw) / 2).coerceAtLeast(0)
            srcRect.set(sx, 0, sx + cw, bmp.height)
        } else {
            val ch = (bmp.width / targetRatio).toInt().coerceAtLeast(1)
            val sy = ((bmp.height - ch) / 2).coerceAtLeast(0)
            srcRect.set(0, sy, bmp.width, sy + ch)
        }
        drawRect.set(0f, 0f, dstW, dstH)
        canvas.drawBitmap(bmp, srcRect, drawRect, bgPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!interactive) return false
        val wm = watermarkBmp ?: return false
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val tw = (w * wmScale).coerceAtLeast(1f)
        val th = (wm.height.toFloat() * tw / wm.width.coerceAtLeast(1)).coerceAtLeast(1f)
        val maxX = (1f - tw / w).coerceAtLeast(0f)
        val maxY = (1f - th / h).coerceAtLeast(0f)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragging = true
                val curLeft = w * wmXPct
                val curTop = h * wmYPct
                if (event.x in curLeft..(curLeft + tw) && event.y in curTop..(curTop + th)) {
                    grabOffsetX = event.x - curLeft
                    grabOffsetY = event.y - curTop
                } else {
                    grabOffsetX = tw / 2f
                    grabOffsetY = th / 2f
                    wmXPct = ((event.x - grabOffsetX) / w).coerceIn(0f, maxX)
                    wmYPct = ((event.y - grabOffsetY) / h).coerceIn(0f, maxY)
                    onPositionChanged?.invoke(wmXPct, wmYPct)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) return false
                wmXPct = ((event.x - grabOffsetX) / w).coerceIn(0f, maxX)
                wmYPct = ((event.y - grabOffsetY) / h).coerceIn(0f, maxY)
                onPositionChanged?.invoke(wmXPct, wmYPct)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()
}
