package com.lookie.oicon.hooks

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal class IconProcessingContext {
    private var workspace: PixelWorkspace? = null

    fun acquire(area: Int): PixelWorkspace {
        val current = workspace
        if (current != null && current.capacity >= area) return current
        return PixelWorkspace(area).also { workspace = it }
    }
}

internal class PixelWorkspace(val capacity: Int) {
    val pixels = IntArray(capacity)
    val sourcePixels = IntArray(capacity)
    val labels = IntArray(capacity)
    val queue = IntArray(capacity)
}

internal object IconForegroundProcessor {
    private const val ANALYSIS_SIZE = 64
    private const val OUTPUT_SIZE = 192
    private const val TRANSPARENT_ALPHA = 16
    private const val PANEL_ALPHA = 8
    private const val PANEL_CORE_ALPHA = 96
    private const val PANEL_TOLERANCE = 18
    private const val PANEL_UNIFORMITY = 18f
    private const val PANEL_MIN_CHROMA = 70
    private const val PANEL_NEUTRAL_LUMINANCE = 160
    private const val PANEL_NEUTRAL_CHROMA = 32
    private const val PANEL_AREA_FRACTION = 0.25f
    private const val PANEL_CORE_FRACTION = 0.20f
    private const val PANEL_BOX_FRACTION = 0.55f
    private const val PANEL_FRAME_INSET = 0.15f
    private const val PANEL_FRAME_SAMPLE_MARGIN = 0.20f
    private const val PANEL_FRAME_MIN_COVERAGE = 0.70f
    private const val PANEL_CENTER_TOLERANCE = 0.15f
    private const val PANEL_GRADIENT_DISTANCE = 120
    private const val PANEL_MASK_MIN_AREA_FRACTION = 0.20f
    private const val PANEL_MASK_MIN_BOX_FRACTION = 0.45f
    private const val PANEL_MASK_MIN_FILL = 0.90f
    private const val PANEL_MASK_MAX_ASPECT = 1.35f
    private const val SLAB_GROUP_COLOR_TOLERANCE = 48
    private const val SLAB_GROUP_MARGIN_FRACTION = 0.08f
    private const val SLAB_MIN_AREA_FRACTION = 0.03f
    private const val SLAB_MIN_SPAN_FRACTION = 0.70f
    private const val SLAB_MIN_FILL = 0.30f
    private const val SLAB_MIN_TOTAL_FRACTION = 0.15f
    private const val SLAB_CONTAINMENT_MARGIN = 2
    private const val FALLBACK_MIN_COMPONENT_SIZE = 4
    private const val MAX_FALLBACK_COMPONENTS = 512
    private const val MIN_REMAINING_FRACTION = 0.015f
    private const val BACKGROUND_MIN_REMAINING_FRACTION = 0.005f
    private const val MIN_RESULT_VISIBLE_FRACTION = 0.01f
    private const val MAX_LOGO_COVERAGE = 0.85f
    private const val DARK_LUMINANCE = 110
    private const val DARK_FRACTION = 0.20f
    private const val DARK_BORDER_LUMINANCE = 70
    private const val DARK_BORDER_CHROMA = 20
    private const val DARK_BORDER_FRACTION = 0.50f
    private const val BORDER_THICKNESS_DIVISOR = 32
    private const val NEUTRAL_CHROMA = 20
    private const val CHROMATIC_MIN_CHROMA = 40
    private const val MONOCHROME_CHROMA_FRACTION = 0.03f
    private const val MONOCHROME_BASE_LUMINANCE = 225f
    private const val MONOCHROME_LUMINANCE_RANGE = 30f
    private const val COMPLEX_NEUTRAL_TARGET = 220f
    private const val COMPLEX_NEUTRAL_WEIGHT = 0.8f
    private const val CHROMATIC_LIFT_LIMIT = 0.50f
    private const val CHROMATIC_TARGET_VALUE = 0.80f
    private const val CHROMATIC_LIFT_GAIN = 0.85f
    private const val UNBLEND_RADIUS = 2
    private const val UNBLEND_SAMPLE_RADIUS = 3
    private const val UNBLEND_MIN_DISTANCE_SQUARED = 2500
    private const val UNBLEND_FULL_COVERAGE = 0.92f
    private const val MATTE_MIN_COVERAGE = 0.05f
    private const val MATTE_FULL_COVERAGE = 0.95f
    private const val MATTE_MAX_RESIDUAL = 60f
    private val monochromeNeutralLift =
        IntArray(256) { pixelLuminance ->
            (
                MONOCHROME_BASE_LUMINANCE +
                    MONOCHROME_LUMINANCE_RANGE * pixelLuminance / 255f
                )
                .roundToInt()
                .coerceIn(0, 255)
        }
    private val complexNeutralLift =
        IntArray(256) { pixelLuminance ->
            if (pixelLuminance >= COMPLEX_NEUTRAL_TARGET) {
                pixelLuminance
            } else {
                (
                    pixelLuminance +
                        (COMPLEX_NEUTRAL_TARGET - pixelLuminance) * COMPLEX_NEUTRAL_WEIGHT
                    )
                    .roundToInt()
                    .coerceIn(0, 255)
            }
        }
    private val chromaticScales =
        FloatArray(256) { maxChannel ->
            val maxValue = maxChannel / 255f
            if (maxValue == 0f || maxValue >= CHROMATIC_LIFT_LIMIT) {
                1f
            } else {
                val weight =
                    ((CHROMATIC_LIFT_LIMIT - maxValue) / CHROMATIC_LIFT_LIMIT).coerceIn(0f, 1f)
                val newValue =
                    maxValue +
                        (CHROMATIC_TARGET_VALUE - maxValue) * weight * CHROMATIC_LIFT_GAIN
                newValue / maxValue
            }
        }
    private val enabledState = intArrayOf(android.R.attr.state_enabled)
    private val analysisWorkspaces =
        object : ThreadLocal<PixelWorkspace>() {
            override fun initialValue(): PixelWorkspace =
                PixelWorkspace(ANALYSIS_SIZE * ANALYSIS_SIZE)
        }

    fun processAdaptiveForeground(
        source: Drawable,
        context: IconProcessingContext,
    ): Drawable? = process(source, context)

    fun processLegacyIcon(
        source: Drawable,
        context: IconProcessingContext,
    ): Drawable? = process(source, context)

    fun processAdaptiveBackground(
        source: Drawable,
        darkBackground: Drawable,
        context: IconProcessingContext,
    ): Drawable =
        runCatching { processBackgroundInternal(source, darkBackground, context) }
            .getOrElse {
                ModuleLog.warnOnce("icon:background:process", "处理图标背景失败，已回退深色背景", it)
                darkBackground
            }

    private fun process(
        source: Drawable,
        context: IconProcessingContext,
    ): Drawable? =
        runCatching { processInternal(source, context) }
            .getOrElse {
                ModuleLog.warnOnce("icon:foreground:process", "处理图标前景失败，已回退原图", it)
                null
            }

