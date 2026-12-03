package fi.kuvatasku

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.ImageView
import kotlin.math.abs
import kotlin.math.min

/** Gallerian katselukuva: sovitus, nipistys, kaksoisnapautus ja vaakapyyhkäisy.
 * Sovitustasolla vaakapyyhkäisy vaihtaa kuvaa; suurennettuna liike siirtää kuvaa.
 */
class ZoomImageView(context: Context, private val next: (Int) -> Unit) : ImageView(context) {
    // Näkymätyökalut voivat luoda katselukuvan ilman median vaihtokäsittelijää.
    constructor(context: Context) : this(context, {})

    private val transform = Matrix()
    private var base = 1f
    private var zoom = 1f
    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var scaled = false
    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            scaled = true
            scale((zoom * detector.scaleFactor).coerceIn(1f, 5f), detector.focusX, detector.focusY)
            return true
        }
    })
    private val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent) = true
        override fun onDoubleTap(event: MotionEvent): Boolean { scale(if (zoom > 1.1f) 1f else 2.5f, event.x, event.y); return true }
        override fun onSingleTapConfirmed(event: MotionEvent): Boolean { performClick(); return true }
    })
    init { scaleType = ScaleType.MATRIX; contentDescription = context.getString(R.string.kuva_suurenna_nipistamalla_vaihda_kuvaa_pyyhkaisemalla) }
    override fun setImageBitmap(bitmap: Bitmap?) { super.setImageBitmap(bitmap); reset() }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w, h, oldw, oldh); reset() }
    private fun reset() {
        val image = drawable ?: return
        if (width == 0 || height == 0) return
        base = min(width.toFloat() / image.intrinsicWidth, height.toFloat() / image.intrinsicHeight)
        zoom = 1f
        transform.reset(); transform.postScale(base, base)
        transform.postTranslate((width - image.intrinsicWidth * base) / 2, (height - image.intrinsicHeight * base) / 2)
        imageMatrix = transform
    }
    private fun scale(value: Float, x: Float, y: Float) {
        if (value == 1f) { reset(); return }
        transform.postScale(value / zoom, value / zoom, x, y); zoom = value; clamp()
    }
    private fun clamp() {
        val image = drawable ?: return
        val rect = RectF(0f, 0f, image.intrinsicWidth.toFloat(), image.intrinsicHeight.toFloat())
        transform.mapRect(rect)
        val dx = if (rect.width() < width) (width - rect.width()) / 2 - rect.left else when { rect.left > 0 -> -rect.left; rect.right < width -> width - rect.right; else -> 0f }
        val dy = if (rect.height() < height) (height - rect.height()) / 2 - rect.top else when { rect.top > 0 -> -rect.top; rect.bottom < height -> height - rect.bottom; else -> 0f }
        transform.postTranslate(dx, dy); imageMatrix = transform
    }
    // GestureDetector kutsuu performClick()-metodia onSingleTapConfirmed-haarassa.
    // ACTION_UP-kutsu tässä aiheuttaisi myös pyyhkäisyjen ja kaksoisnapautusten klikkaukset.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        pinch.onTouchEvent(event); taps.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y; lastX = event.x; lastY = event.y; scaled = false }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount == 1 && zoom > 1.01f && !pinch.isInProgress) { transform.postTranslate(event.x - lastX, event.y - lastY); clamp() }
                lastX = event.x; lastY = event.y
            }
            MotionEvent.ACTION_UP -> if (!scaled && zoom <= 1.01f && abs(event.x - downX) > 64 * resources.displayMetrics.density && abs(event.x - downX) > abs(event.y - downY) * 1.5f) next(if (event.x < downX) 1 else -1)
        }
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }
}
