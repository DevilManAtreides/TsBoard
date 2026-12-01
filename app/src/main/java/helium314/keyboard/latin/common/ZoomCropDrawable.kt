// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.common

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import kotlin.math.max

/** Set while the keyboard is temporarily taller than usual (emoji search, expanded GIF panel). */
object BackgroundZoom {
    @JvmField @Volatile var active = false
}

/**
 * Keyboard background that keeps its normal look at the normal keyboard size. While the keyboard is taller than that
 * ([BackgroundZoom.active]) the image is zoomed to cover the larger area and cropped, instead of being stretched.
 */
class ZoomCropDrawable(private val base: Drawable) : Drawable() {
    private var refW = 0
    private var refH = 0

    override fun onBoundsChange(bounds: Rect) {
        if (!BackgroundZoom.active && bounds.width() > 0 && bounds.height() > 0) {
            refW = bounds.width()
            refH = bounds.height()
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (!BackgroundZoom.active || refH <= 0 || refW <= 0 || b.height() <= refH + 1) {
            base.setBounds(b.left, b.top, b.right, b.bottom)
            base.draw(canvas)
            return
        }
        // the normal (refW x refH) picture, scaled uniformly until it covers the whole area, centered
        val scale = max(b.width() / refW.toFloat(), b.height() / refH.toFloat())
        val w = (refW * scale).toInt()
        val h = (refH * scale).toInt()
        val left = b.left + (b.width() - w) / 2
        val top = b.top + (b.height() - h) / 2
        canvas.save()
        canvas.clipRect(b)
        base.setBounds(left, top, left + w, top + h)
        base.draw(canvas)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) { base.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { base.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    override fun getIntrinsicWidth() = base.intrinsicWidth
    override fun getIntrinsicHeight() = base.intrinsicHeight
}
