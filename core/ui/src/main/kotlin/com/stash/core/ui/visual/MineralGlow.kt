package com.stash.core.ui.visual

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.roundToInt

/** Optical radii are the visible extent, not the Gaussian standard deviation. */
@Immutable
data class MineralGlowStyle(
    val core: Color = Color(0xFFF1F3F5),
    val innerRadius: Dp = 2.5.dp,
    val outerRadius: Dp = 7.dp,
    val innerOpacity: Float = .55f,
    val outerOpacity: Float = .20f,
    val intensity: Float = 1f,
)

object MineralLight {
    val Default = MineralGlowStyle()
    val Background = Color(0xFF111318)
    val Surface = Color(0xFF1B1E25)
    val Raised = Color(0xFF292E37)
    val Muted = Color(0xFFA1A7B2)
    const val TransitionMs = 200
}

/**
 * Separable Gaussian convolution, normalized to peak emission rather than
 * conserving mask area. A 2dp filament must not become dimmer just because
 * it is thin. Zero padding gives a smooth falloff instead of a hard edge.
 */
private fun gaussian(mask: FloatArray, width: Int, height: Int, sigma: Float): FloatArray {
    val radius = ceil(sigma * 3f).toInt().coerceAtLeast(1)
    val weights = FloatArray(radius * 2 + 1) { i ->
        val x = (i - radius) / sigma
        exp(-.5f * x * x)
    }
    val total = weights.sum()
    for (i in weights.indices) weights[i] /= total
    val horizontal = FloatArray(mask.size)
    val output = FloatArray(mask.size)
    for (y in 0 until height) for (x in 0 until width) {
        var sum = 0f
        for (k in -radius..radius) {
            val xx = x + k
            if (xx in 0 until width) sum += mask[y * width + xx] * weights[k + radius]
        }
        horizontal[y * width + x] = sum
    }
    for (y in 0 until height) for (x in 0 until width) {
        var sum = 0f
        for (k in -radius..radius) {
            val yy = y + k
            if (yy in 0 until height) sum += horizontal[yy * width + x] * weights[k + radius]
        }
        output[y * width + x] = sum
    }
    val peak = output.maxOrNull() ?: 0f
    if (peak > 0f) for (i in output.indices) output[i] /= peak
    return output
}

// Only stable, explicitly identified silhouettes enter this bounded cache.
// A lazy row leaving the viewport must not evict its optical mask; eviction
// never recycles a bitmap that a current draw node may still reference.
private data class EmissionKey(
    val shape: Any,
    val size: Size,
    val density: Float,
    val fontScale: Float,
    val layoutDirection: LayoutDirection,
    val style: MineralGlowStyle,
)
private data class EmissionRaster(val image: ImageBitmap, val offset: Offset)
private val emissionCache = object : LruCache<EmissionKey, EmissionRaster>(2 * 1024 * 1024) {
    override fun sizeOf(key: EmissionKey, value: EmissionRaster): Int =
        value.image.width * value.image.height * 4
}
private data class RoundedEmissionShape(val width: Dp, val height: Dp, val offsetX: Dp)

/**
 * One deterministic bitmap bloom on every Android version, including software
 * screenshot canvases. Independent inner and outer Gaussian masks add their
 * emission before being composited toward white. The core is drawn separately,
 * without blur. No native RenderEffect dependency or per-frame convolution.
 *
 * For moving indicators, keep the silhouette dimensions stable and translate
 * the emitter instead of regenerating the mask on each playback tick.
 */