    private fun processInternal(
        source: Drawable,
        context: IconProcessingContext,
    ): Drawable? {
        if (source is ProcessedIconDrawable) return null
        if (source is AdaptiveIconDrawable) return null

        val prepared = prepareDrawable(source) ?: return null
        try {
            val output = render(prepared, OUTPUT_SIZE) ?: return null
            var outputOwned = true
            try {
                val analysisBitmap = downsample(output, ANALYSIS_SIZE) ?: return null
                val decision: Decision?
                val fallbackCandidate: Boolean
                try {
                    val analysis = analyze(analysisBitmap)
                    decision = analysis
                    fallbackCandidate =
                        hasPanelMaskFallbackCandidate(
                            analysisBitmap,
                            rejectDarkBackground = true,
                        )
                } finally {
                    analysisBitmap.recycle()
                }
                if (decision == null && !fallbackCandidate) return null

                val workspace = context.acquire(OUTPUT_SIZE * OUTPUT_SIZE)
                var fallbackAttempted = false
                if (
                    fallbackCandidate &&
                        (decision == null || !decision.removePanel)
                ) {
                    fallbackAttempted = true
                    val fallback =
                        applyPanelMaskFallback(
                            bitmap = output,
                            workspace = workspace,
                            requirePanelSeed = true,
                        )
                    if (fallback != null) {
                        outputOwned = false
                        return ProcessedIconDrawable.create(fallback)
                    }
                }
                if (decision == null) return null
                val processed = applyPlan(output, decision, workspace)
                if (processed == null) {
                    if (fallbackCandidate && !fallbackAttempted) {
                        val fallback =
                            applyPanelMaskFallback(
                                bitmap = output,
                                workspace = workspace,
                                requirePanelSeed = true,
                            )
                        if (fallback != null) {
                            outputOwned = false
                            return ProcessedIconDrawable.create(fallback)
                        }
                    }
                    return null
                }
                outputOwned = false
                return ProcessedIconDrawable.create(processed)
            } finally {
                if (outputOwned) output.recycle()
            }
        } finally {
            prepared.ownedBitmap?.recycle()
        }
    }

    private fun processBackgroundInternal(
        source: Drawable,
        darkBackground: Drawable,
        context: IconProcessingContext,
    ): Drawable {
        val prepared = prepareDrawable(source) ?: return darkBackground
        try {
            val output = render(prepared, OUTPUT_SIZE) ?: return darkBackground
            var outputOwned = true
            try {
                val analysisBitmap =
                    downsample(output, ANALYSIS_SIZE) ?: return darkBackground
                val analysisPanel: Panel?
                val fallbackCandidate: Boolean
                try {
                    val panel = findBackgroundPanel(analysisBitmap, analysisWorkspace())
                    analysisPanel = panel
                    fallbackCandidate =
                        panel == null &&
                            hasPanelMaskFallbackCandidate(
                                analysisBitmap,
                                rejectDarkBackground = false,
                            )
                } finally {
                    analysisBitmap.recycle()
                }
                if (analysisPanel == null && !fallbackCandidate) return darkBackground

                val width = output.width
                val height = output.height
                val area = width * height
                val workspace = context.acquire(area)
                if (analysisPanel == null) {
                    val fallback =
                        applyPanelMaskFallback(
                            bitmap = output,
                            workspace = workspace,
                            requirePanelSeed = false,
                            minimumVisibleFraction = BACKGROUND_MIN_REMAINING_FRACTION,
                        ) ?: return darkBackground
                    val details =
                        BitmapDrawable(null, fallback).apply {
                            isFilterBitmap = true
                        }
                    outputOwned = false
                    return LayeredIconBackgroundDrawable(darkBackground, details)
                }

                val pixels = workspace.pixels
                val labels = workspace.labels
                output.getPixels(pixels, 0, width, 0, 0, width, height)
                val panel =
                    findLargestPanel(
                        pixels = pixels,
                        labels = labels,
                        queue = workspace.queue,
                        width = width,
                        height = height,
                        requirePanelSeed = false,
                        minimumRemainingFraction = BACKGROUND_MIN_REMAINING_FRACTION,
                    ).panel
                if (panel == null) return darkBackground

                unblendPanelEdges(pixels, labels, workspace.queue, panel, width, height, area)
                var visible = 0
                var chromatic = 0
                for (index in 0 until area) {
                    if (labels[index] == 0) {
                        pixels[index] = 0
                        continue
                    }
                    val pixel = pixels[index]
                    if ((pixel ushr 24) < TRANSPARENT_ALPHA) continue
                    visible++
                    val red = (pixel ushr 16) and 0xFF
                    val green = (pixel ushr 8) and 0xFF
                    val blue = pixel and 0xFF
                    if (chroma(red, green, blue) >= CHROMATIC_MIN_CHROMA) chromatic++
                }
                val minimumDetails =
                    max(1, (area * BACKGROUND_MIN_REMAINING_FRACTION).roundToInt())
                if (visible < minimumDetails) return darkBackground
                val monochrome = chromatic <= visible * MONOCHROME_CHROMA_FRACTION
                for (index in 0 until area) {
                    val pixel = pixels[index]
                    if ((pixel ushr 24) < TRANSPARENT_ALPHA) continue
                    val lifted = liftPixel(pixel, monochrome)
                    if (lifted != pixel) pixels[index] = lifted
                }
                output.setPixels(pixels, 0, width, 0, 0, width, height)
                val details =
                    BitmapDrawable(null, output).apply {
                        isFilterBitmap = true
                    }
                val layeredBackground = LayeredIconBackgroundDrawable(darkBackground, details)
                outputOwned = false
                return layeredBackground
            } finally {
                if (outputOwned) output.recycle()
            }
        } finally {
            prepared.ownedBitmap?.recycle()
        }
    }

    private fun findBackgroundPanel(
        bitmap: Bitmap,
        workspace: PixelWorkspace,
    ): Panel? {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = workspace.pixels
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        return findLargestPanel(
            pixels = pixels,
            labels = workspace.labels,
            queue = workspace.queue,
            width = width,
            height = height,
            requirePanelSeed = false,
            minimumRemainingFraction = BACKGROUND_MIN_REMAINING_FRACTION,
        ).panel
    }

    private fun hasPanelMaskFallbackCandidate(
        bitmap: Bitmap,
        rejectDarkBackground: Boolean,
    ): Boolean {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = analysisWorkspace().pixels
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        if (rejectDarkBackground && hasDarkBackground(pixels, width, height)) return false
        return findPanelMask(pixels, width, height) != null
    }

