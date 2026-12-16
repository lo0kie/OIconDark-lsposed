package com.lookie.oicon.hooks

import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity

internal class LayeredIconBackgroundDrawable(
    gradient: Drawable,
    details: Drawable,
) : LayerDrawable(arrayOf(gradient, details)) {
    init {
        setLayerGravity(0, Gravity.FILL)
        setLayerGravity(1, Gravity.FILL)
    }
}
