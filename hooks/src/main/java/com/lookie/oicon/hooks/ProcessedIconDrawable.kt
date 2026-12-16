package com.lookie.oicon.hooks

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LightingColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable

internal class ProcessedIconDrawable private constructor(
    private val bitmap: Bitmap,
) : Drawable() {
    private val paint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val sourceBounds = Rect(0, 0, bitmap.width, bitmap.height)
    private val destinationBounds = Rect()
    private val constantState = BitmapState(bitmap)

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty) return
        val darkFilter = colorFilter
        if (isSystemDarkFilter(darkFilter)) {
            paint.colorFilter = null
        }
        destinationBounds.set(bounds)
        canvas.drawBitmap(bitmap, sourceBounds, destinationBounds, paint)
        paint.colorFilter = darkFilter
    }

    override fun setAlpha(alpha: Int) {
        val clampedAlpha = alpha.coerceIn(0, 255)
        if (paint.alpha == clampedAlpha) return
        paint.alpha = clampedAlpha
        invalidateSelf()
    }

    override fun getAlpha(): Int = paint.alpha

    override fun setColorFilter(colorFilter: ColorFilter?) {
        if (isSystemDarkFilter(colorFilter)) return
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    override fun getIntrinsicWidth(): Int = bitmap.width

    override fun getIntrinsicHeight(): Int = bitmap.height

    override fun getConstantState(): ConstantState = constantState

    override fun mutate(): Drawable = this

    private fun isSystemDarkFilter(colorFilter: ColorFilter?): Boolean {
        if (colorFilter !is LightingColorFilter) return false
        if (colorFilter.colorAdd != 0) return false
        val multiply = colorFilter.colorMultiply
        val red = (multiply ushr 16) and 0xFF
        val green = (multiply ushr 8) and 0xFF
        val blue = multiply and 0xFF
        return red == green && green == blue && red in DARK_FILTER_MIN..DARK_FILTER_MAX
    }

    private class BitmapState(
        private val bitmap: Bitmap,
    ) : ConstantState() {
        override fun newDrawable(): Drawable = ProcessedIconDrawable(bitmap)

        override fun newDrawable(resources: Resources?): Drawable = ProcessedIconDrawable(bitmap)

        override fun getChangingConfigurations(): Int = 0
    }

    companion object {
        private const val DARK_FILTER_MIN = 160
        private const val DARK_FILTER_MAX = 245

        fun create(bitmap: Bitmap): ProcessedIconDrawable = ProcessedIconDrawable(bitmap)
    }
}