    private fun applyPanelMaskFallback(
        bitmap: Bitmap,
        workspace: PixelWorkspace,
        requirePanelSeed: Boolean,
        minimumVisibleFraction: Float = MIN_RESULT_VISIBLE_FRACTION,
    ): Bitmap? {
        val width = bitmap.width
        val height = bitmap.height
        val area = width * height
        val pixels = workspace.pixels
        val labels = workspace.labels
        val queue = workspace.queue
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val panel = findPanelMask(pixels, width, height) ?: return null

        labels.fill(0, 0, area)
        val components = ArrayList<FallbackComponent>()
        var nextId = 0
        for (start in 0 until area) {
            if (labels[start] != 0) continue
            val seedPixel = pixels[start]
            if ((seedPixel ushr 24) < PANEL_ALPHA) continue
            nextId++
            labels[start] = nextId
            var head = 0
            var tail = 0
            queue[tail++] = start
            var size = 0
            var left = width
            var right = 0
            var top = height
            var bottom = 0
            var touchesBoundary = false

            while (head < tail) {
                val index = queue[head++]
                val pixel = pixels[index]
                size++
                val column = index % width
                val row = index / width
                if (column < left) left = column
                if (column > right) right = column
                if (row < top) top = row
                if (row > bottom) bottom = row
                if (!touchesBoundary && isPanelBoundaryPixel(pixels, width, height, index)) {
                    touchesBoundary = true
                }

                if (column > 0) {
                    val neighbor = index - 1
                    if (
                        labels[neighbor] == 0 &&
                            matchesFallbackNeighbor(pixel, pixels[neighbor], seedPixel)
                    ) {
                        labels[neighbor] = nextId
                        queue[tail++] = neighbor
                    }
                }
                if (column + 1 < width) {
                    val neighbor = index + 1
                    if (
                        labels[neighbor] == 0 &&
                            matchesFallbackNeighbor(pixel, pixels[neighbor], seedPixel)
                    ) {
                        labels[neighbor] = nextId
                        queue[tail++] = neighbor
                    }
                }
                if (row > 0) {
                    val neighbor = index - width
                    if (
                        labels[neighbor] == 0 &&
                            matchesFallbackNeighbor(pixel, pixels[neighbor], seedPixel)
                    ) {
                        labels[neighbor] = nextId
                        queue[tail++] = neighbor
                    }
                }
                if (row + 1 < height) {
                    val neighbor = index + width
                    if (
                        labels[neighbor] == 0 &&
                            matchesFallbackNeighbor(pixel, pixels[neighbor], seedPixel)
                    ) {
                        labels[neighbor] = nextId
                        queue[tail++] = neighbor
                    }
                }
            }

            if (size >= FALLBACK_MIN_COMPONENT_SIZE) {
                components.add(
                    FallbackComponent(
                        id = nextId,
                        size = size,
                        seedPixel = seedPixel,
                        left = left,
                        top = top,
                        right = right,
                        bottom = bottom,
                        touchesBoundary = touchesBoundary,
                    ),
                )
            }
        }

        components.sortByDescending { it.size }
        val candidateCount = min(components.size, MAX_FALLBACK_COMPONENTS)
        if (candidateCount == 0) return null
        val candidates = components.subList(0, candidateCount)
        val groupMargin =
            max(2, (min(panel.width, panel.height) * SLAB_GROUP_MARGIN_FRACTION).roundToInt())
        val assigned = BooleanArray(candidates.size)
        val slabs = ArrayList<FallbackSlab>()
        for (anchorIndex in candidates.indices) {
            if (assigned[anchorIndex]) continue
            val anchor = candidates[anchorIndex]
            assigned[anchorIndex] = true
            val group = mutableListOf(anchor)
            var left = anchor.left
            var right = anchor.right
            var top = anchor.top
            var bottom = anchor.bottom
            var expanded = true
            while (expanded) {
                expanded = false
                for (index in candidates.indices) {
                    if (assigned[index]) continue
                    val component = candidates[index]
                    if (
                        maxChannelDistance(anchor.seedPixel, component.seedPixel) >
                            SLAB_GROUP_COLOR_TOLERANCE
                    ) {
                        continue
                    }
                    if (
                        component.right + groupMargin < left ||
                            component.left > right + groupMargin ||
                            component.bottom + groupMargin < top ||
                            component.top > bottom + groupMargin
                    ) {
                        continue
                    }
                    assigned[index] = true
                    group.add(component)
                    if (component.left < left) left = component.left
                    if (component.right > right) right = component.right
                    if (component.top < top) top = component.top
                    if (component.bottom > bottom) bottom = component.bottom
                    expanded = true
                }
            }

            var totalSize = 0
            var touchesBoundary = false
            for (component in group) {
                totalSize += component.size
                if (component.touchesBoundary) touchesBoundary = true
            }
            val boxWidth = right - left + 1
            val boxHeight = bottom - top + 1
            val spansPanel =
                boxWidth >= panel.width * SLAB_MIN_SPAN_FRACTION ||
                    boxHeight >= panel.height * SLAB_MIN_SPAN_FRACTION
            val fill = totalSize.toFloat() / (boxWidth * boxHeight)
            if (
                !touchesBoundary ||
                    totalSize < panel.visibleCount * SLAB_MIN_AREA_FRACTION ||
                    !spansPanel ||
                    fill < SLAB_MIN_FILL ||
                    (requirePanelSeed && !isPanelSeed(anchor.seedPixel))
            ) {
                continue
            }
            slabs.add(
                FallbackSlab(
                    components = group,
                    size = totalSize,
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom,
                ),
            )
        }

        val primary = slabs.maxByOrNull { it.size } ?: return null
        val selectedIds = BooleanArray(nextId + 1)
        var selectedSize = 0
        for (component in primary.components) {
            val containedInForeground =
                slabs.any { slab ->
                    slab !== primary &&
                        component.left >= slab.left - SLAB_CONTAINMENT_MARGIN &&
                        component.right <= slab.right + SLAB_CONTAINMENT_MARGIN &&
                        component.top >= slab.top - SLAB_CONTAINMENT_MARGIN &&
                        component.bottom <= slab.bottom + SLAB_CONTAINMENT_MARGIN
                }
            if (containedInForeground) continue
            if (!selectedIds[component.id]) {
                selectedIds[component.id] = true
                selectedSize += component.size
            }
        }
        if (selectedSize < panel.visibleCount * SLAB_MIN_TOTAL_FRACTION) return null
        matteFallbackBoundary(
            pixels = pixels,
            sourcePixels = workspace.sourcePixels,
            componentLabels = labels,
            queue = queue,
            selectedIds = selectedIds,
            width = width,
            height = height,
            area = area,
        )
        for (index in 0 until area) {
            if (labels[index] == 0) pixels[index] = 0
        }

        var visible = 0
        var chromatic = 0
        for (index in 0 until area) {
            val pixel = pixels[index]
            if ((pixel ushr 24) < TRANSPARENT_ALPHA) continue
            visible++
            val red = (pixel ushr 16) and 0xFF
            val green = (pixel ushr 8) and 0xFF
            val blue = pixel and 0xFF
            if (chroma(red, green, blue) >= CHROMATIC_MIN_CHROMA) chromatic++
        }
        val minimumVisible = max(1, (area * minimumVisibleFraction).roundToInt())
        if (visible < minimumVisible) return null
        val monochrome = chromatic <= visible * MONOCHROME_CHROMA_FRACTION
        for (index in 0 until area) {
            val pixel = pixels[index]
            if ((pixel ushr 24) < TRANSPARENT_ALPHA) continue
            val lifted = liftPixel(pixel, monochrome)
            if (lifted != pixel) pixels[index] = lifted
        }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        return bitmap
    }

