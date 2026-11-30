package com.stash.core.ui.visual

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Paint
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

/** Optical parameters shared by indicators; independent of the shape emitting light. */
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
 * Reusable emitter for an arbitrary Canvas glyph, line or dot. The mask must draw
 * its opaque silhouette in the provided color. The caller reserves room around
 * the silhouette for both halos; do not clip this slot or its ancestors.
 * Alpha changes are layer-only: they do not rebuild the software bitmap.
 */
@Composable
fun MineralEmission(
    active: Boolean,
    modifier: Modifier,
    style: MineralGlowStyle = MineralLight.Default,
    mask: DrawScope.(Color) -> Unit,
) {
    val dark = LocalVisualDark.current
    val core = if (dark) style.core else MaterialTheme.colorScheme.onBackground
    val strength = animateFloatAsState(
        if (active) 1f else 0f, tween(MineralLight.TransitionMs), label = "mineral-emission",
    )
    val nativeBlur = remember { BlurEffect(1f, 1f).isSupported() }
    Box(modifier) {
        if (dark) {
            if (nativeBlur) {
                for ((radius, opacity) in listOf(
                    style.outerRadius to style.outerOpacity,
                    style.innerRadius to style.innerOpacity,
                )) {
                    Canvas(
                        Modifier.matchParentSize()
                            .graphicsLayer { alpha = strength.value * opacity * style.intensity }
                            .blur(radius, BlurredEdgeTreatment.Unbounded),
                    ) { mask(Color.White) }
                }
            } else {
                // Extract two true Gaussian alpha masks once per size/density/shape change.
                // A software bitmap is needed because pre-31 hardware Canvas ignores mask blur.
                Box(Modifier.matchParentSize().graphicsLayer {
                    alpha = strength.value * style.intensity
                }.drawWithCache {
                    val bitmap = Bitmap.createBitmap(
                        ceil(size.width).toInt().coerceAtLeast(1),
                        ceil(size.height).toInt().coerceAtLeast(1),
                        Bitmap.Config.ARGB_8888,
                    )
                    CanvasDrawScope().draw(this, layoutDirection, ComposeCanvas(bitmap.asImageBitmap()), size) {
                        mask(Color.White)
                    }
                    val layers = listOf(
                        style.outerRadius to style.outerOpacity,
                        style.innerRadius to style.innerOpacity,
                    ).map { (radius, opacity) ->
                        val offset = IntArray(2)
                        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            maskFilter = BlurMaskFilter(radius.toPx().coerceAtLeast(.1f), BlurMaskFilter.Blur.NORMAL)
                        }
                        val blurred = bitmap.extractAlpha(paint, offset).asImageBitmap()
                        Triple(blurred, Offset(offset[0].toFloat(), offset[1].toFloat()), opacity)
                    }
                    bitmap.recycle()
                    onDrawBehind {
                        for ((image, offset, opacity) in layers) {
                            drawImage(image, topLeft = offset, alpha = opacity,
                                colorFilter = ColorFilter.tint(Color.White))
                        }
                    }
                })
            }
        }
        Canvas(Modifier.matchParentSize().graphicsLayer { alpha = strength.value }) {
            mask(core)
        }
    }
}

/** Rounded luminous bar or dot, centred inside an explicitly reserved optical slot. */
@Composable
fun MineralGlow(
    width: Dp,
    height: Dp,
    active: Boolean = true,
    modifier: Modifier = Modifier,
    style: MineralGlowStyle = MineralLight.Default,
    haloSpace: Dp = 8.dp,
) {
    val mask: DrawScope.(Color) -> Unit = remember(width, height) {
        { color ->
            val w = width.toPx().coerceAtMost(size.width)
            val h = height.toPx().coerceAtMost(size.height)
            drawRoundRect(
                color, topLeft = Offset((size.width - w) / 2f, (size.height - h) / 2f),
                size = Size(w, h), cornerRadius = CornerRadius(minOf(w, h) / 2f),
            )
        }
    }
    MineralEmission(active, modifier.size(width + haloSpace * 2, height + haloSpace * 2), style, mask)
}
