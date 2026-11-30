package com.stash.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.stash.core.model.MusicSource
import com.stash.core.ui.theme.StashTheme

/**
 * Displays a colored dot for the track's source, optionally with a text label.
 *
 * @param source     The [MusicSource] to indicate.
 * @param modifier   Optional [Modifier] applied to the root row.
 * @param size       Diameter of the indicator dot. Defaults to 6 dp.
 * @param showLabel  When true, a short text label ("Spotify" / "YouTube") is
 *                   displayed next to the dot for extra clarity. When false,
 *                   the dots carry the same names as their content description.
 */
@Composable
fun SourceIndicator(
    source: MusicSource,
    modifier: Modifier = Modifier,
    size: Dp = 6.dp,
    showLabel: Boolean = false,
    monochrome: Boolean = false,
) {
    val extendedColors = StashTheme.extendedColors
    val neutral = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        // Dots alone say nothing to TalkBack: give them the names the labels would have read.
        modifier = if (showLabel) {
            modifier
        } else {
            modifier.semantics { contentDescription = sourceIndicatorLabels(source).joinToString(", ") }
        },
        horizontalArrangement = Arrangement.spacedBy(SourceIndicatorSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (source == MusicSource.SPOTIFY || source == MusicSource.BOTH) {
            if (monochrome) LibrarySourceGlyph(MusicSource.SPOTIFY, neutral)
            else Box(Modifier.size(size).clip(CircleShape).background(extendedColors.spotifyGreen))
            if (showLabel) {
                Text(
                    text = "Spotify",
                    style = MaterialTheme.typography.labelSmall,
                    color = extendedColors.textTertiary,
                )
            }
        }
        if (source == MusicSource.YOUTUBE || source == MusicSource.BOTH) {
            if (monochrome) LibrarySourceGlyph(MusicSource.YOUTUBE, neutral)
            else Box(Modifier.size(size).clip(CircleShape).background(extendedColors.youtubeRed))
            if (showLabel) {
                Text(
                    text = "YouTube",
                    style = MaterialTheme.typography.labelSmall,
                    color = extendedColors.textTertiary,
                )
            }
        }
        if (source == MusicSource.LOCAL) {
            if (monochrome) LibrarySourceGlyph(MusicSource.LOCAL, neutral)
            else Box(Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
            if (showLabel) {
                Text(
                    text = "Local",
                    style = MaterialTheme.typography.labelSmall,
                    color = extendedColors.textTertiary,
                )
            }
        }
    }
}

/** Gap between the dots and labels inside [SourceIndicator]. */
internal val SourceIndicatorSpacing = 3.dp

/**
 * The text labels [SourceIndicator] draws for [source], in order. Kept beside
 * the composable so a row that measures the labels (see [TrackListItem]) uses
 * the same strings that are drawn.
 */
internal fun sourceIndicatorLabels(source: MusicSource): List<String> = when (source) {
    MusicSource.SPOTIFY -> listOf("Spotify")
    MusicSource.YOUTUBE -> listOf("YouTube")
    MusicSource.BOTH -> listOf("Spotify", "YouTube")
    MusicSource.LOCAL -> listOf("Local")
}

/** Small, monochrome catalog identifiers. Semantics are supplied by SourceIndicator. */
@Composable
private fun LibrarySourceGlyph(source: MusicSource, tint: Color) {
    if (source == MusicSource.LOCAL) {
        Icon(Icons.Default.MusicNote, contentDescription = null, tint = tint, modifier = Modifier.size(12.dp))
        return
    }
    Canvas(Modifier.size(13.dp)) {
        val w = size.width
        val h = size.height
        val stroke = w * .08f
        when (source) {
            MusicSource.SPOTIFY -> {
                drawCircle(tint, radius = w * .44f, style = Stroke(stroke))
                for (index in 0..2) {
                    val inset = w * (.21f + index * .05f)
                    val y = h * (.34f + index * .14f)
                    val curve = Path().apply {
                        moveTo(inset, y)
                        quadraticBezierTo(w * .50f, y - h * .11f, w - inset, y + h * .055f)
                    }
                    drawPath(curve, tint, style = Stroke(stroke, cap = StrokeCap.Round))
                }
            }
            MusicSource.YOUTUBE -> {
                drawRoundRect(tint, topLeft = Offset(w * .06f, h * .19f),
                    size = Size(w * .88f, h * .62f), cornerRadius = CornerRadius(w * .17f),
                    style = Stroke(stroke))
                val triangle = Path().apply {
                    moveTo(w * .42f, h * .34f)
                    lineTo(w * .67f, h * .50f)
                    lineTo(w * .42f, h * .66f)
                    close()
                }
                drawPath(triangle, tint)
            }
            else -> Unit
        }
    }
}