    private fun matteFallbackBoundary(
        pixels: IntArray,
        sourcePixels: IntArray,
        componentLabels: IntArray,
        queue: IntArray,
        selectedIds: BooleanArray,
        width: Int,
        height: Int,
        area: Int,
    ) {
        for (index in 0 until area) {
            componentLabels[index] = if (selectedIds[componentLabels[index]]) 0 else -1
        }

        var head = 0
        var tail = 0
        for (index in 0 until area) {
            if (componentLabels[index] == 0) queue[tail++] = index
        }
        while (head < tail) {
            val index = queue[head++]
            val distance = componentLabels[index]
            if (distance >= UNBLEND_RADIUS) continue
            val column = index % width
            val row = index / width
            if (column > 0) {
                val neighbor = index - 1
                if (
                    componentLabels[neighbor] == -1 &&
                        (pixels[neighbor] ushr 24) >= PANEL_ALPHA
                ) {
                    componentLabels[neighbor] = distance + 1
                    queue[tail++] = neighbor
                }
            }
            if (column + 1 < width) {
                val neighbor = index + 1
                if (
                    componentLabels[neighbor] == -1 &&
                        (pixels[neighbor] ushr 24) >= PANEL_ALPHA
                ) {
                    componentLabels[neighbor] = distance + 1
                    queue[tail++] = neighbor
                }
            }
            if (row > 0) {
                val neighbor = index - width
                if (
                    componentLabels[neighbor] == -1 &&
                        (pixels[neighbor] ushr 24) >= PANEL_ALPHA
                ) {
                    componentLabels[neighbor] = distance + 1
                    queue[tail++] = neighbor
                }
            }
            if (row + 1 < height) {
                val neighbor = index + width
                if (
                    componentLabels[neighbor] == -1 &&
                        (pixels[neighbor] ushr 24) >= PANEL_ALPHA
                ) {
                    componentLabels[neighbor] = distance + 1
                    queue[tail++] = neighbor
                }
            }
        }

        pixels.copyInto(sourcePixels, 0, 0, area)
        for (index in 0 until area) {
            val distance = componentLabels[index]
            if (distance !in 1..UNBLEND_RADIUS) continue
            val original = sourcePixels[index]
            val originalAlpha = original ushr 24
            if (originalAlpha < TRANSPARENT_ALPHA) continue
            val column = index % width
            val row = index / width
            val startRow = max(0, row - UNBLEND_SAMPLE_RADIUS)
            val endRow = min(height - 1, row + UNBLEND_SAMPLE_RADIUS)
            val startColumn = max(0, column - UNBLEND_SAMPLE_RADIUS)
            val endColumn = min(width - 1, column + UNBLEND_SAMPLE_RADIUS)

            var backgroundRed = 0
            var backgroundGreen = 0
            var backgroundBlue = 0
            var backgroundCount = 0
            for (sampleRow in startRow..endRow) {
                val rowOffset = sampleRow * width
                for (sampleColumn in startColumn..endColumn) {
                    val sampleIndex = rowOffset + sampleColumn
                    if (componentLabels[sampleIndex] != 0) continue
                    val sample = sourcePixels[sampleIndex]
                    if ((sample ushr 24) < PANEL_ALPHA) continue
                    backgroundRed += (sample ushr 16) and 0xFF
                    backgroundGreen += (sample ushr 8) and 0xFF
                    backgroundBlue += sample and 0xFF
                    backgroundCount++
                }
            }
            if (backgroundCount == 0) continue
            val backgroundRedAverage = backgroundRed / backgroundCount
            val backgroundGreenAverage = backgroundGreen / backgroundCount
            val backgroundBlueAverage = backgroundBlue / backgroundCount

            var bestDistance = 0
            var bestRed = 0
            var bestGreen = 0
            var bestBlue = 0
            for (sampleRow in startRow..endRow) {
                val rowOffset = sampleRow * width
                for (sampleColumn in startColumn..endColumn) {
                    val sampleIndex = rowOffset + sampleColumn
                    if (componentLabels[sampleIndex] == 0) continue
                    val sample = sourcePixels[sampleIndex]
                    if ((sample ushr 24) < TRANSPARENT_ALPHA) continue
                    val sampleRed = (sample ushr 16) and 0xFF
                    val sampleGreen = (sample ushr 8) and 0xFF
                    val sampleBlue = sample and 0xFF
                    val deltaRed = sampleRed - backgroundRedAverage
                    val deltaGreen = sampleGreen - backgroundGreenAverage
                    val deltaBlue = sampleBlue - backgroundBlueAverage
                    val distanceSquared =
                        deltaRed * deltaRed + deltaGreen * deltaGreen + deltaBlue * deltaBlue
                    if (distanceSquared > bestDistance) {
                        bestDistance = distanceSquared
                        bestRed = sampleRed
                        bestGreen = sampleGreen
                        bestBlue = sampleBlue
                    }
                }
            }
            if (bestDistance < UNBLEND_MIN_DISTANCE_SQUARED) continue

            val pixelRed = (original ushr 16) and 0xFF
            val pixelGreen = (original ushr 8) and 0xFF
            val pixelBlue = original and 0xFF
            val candidateRed = pixelRed - backgroundRedAverage
            val candidateGreen = pixelGreen - backgroundGreenAverage
            val candidateBlue = pixelBlue - backgroundBlueAverage
            val deltaRed = bestRed - backgroundRedAverage
            val deltaGreen = bestGreen - backgroundGreenAverage
            val deltaBlue = bestBlue - backgroundBlueAverage
            val denominator = deltaRed * deltaRed + deltaGreen * deltaGreen + deltaBlue * deltaBlue
            if (denominator == 0) continue
            val coverage =
                (
                    candidateRed * deltaRed +
                        candidateGreen * deltaGreen +
                        candidateBlue * deltaBlue
                    ).toFloat() / denominator
            val clampedCoverage = coverage.coerceIn(0f, 1f)
            val residual =
                max(
                    abs(pixelRed - (backgroundRedAverage + clampedCoverage * deltaRed)),
                    max(
                        abs(pixelGreen - (backgroundGreenAverage + clampedCoverage * deltaGreen)),
                        abs(pixelBlue - (backgroundBlueAverage + clampedCoverage * deltaBlue)),
                    ),
                )
            if (residual > MATTE_MAX_RESIDUAL) continue
            if (clampedCoverage < MATTE_MIN_COVERAGE) {
                pixels[index] = 0
            } else if (clampedCoverage < MATTE_FULL_COVERAGE) {
                val newAlpha = (originalAlpha * clampedCoverage).roundToInt().coerceIn(0, 255)
                pixels[index] =
                    if (newAlpha < TRANSPARENT_ALPHA) {
                        0
                    } else {
                        (newAlpha shl 24) or (bestRed shl 16) or (bestGreen shl 8) or bestBlue
                    }
            }
        }
    }