@Composable
fun MineralEmission(
    active: Boolean,
    modifier: Modifier,
    style: MineralGlowStyle = MineralLight.Default,
    mask: DrawScope.(Color) -> Unit,
    cacheKey: Any? = null,
) {
    val dark = LocalVisualDark.current
    val core = if (dark) style.core else MaterialTheme.colorScheme.onBackground
    val strength = animateFloatAsState(
        if (active) 1f else 0f, tween(MineralLight.TransitionMs), label = "mineral-emission",
    )
    Canvas(modifier.drawWithCache {
        // The halo is low-frequency; cap its raster resolution on high-DPI devices.
        // The independently drawn core remains at full native resolution.
        val rasterScale = (1.5f / density).coerceAtMost(1f)
        val key = cacheKey?.let { EmissionKey(it, size, density, fontScale, layoutDirection, style) }
        var glow = if (dark && key != null) emissionCache.get(key) else null
        // Defer the expensive convolution until the indicator emits light.
        // Inactive tabs never allocate a mask just because they are composed.
        fun buildGlow(): EmissionRaster? {
            if (!dark || size.width <= 0f || size.height <= 0f) return null
            val innerSigma = (style.innerRadius.toPx() * .40f * rasterScale).coerceAtLeast(.5f)
            val outerSigma = (style.outerRadius.toPx() * .72f * rasterScale).coerceAtLeast(.5f)
            val pad = ceil(maxOf(innerSigma, outerSigma) * 3f).toInt() + 1
            val w = ceil(size.width * rasterScale).toInt() + 2 * pad
            val h = ceil(size.height * rasterScale).toInt() + 2 * pad
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val emitterSize = size
            val canvas = ComposeCanvas(bitmap.asImageBitmap())
            canvas.save()
            canvas.translate(pad.toFloat(), pad.toFloat())
            canvas.scale(rasterScale, rasterScale)
            CanvasDrawScope().draw(this, layoutDirection, canvas, emitterSize) { mask(Color.White) }
            canvas.restore()
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            val alpha = FloatArray(pixels.size) { (pixels[it] ushr 24) / 255f }
            val inner = gaussian(alpha, w, h, innerSigma)
            val outer = gaussian(alpha, w, h, outerSigma)
            for (i in pixels.indices) {
                val light = ((inner[i] * style.innerOpacity + outer[i] * style.outerOpacity) *
                    style.intensity).coerceIn(0f, 1f)
                pixels[i] = (light.times(255).roundToInt() shl 24) or 0x00FFFFFF
            }
            bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
            val raster = EmissionRaster(bitmap.asImageBitmap(), Offset(-pad.toFloat(), -pad.toFloat()))
            if (key != null) emissionCache.put(key, raster)
            return raster
        }
        onDrawBehind {
            val energy = strength.value
            if (energy > 0f) {
                if (glow == null && dark) glow = key?.let { emissionCache.get(it) } ?: buildGlow()
                glow?.let { (image, offset) ->
                    scale(1f / rasterScale, pivot = Offset.Zero) {
                        drawImage(image, topLeft = offset, alpha = energy)
                    }
                }
                mask(core.copy(alpha = energy))
            }
        }
    }) { /* rendering belongs to the cached draw node */ }
}

/** Rounded emitter. Offset permits a rail near a screen edge without shifting its optical core. */
@Composable
fun MineralGlow(
    width: Dp,
    height: Dp,
    active: Boolean = true,
    modifier: Modifier = Modifier,
    style: MineralGlowStyle = MineralLight.Default,
    haloSpace: Dp = 8.dp,
    centerOffsetX: Dp = 0.dp,
) {
    val mask: DrawScope.(Color) -> Unit = remember(width, height, centerOffsetX) {
        { color ->
            val w = width.toPx().coerceAtMost(size.width)
            val h = height.toPx().coerceAtMost(size.height)
            drawRoundRect(
                color, topLeft = Offset((size.width - w) / 2f + centerOffsetX.toPx(), (size.height - h) / 2f),
                size = Size(w, h), cornerRadius = CornerRadius(minOf(w, h) / 2f),
            )
        }
    }
    val key = remember(width, height, centerOffsetX) { RoundedEmissionShape(width, height, centerOffsetX) }
    MineralEmission(active, modifier.size(width + haloSpace * 2, height + haloSpace * 2), style, mask, cacheKey = key)
}