    private fun findPanelMask(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): PanelMask? {
        var visible = 0
        var left = width
        var right = 0
        var top = height
        var bottom = 0
        for (row in 0 until height) {
            val rowOffset = row * width
            for (column in 0 until width) {
                val pixel = pixels[rowOffset + column]
                if ((pixel ushr 24) < PANEL_ALPHA) continue
                visible++
                if (column < left) left = column
                if (column > right) right = column
                if (row < top) top = row
                if (row > bottom) bottom = row
            }
        }
        if (visible == 0) return null
        val boxWidth = right - left + 1
        val boxHeight = bottom - top + 1
        val area = width * height
        if (
            visible < area * PANEL_MASK_MIN_AREA_FRACTION ||
                boxWidth < width * PANEL_MASK_MIN_BOX_FRACTION ||
                boxHeight < height * PANEL_MASK_MIN_BOX_FRACTION
        ) {
            return null
        }
        val fill = visible.toFloat() / (boxWidth * boxHeight)
        if (fill < PANEL_MASK_MIN_FILL) return null
        val aspect = max(boxWidth.toFloat() / boxHeight, boxHeight.toFloat() / boxWidth)
        if (aspect > PANEL_MASK_MAX_ASPECT) return null
        val centeredX =
            abs((left + right) * 0.5f - (width - 1) * 0.5f) <=
                width * PANEL_CENTER_TOLERANCE
        val centeredY =
            abs((top + bottom) * 0.5f - (height - 1) * 0.5f) <=
                height * PANEL_CENTER_TOLERANCE
        if (!centeredX || !centeredY) return null
        return PanelMask(
            left = left,
            top = top,
            right = right,
            bottom = bottom,
            visibleCount = visible,
        )
    }

    private fun isPanelBoundaryPixel(
        pixels: IntArray,
        width: Int,
        height: Int,
        index: Int,
    ): Boolean {
        val column = index % width
        val row = index / width
        if (column == 0 || column == width - 1 || row == 0 || row == height - 1) return true
        return (pixels[index - 1] ushr 24) < PANEL_ALPHA ||
            (pixels[index + 1] ushr 24) < PANEL_ALPHA ||
            (pixels[index - width] ushr 24) < PANEL_ALPHA ||
            (pixels[index + width] ushr 24) < PANEL_ALPHA
    }

    private fun matchesFallbackNeighbor(
        pixel: Int,
        neighbor: Int,
        seed: Int,
    ): Boolean {
        if ((neighbor ushr 24) < PANEL_ALPHA) return false
        if (maxChannelDistance(pixel, neighbor) > PANEL_TOLERANCE) return false
        return maxChannelDistance(seed, neighbor) <= PANEL_GRADIENT_DISTANCE
    }

    private fun maxChannelDistance(first: Int, second: Int): Int {
        val redDelta =
            abs(((first ushr 16) and 0xFF) - ((second ushr 16) and 0xFF))
        val greenDelta =
            abs(((first ushr 8) and 0xFF) - ((second ushr 8) and 0xFF))
        val blueDelta = abs((first and 0xFF) - (second and 0xFF))
        return max(redDelta, max(greenDelta, blueDelta))
    }

    private fun analyze(bitmap: Bitmap): Decision? {
        val width = bitmap.width
        val height = bitmap.height
        val area = width * height
        val workspace = analysisWorkspace()
        val pixels = workspace.pixels
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        val scan =
            findLargestPanel(
                pixels = pixels,
                labels = workspace.labels,
                queue = workspace.queue,
                width = width,
                height = height,
                collectTotals = true,
            )
        val panel = scan.panel
        if (panel != null) {
            val visible = scan.visibleCount - panel.visibleSize
            if (visible == 0) return null
            val chromatic = scan.chromaticCount - panel.chromaticSize
            return Decision(
                removePanel = true,
                lift = true,
                monochrome = chromatic <= visible * MONOCHROME_CHROMA_FRACTION,
            )
        }

        if (hasDarkBackground(pixels, width, height)) return null
        if (scan.visibleCount == 0) return null
        val coverage = scan.visibleCount.toFloat() / area
        if (coverage > MAX_LOGO_COVERAGE) return null
        val darkFraction = countDarkPixels(pixels, area).toFloat() / scan.visibleCount
        if (darkFraction < DARK_FRACTION) return null
        return Decision(
            removePanel = false,
            lift = true,
            monochrome = scan.chromaticCount <= scan.visibleCount * MONOCHROME_CHROMA_FRACTION,
        )
    }

    private fun hasDarkBackground(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): Boolean {
        val thickness = max(1, min(width, height) / BORDER_THICKNESS_DIVISOR)
        val innerWidth = max(0, width - thickness * 2)
        val innerHeight = max(0, height - thickness * 2)
        val borderPixels = max(1, width * height - innerWidth * innerHeight)
        var visible = 0
        var dark = 0

        for (row in 0 until height) {
            val borderRow = row < thickness || row >= height - thickness
            for (column in 0 until width) {
                if (!borderRow && column >= thickness && column < width - thickness) continue
                val pixel = pixels[row * width + column]
                if ((pixel ushr 24) < TRANSPARENT_ALPHA) continue
                visible++
                val red = (pixel ushr 16) and 0xFF
                val green = (pixel ushr 8) and 0xFF
                val blue = pixel and 0xFF
                if (
                    chroma(red, green, blue) <= DARK_BORDER_CHROMA &&
                        luminance(red, green, blue) <= DARK_BORDER_LUMINANCE
                ) {
                    dark++
                }
            }
        }

        if (visible < borderPixels * 0.10f) return false
        return dark >= visible * DARK_BORDER_FRACTION
    }

    private fun countDarkPixels(pixels: IntArray, area: Int): Int {
        var dark = 0
        for (index in 0 until area) {
            val pixel = pixels[index]
            if ((pixel ushr 24) < TRANSPARENT_ALPHA) continue
            if (
                luminance(
                    (pixel ushr 16) and 0xFF,
                    (pixel ushr 8) and 0xFF,
                    pixel and 0xFF,
                ) <= DARK_LUMINANCE
            ) {
                dark++
            }
        }
        return dark
    }

    private fun applyPlan(
        bitmap: Bitmap,
        decision: Decision,
        workspace: PixelWorkspace,
    ): Bitmap? {
        val width = bitmap.width
        val height = bitmap.height
        val area = width * height
        val pixels = workspace.pixels
        val labels = workspace.labels
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        var changed = false

        if (decision.removePanel) {
            val panel =
                findLargestPanel(
                    pixels = pixels,
                    labels = labels,
                    queue = workspace.queue,
                    width = width,
                    height = height,
                ).panel ?: return null
            if (unblendPanelEdges(pixels, labels, workspace.queue, panel, width, height, area)) {
                changed = true
            }
            for (index in 0 until area) {
                if (labels[index] == 0) {
                    pixels[index] = 0
                    changed = true
                }
            }
        }

        var visible = 0
        if (decision.lift) {
            for (index in 0 until area) {
                val pixel = pixels[index]
                if ((pixel ushr 24) < TRANSPARENT_ALPHA) continue
                visible++
                val lifted = liftPixel(pixel, decision.monochrome)
                if (lifted != pixel) {
                    pixels[index] = lifted
                    changed = true
                }
            }
        } else {
            for (index in 0 until area) {
                if ((pixels[index] ushr 24) >= TRANSPARENT_ALPHA) visible++
            }
        }

        if (!changed) return null
        if (visible < max(1, (area * MIN_RESULT_VISIBLE_FRACTION).roundToInt())) return null
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        return bitmap
    }

    private fun liftPixel(pixel: Int, monochrome: Boolean): Int {
        val alpha = pixel ushr 24
        if (alpha < TRANSPARENT_ALPHA) return pixel
        val red = (pixel ushr 16) and 0xFF
        val green = (pixel ushr 8) and 0xFF
        val blue = pixel and 0xFF
        val maxChannel = max(red, max(green, blue))
        val minChannel = min(red, min(green, blue))
        val pixelChroma = maxChannel - minChannel

        if (pixelChroma <= NEUTRAL_CHROMA) {
            val pixelLuminance = luminance(red, green, blue)
            val value =
                if (monochrome) {
                    monochromeNeutralLift[pixelLuminance]
                } else {
                    complexNeutralLift[pixelLuminance]
                }
            if (value <= pixelLuminance) return pixel
            return (alpha shl 24) or (value shl 16) or (value shl 8) or value
        }

        val scale = chromaticScales[maxChannel]
        if (scale <= 1f) return pixel
        val newRed = (red * scale).roundToInt().coerceIn(0, 255)
        val newGreen = (green * scale).roundToInt().coerceIn(0, 255)
        val newBlue = (blue * scale).roundToInt().coerceIn(0, 255)
        return (alpha shl 24) or (newRed shl 16) or (newGreen shl 8) or newBlue
    }

    private fun unblendPanelEdges(
        pixels: IntArray,
        labels: IntArray,
        queue: IntArray,
        panel: Panel,
        width: Int,
        height: Int,
        area: Int,
    ): Boolean {
        var head = 0
        var tail = 0
        for (index in 0 until area) {
            if (labels[index] == panel.id) {
                labels[index] = 0
                queue[tail++] = index
            } else {
                labels[index] = -1
            }
        }

        while (head < tail) {
            val index = queue[head++]
            val distance = labels[index]
            if (distance >= UNBLEND_RADIUS) continue
            val column = index % width
            val row = index / width
            val nextDistance = distance + 1
            if (column > 0) {
                val neighbor = index - 1
                if (labels[neighbor] == -1) {
                    labels[neighbor] = nextDistance
                    queue[tail++] = neighbor
                }
            }
            if (column + 1 < width) {
                val neighbor = index + 1
                if (labels[neighbor] == -1) {
                    labels[neighbor] = nextDistance
                    queue[tail++] = neighbor
                }
            }
            if (row > 0) {
                val neighbor = index - width
                if (labels[neighbor] == -1) {
                    labels[neighbor] = nextDistance
                    queue[tail++] = neighbor
                }
            }
            if (row + 1 < height) {
                val neighbor = index + width
                if (labels[neighbor] == -1) {
                    labels[neighbor] = nextDistance
                    queue[tail++] = neighbor
                }
            }
        }

        var changed = false
        for (index in 0 until area) {
            val distance = labels[index]
            if (distance !in 1..UNBLEND_RADIUS) continue
            val pixel = pixels[index]
            val alpha = pixel ushr 24
            if (alpha < TRANSPARENT_ALPHA) continue
            val red = (pixel ushr 16) and 0xFF
            val green = (pixel ushr 8) and 0xFF
            val blue = pixel and 0xFF
            val column = index % width
            val row = index / width

            var bestRed = 0
            var bestGreen = 0
            var bestBlue = 0
            var bestDistance = 0
            val startRow = max(0, row - UNBLEND_SAMPLE_RADIUS)
            val endRow = min(height - 1, row + UNBLEND_SAMPLE_RADIUS)
            val startColumn = max(0, column - UNBLEND_SAMPLE_RADIUS)
            val endColumn = min(width - 1, column + UNBLEND_SAMPLE_RADIUS)
            for (sampleRow in startRow..endRow) {
                val sampleRowOffset = sampleRow * width
                for (sampleColumn in startColumn..endColumn) {
                    val sampleIndex = sampleRowOffset + sampleColumn
                    if (sampleIndex == index || labels[sampleIndex] == 0) continue
                    val samplePixel = pixels[sampleIndex]
                    if ((samplePixel ushr 24) < TRANSPARENT_ALPHA) continue
                    val sampleRed = (samplePixel ushr 16) and 0xFF
                    val sampleGreen = (samplePixel ushr 8) and 0xFF
                    val sampleBlue = samplePixel and 0xFF
                    val sampleDeltaRed = sampleRed - panel.seedRed
                    val sampleDeltaGreen = sampleGreen - panel.seedGreen
                    val sampleDeltaBlue = sampleBlue - panel.seedBlue
                    val distanceSquared =
                        sampleDeltaRed * sampleDeltaRed +
                            sampleDeltaGreen * sampleDeltaGreen +
                            sampleDeltaBlue * sampleDeltaBlue
                    if (distanceSquared > bestDistance) {
                        bestDistance = distanceSquared
                        bestRed = sampleRed
                        bestGreen = sampleGreen
                        bestBlue = sampleBlue
                    }
                }
            }
            if (bestDistance < UNBLEND_MIN_DISTANCE_SQUARED) continue

            val candidateRed = red - panel.seedRed
            val candidateGreen = green - panel.seedGreen
            val candidateBlue = blue - panel.seedBlue
            val deltaRed = bestRed - panel.seedRed
            val deltaGreen = bestGreen - panel.seedGreen
            val deltaBlue = bestBlue - panel.seedBlue
            val denominator =
                deltaRed * deltaRed + deltaGreen * deltaGreen + deltaBlue * deltaBlue
            if (denominator == 0) continue
            val coverage =
                (
                    candidateRed * deltaRed +
                        candidateGreen * deltaGreen +
                        candidateBlue * deltaBlue
                    ).toFloat() / denominator
            val clampedCoverage = coverage.coerceIn(0f, 1f)
            if (clampedCoverage >= UNBLEND_FULL_COVERAGE) continue
            val newAlpha = (alpha * clampedCoverage).roundToInt().coerceIn(0, 255)
            val updated =
                if (newAlpha < TRANSPARENT_ALPHA) {
                    0
                } else {
                    (newAlpha shl 24) or (bestRed shl 16) or (bestGreen shl 8) or bestBlue
                }
            if (updated != pixel) {
                pixels[index] = updated
                changed = true
            }
        }
        return changed
    }

    private fun findLargestPanel(
        pixels: IntArray,
        labels: IntArray,
        queue: IntArray,
        width: Int,
        height: Int,
        requirePanelSeed: Boolean = true,
        minimumRemainingFraction: Float = MIN_REMAINING_FRACTION,
        collectTotals: Boolean = false,
    ): PanelScan {
        val area = width * height
        labels.fill(0, 0, area)
        var visibleCount = 0
        var chromaticCount = 0
        if (collectTotals) {
            for (index in 0 until area) {
                val pixel = pixels[index]
                if ((pixel ushr 24) < TRANSPARENT_ALPHA) continue
                visibleCount++
                val red = (pixel ushr 16) and 0xFF
                val green = (pixel ushr 8) and 0xFF
                val blue = pixel and 0xFF
                if (chroma(red, green, blue) >= CHROMATIC_MIN_CHROMA) chromaticCount++
            }
        } else {
            for (index in 0 until area) {
                if ((pixels[index] ushr 24) >= TRANSPARENT_ALPHA) visibleCount++
            }
        }

        var nextLabel = 0
        var best: Panel? = null

        val minimumArea = (area * PANEL_AREA_FRACTION).roundToInt()
        val minimumCore = (area * PANEL_CORE_FRACTION).roundToInt()
        val minimumBoxWidth = (width * PANEL_BOX_FRACTION).roundToInt()
        val minimumBoxHeight = (height * PANEL_BOX_FRACTION).roundToInt()
        val minimumRemaining = max(1, (area * minimumRemainingFraction).roundToInt())

        for (start in 0 until area) {
            if (labels[start] != 0) continue
            val seed = pixels[start]
            if ((seed ushr 24) < PANEL_ALPHA) continue
            if (requirePanelSeed && !isPanelSeed(seed)) continue
            val seedRed = (seed ushr 16) and 0xFF
            val seedGreen = (seed ushr 8) and 0xFF
            val seedBlue = seed and 0xFF
            nextLabel++
            var head = 0
            var tail = 0
            queue[tail++] = start
            labels[start] = nextLabel
            var size = 0
            var visibleSize = 0
            var coreSize = 0
            var left = width
            var right = 0
            var top = height
            var bottom = 0
            var borderMask = 0

            while (head < tail) {
                val index = queue[head++]
                val pixel = pixels[index]
                val alpha = pixel ushr 24
                size++
                if (alpha >= TRANSPARENT_ALPHA) visibleSize++
                if (alpha >= PANEL_CORE_ALPHA) coreSize++
                val column = index % width
                val row = index / width
                if (column < left) left = column
                if (column > right) right = column
                if (row < top) top = row
                if (row > bottom) bottom = row
                if (column == 0) borderMask = borderMask or 1
                if (column == width - 1) borderMask = borderMask or 2
                if (row == 0) borderMask = borderMask or 4
                if (row == height - 1) borderMask = borderMask or 8

                if (column > 0) {
                    val neighbor = index - 1
                    if (
                        labels[neighbor] == 0 &&
                            matchesSeed(pixels[neighbor], seedRed, seedGreen, seedBlue)
                    ) {
                        labels[neighbor] = nextLabel
                        queue[tail++] = neighbor
                    }
                }
                if (column + 1 < width) {
                    val neighbor = index + 1
                    if (
                        labels[neighbor] == 0 &&
                            matchesSeed(pixels[neighbor], seedRed, seedGreen, seedBlue)
                    ) {
                        labels[neighbor] = nextLabel
                        queue[tail++] = neighbor
                    }
                }
                if (row > 0) {
                    val neighbor = index - width
                    if (
                        labels[neighbor] == 0 &&
                            matchesSeed(pixels[neighbor], seedRed, seedGreen, seedBlue)
                    ) {
                        labels[neighbor] = nextLabel
                        queue[tail++] = neighbor
                    }
                }
                if (row + 1 < height) {
                    val neighbor = index + width
                    if (
                        labels[neighbor] == 0 &&
                            matchesSeed(pixels[neighbor], seedRed, seedGreen, seedBlue)
                    ) {
                        labels[neighbor] = nextLabel
                        queue[tail++] = neighbor
                    }
                }
            }

            val componentWidth = right - left + 1
            val componentHeight = bottom - top + 1
            if (
                size < minimumArea ||
                    coreSize < minimumCore ||
                    componentWidth < minimumBoxWidth ||
                    componentHeight < minimumBoxHeight ||
                    visibleCount - visibleSize < minimumRemaining
            ) {
                continue
            }
            val centeredX =
                abs((left + right) * 0.5f - (width - 1) * 0.5f) <=
                    width * PANEL_CENTER_TOLERANCE
            val centeredY =
                abs((top + bottom) * 0.5f - (height - 1) * 0.5f) <=
                    height * PANEL_CENTER_TOLERANCE
            if (!centeredX || !centeredY) continue
            if (
                borderMask.countOneBits() < 3 &&
                    frameCoverage(labels, width, left, top, right, bottom, nextLabel) <
                    PANEL_FRAME_MIN_COVERAGE
            ) {
                continue
            }

            var luminanceSum = 0L
            var luminanceSquareSum = 0L
            for (queueIndex in 0 until tail) {
                val pixel = pixels[queue[queueIndex]]
                val pixelLuminance =
                    luminance(
                        (pixel ushr 16) and 0xFF,
                        (pixel ushr 8) and 0xFF,
                        pixel and 0xFF,
                    )
                luminanceSum += pixelLuminance
                luminanceSquareSum += pixelLuminance.toLong() * pixelLuminance
            }
            val mean = luminanceSum.toFloat() / size
            val deviation =
                sqrt(
                    (luminanceSquareSum.toFloat() / size - mean * mean).coerceAtLeast(0f),
                )
            if (deviation > PANEL_UNIFORMITY) continue

            if (best == null || size > best.size) {
                var chromaticSize = 0
                for (queueIndex in 0 until tail) {
                    val pixel = pixels[queue[queueIndex]]
                    if ((pixel ushr 24) < TRANSPARENT_ALPHA) continue
                    if (
                        chroma(
                            (pixel ushr 16) and 0xFF,
                            (pixel ushr 8) and 0xFF,
                            pixel and 0xFF,
                        ) >= CHROMATIC_MIN_CHROMA
                    ) {
                        chromaticSize++
                    }
                }
                best =
                    Panel(
                        id = nextLabel,
                        size = size,
                        seedRed = seedRed,
                        seedGreen = seedGreen,
                        seedBlue = seedBlue,
                        visibleSize = visibleSize,
                        chromaticSize = chromaticSize,
                    )
            }
        }
        return PanelScan(
            panel = best,
            visibleCount = visibleCount,
            chromaticCount = chromaticCount,
        )
    }

    private fun frameCoverage(
        labels: IntArray,
        width: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        id: Int,
    ): Float {
        val boxWidth = right - left + 1
        val boxHeight = bottom - top + 1
        val insetX = max(1, (boxWidth * PANEL_FRAME_INSET).roundToInt())
        val insetY = max(1, (boxHeight * PANEL_FRAME_INSET).roundToInt())
        val leftInset = left + insetX
        val rightInset = right - insetX
        val topInset = top + insetY
        val bottomInset = bottom - insetY
        if (leftInset > rightInset || topInset > bottomInset) return 0f

        val padX =
            max(1, ((rightInset - leftInset + 1) * PANEL_FRAME_SAMPLE_MARGIN).roundToInt())
        val padY =
            max(1, ((bottomInset - topInset + 1) * PANEL_FRAME_SAMPLE_MARGIN).roundToInt())
        var matched = 0
        var total = 0
        if (leftInset + padX <= rightInset - padX) {
            for (column in leftInset + padX..rightInset - padX) {
                if (labels[topInset * width + column] == id) matched++
                if (labels[bottomInset * width + column] == id) matched++
                total += 2
            }
        }
        if (topInset + padY <= bottomInset - padY) {
            for (row in topInset + padY..bottomInset - padY) {
                if (labels[row * width + leftInset] == id) matched++
                if (labels[row * width + rightInset] == id) matched++
                total += 2
            }
        }
        return if (total == 0) 0f else matched.toFloat() / total
    }

    private fun analysisWorkspace(): PixelWorkspace =
        analysisWorkspaces.get() ?: PixelWorkspace(ANALYSIS_SIZE * ANALYSIS_SIZE)

    private fun render(prepared: PreparedDrawable, size: Int): Bitmap? {
        val drawable = prepared.drawable
        val bitmap =
            runCatching { Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888) }
                .onFailure {
                    ModuleLog.warnOnce("icon:render:bitmap", "创建图标渲染位图失败，跳过处理", it)
                }
                .getOrNull()
                ?: return null
        val previousBounds = Rect(drawable.bounds)
        val previousState = drawable.state
        val previousFilter = drawable.colorFilter

        return try {
            drawable.colorFilter = null
            drawable.state = enabledState
            drawable.setBounds(0, 0, size, size)
            drawable.draw(Canvas(bitmap))
            bitmap
        } catch (error: Throwable) {
            ModuleLog.warnOnce("icon:render:draw", "绘制图标图层失败，跳过处理", error)
            bitmap.recycle()
            null
        } finally {
            drawable.setBounds(previousBounds)
            drawable.state = previousState
            drawable.colorFilter = previousFilter
        }
    }

    private fun downsample(source: Bitmap, size: Int): Bitmap? =
        runCatching { Bitmap.createScaledBitmap(source, size, size, true) }
            .onFailure {
                ModuleLog.warnOnce("icon:downsample", "缩放分析图失败，跳过处理", it)
            }
            .getOrNull()

    private fun prepareDrawable(source: Drawable): PreparedDrawable? {
        if (source is BitmapDrawable && source.bitmap.config == Bitmap.Config.HARDWARE) {
            val softwareBitmap =
                runCatching { source.bitmap.copy(Bitmap.Config.ARGB_8888, false) }
                    .onFailure {
                        ModuleLog.warnOnce(
                            "icon:prepare:hardware-copy",
                            "复制硬件位图失败，跳过处理",
                            it,
                        )
                    }
                    .getOrNull()
                    ?: return null
            return PreparedDrawable(
                drawable = BitmapDrawable(null, softwareBitmap),
                ownedBitmap = softwareBitmap,
            )
        }
        val clone =
            runCatching { source.constantState?.newDrawable()?.mutate() }
                .onFailure {
                    ModuleLog.debug("克隆图标 Drawable 失败，直接使用原对象：${it.javaClass.simpleName}")
                }
                .getOrNull()
                ?: source
        return PreparedDrawable(clone, ownedBitmap = null)
    }

    private fun isPanelSeed(pixel: Int): Boolean {
        val red = (pixel ushr 16) and 0xFF
        val green = (pixel ushr 8) and 0xFF
        val blue = pixel and 0xFF
        val pixelChroma = chroma(red, green, blue)
        return pixelChroma >= PANEL_MIN_CHROMA || isNeutralBright(pixel)
    }

    private fun isNeutralBright(pixel: Int): Boolean {
        val red = (pixel ushr 16) and 0xFF
        val green = (pixel ushr 8) and 0xFF
        val blue = pixel and 0xFF
        return chroma(red, green, blue) <= PANEL_NEUTRAL_CHROMA &&
            luminance(red, green, blue) >= PANEL_NEUTRAL_LUMINANCE
    }

    private fun matchesSeed(
        pixel: Int,
        seedRed: Int,
        seedGreen: Int,
        seedBlue: Int,
    ): Boolean {
        if ((pixel ushr 24) < PANEL_ALPHA) return false
        val red = (pixel ushr 16) and 0xFF
        val green = (pixel ushr 8) and 0xFF
        val blue = pixel and 0xFF
        return abs(red - seedRed) <= PANEL_TOLERANCE &&
            abs(green - seedGreen) <= PANEL_TOLERANCE &&
            abs(blue - seedBlue) <= PANEL_TOLERANCE
    }

    private fun luminance(red: Int, green: Int, blue: Int): Int =
        (red * 299 + green * 587 + blue * 114) / 1000

    private fun chroma(red: Int, green: Int, blue: Int): Int =
        max(red, max(green, blue)) - min(red, min(green, blue))

    private data class Decision(
        val removePanel: Boolean,
        val lift: Boolean,
        val monochrome: Boolean,
    )

    private class PanelMask(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val visibleCount: Int,
    ) {
        val width: Int
            get() = right - left + 1
        val height: Int
            get() = bottom - top + 1
    }

    private class FallbackComponent(
        val id: Int,
        val size: Int,
        val seedPixel: Int,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val touchesBoundary: Boolean,
    )

    private class FallbackSlab(
        val components: List<FallbackComponent>,
        val size: Int,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    )

    private class Panel(
        val id: Int,
        val size: Int,
        val seedRed: Int,
        val seedGreen: Int,
        val seedBlue: Int,
        val visibleSize: Int,
        val chromaticSize: Int,
    )

    private class PanelScan(
        val panel: Panel?,
        val visibleCount: Int,
        val chromaticCount: Int,
    )

    private class PreparedDrawable(
        val drawable: Drawable,
        val ownedBitmap: Bitmap?,
    )
}
