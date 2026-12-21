package com.stash.core.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.stash.core.ui.visual.MineralGlow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import com.stash.core.ui.visual.MineralEmission
import com.stash.core.ui.visual.LocalVisualDark
import coil3.compose.AsyncImage
import com.stash.core.model.MusicSource
import com.stash.core.model.Track
import com.stash.core.ui.R
import com.stash.core.ui.theme.StashTheme

/**
 * A reusable track row used in both the Library and Home screens.
 *
 * Displays a 48 dp album-art placeholder, title + artist column,
 * known duration and discreet source identity. Options use long press; a
 * visible overflow icon is exceptional and must be explicitly opted into.
 *
 * When the row is crowded (a Hi-Res pill plus two source labels on a narrow
 * phone or at a large display size) the decoration steps aside so the title
 * keeps a fair share: labels collapse to dots, then the pill drops its
 * qualifier, then the pill hides. See [decideTrackRowFit]. TalkBack still hears
 * the full source names and pill text. Wrap a list of these rows in
 * [TrackRowFitScope] so they share one width reading and one text measurer.
 *
 * @param track       The [Track] to display.
 * @param onClick     Callback invoked when the row is tapped.
 * @param modifier    Optional [Modifier] applied to the root row.
 * @param isPlaying   Whether this track is the currently-playing track.
 *                    When true, the title is tinted with the primary color,
 *                    a "now playing" equalizer icon replaces the duration,
 *                    and the row background gets a subtle primary highlight.
 * @param onMoreClick Optional callback for the overflow (three-dot) button.
 * @param onLongPress Optional callback invoked when the row is long-pressed.
 * @param selectionActive When true, a leading checkbox is shown; the row's [onClick]
 *                    toggles selection (handled by the caller).
 * @param selected    Whether this row is currently selected (drives the checkbox).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackListItem(
    track: Track,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPlaying: Boolean = false,
    onMoreClick: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
    isResolving: Boolean = false,
    selectionActive: Boolean = false,
    selected: Boolean = false,
    /** Only opt-in exceptional surfaces show a permanent overflow icon. */
    showMoreButton: Boolean = false,
    /** Library-only visual treatment; other callers keep their existing layout. */
    libraryAppearance: Boolean = false,
    onToggleLike: ((Track) -> Unit)? = null,
) {
    val hasMoreButton = !selectionActive && ((showMoreButton && onMoreClick != null) || onToggleLike != null)
    // Inside a TrackRowFitScope the list shares one width reading and one text measurer; on its own
    // the row reads its width with BoxWithConstraints. Either way the optional decoration (source
    // labels, Hi-Res qualifier) steps aside before it squeezes the title to "…". See [decideTrackRowFit].
    val environment = LocalTrackRowFitEnvironment.current
    if (environment != null) {
        val fit = rememberTrackListItemFit(
            track, environment.rowWidth, environment.measurer, isPlaying, isResolving, selectionActive, hasMoreButton, libraryAppearance,
        )
        TrackListItemRow(
            track, onClick, modifier, isPlaying, onMoreClick, onLongPress, isResolving, selectionActive, selected, showMoreButton, fit, libraryAppearance, onToggleLike,
        )
    } else {
        BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
            val fit = rememberTrackListItemFit(
                track, maxWidth, rememberTextMeasurer(), isPlaying, isResolving, selectionActive, hasMoreButton, libraryAppearance,
            )
            TrackListItemRow(
                track, onClick, Modifier, isPlaying, onMoreClick, onLongPress, isResolving, selectionActive, selected, showMoreButton, fit, libraryAppearance, onToggleLike,
            )
        }
    }
}

/** The row itself, laid out with the decoration [fit] allows. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TrackListItemRow(
    track: Track,
    onClick: () -> Unit,
    modifier: Modifier,
    isPlaying: Boolean,
    onMoreClick: (() -> Unit)?,
    onLongPress: (() -> Unit)?,
    isResolving: Boolean,
    selectionActive: Boolean,
    selected: Boolean,
    showMoreButton: Boolean,
    fit: TrackRowFit,
    libraryAppearance: Boolean,
    onToggleLike: ((Track) -> Unit)?,
) {
    val haptic = LocalHapticFeedback.current
    val optionsLabel = stringResource(R.string.sonora_track_options)
    val longAction = if (selectionActive) onLongPress else onLongPress ?: onMoreClick
    val extendedColors = StashTheme.extendedColors
    val primaryColor = if (libraryAppearance) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.primary

    // Subtle background highlight when this track is currently playing.
    val rowBackground = if (isPlaying) {
        if (libraryAppearance) MaterialTheme.colorScheme.surfaceVariant else primaryColor.copy(alpha = 0.06f)
    } else {
        androidx.compose.ui.graphics.Color.Transparent
    }

    val libraryDark = libraryAppearance && LocalVisualDark.current
    Box {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (libraryDark && isPlaying) Modifier.background(Brush.horizontalGradient(
                listOf(androidx.compose.ui.graphics.Color(0xFF353944), androidx.compose.ui.graphics.Color(0xFF292D37), androidx.compose.ui.graphics.Color(0xFF2D303A)),
            )) else Modifier.background(rowBackground))
            .combinedClickable(
                onClick = onClick,
                onLongClickLabel = if (!selectionActive && longAction != null) optionsLabel else null,
                onLongClick = longAction?.let { action ->
                    {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        action()
                    }
                },
            )
            .selectionRowSemantics(selectionActive, selected)
            .semantics {
                if (!selectionActive && (onMoreClick != null || onLongPress != null)) {
                    customActions = listOf(CustomAccessibilityAction(optionsLabel) {
                        (onMoreClick ?: onLongPress)?.invoke()
                        true
                    })
                }
            }
            .padding(horizontal = RowHorizontalPadding, vertical = if (libraryAppearance) 6.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // -- Leading selection checkbox (only while selecting) --
        AnimatedVisibility(visible = selectionActive) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = null,
                )
                Spacer(modifier = Modifier.width(SmallGap))
            }
        }

        // -- Album art (48 dp square, rounded corners) --
        val artUrl = track.albumArtPath ?: track.albumArtUrl
        Box(
            modifier = Modifier
                .size(if (libraryAppearance) LibraryArtSize else ArtSize)
                .clip(RoundedCornerShape(8.dp))
                .background(extendedColors.elevatedSurface),
            contentAlignment = Alignment.Center,
        ) {
            if (artUrl != null) {
                AsyncImage(
                    model = artUrl,
                    contentDescription = "${track.title} album art",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Icon(
                    imageVector = Icons.Default.MusicNote,
                    contentDescription = null,
                    tint = extendedColors.textTertiary,
                    modifier = Modifier.size(24.dp),
                )
            }
        }

        Spacer(modifier = Modifier.width(if (libraryAppearance) LibraryArtGap else ArtGap))
        if (libraryAppearance && isPlaying && !isResolving) {
            val glyph: androidx.compose.ui.graphics.drawscope.DrawScope.(androidx.compose.ui.graphics.Color) -> Unit = androidx.compose.runtime.remember {
                { color ->
                    val heights = listOf(.43f, .82f, .58f, .33f)
                    heights.forEachIndexed { index, height ->
                        val x = size.width * (.23f + index * .18f)
                        drawLine(color, Offset(x, size.height * (1f - height) / 2f),
                            Offset(x, size.height * (1f + height) / 2f), 1.25.dp.toPx(), StrokeCap.Round)
                    }
                }
            }
            MineralEmission(true, Modifier.size(14.dp).semantics { contentDescription = "Now playing" },
                mask = glyph, cacheKey = "library-playing-equalizer-v1")
            Spacer(Modifier.width(5.dp))
        }

        // -- Title + artist column (takes available space) --
        Column(
            modifier = Modifier
                .weight(1f)
                .then(
                    // A hidden pill keeps its words for TalkBack ("FLAC 24/44"), so a crowded row reads
                    // the same as a roomy one.
                    if (fit.badge == BadgeFit.HIDDEN && isLossless(track.fileFormat)) {
                        Modifier.semantics {
                            contentDescription =
                                flacBadgeText(track.fileFormat, track.bitsPerSample, track.sampleRateHz)
                        }
                    } else {
                        Modifier
                    },
                ),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(BadgeGap),
            ) {
                Text(
                    text = track.title,
                    style = if (libraryAppearance) MaterialTheme.typography.bodyLarge.copy(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium) else MaterialTheme.typography.bodyMedium,
                    color = if (isPlaying) primaryColor else MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (fit.badge != BadgeFit.HIDDEN) {
                    FlacBadge(
                        fileFormat = track.fileFormat,
                        bitsPerSample = track.bitsPerSample,
                        sampleRateHz = track.sampleRateHz,
                        compact = fit.badge == BadgeFit.COMPACT,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = track.artist,
                    style = if (libraryAppearance) MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp) else MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (libraryAppearance) Modifier.weight(1f, fill = false) else Modifier,
                )
                if (libraryAppearance) {
                    Text("·", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    SourceIndicator(source = track.source, showLabel = false, monochrome = true)
                }
            }
        }

        Spacer(modifier = Modifier.width(SmallGap))

        // -- Resolving spinner / now-playing indicator / duration --
        when {
            isResolving -> CircularProgressIndicator(
                modifier = Modifier.size(ResolvingSize),
                color = primaryColor,
                strokeWidth = 2.dp,
            )
            isPlaying && libraryAppearance -> Unit
            isPlaying -> Icon(
                imageVector = Icons.Default.GraphicEq,
                contentDescription = "Now playing",
                tint = primaryColor,
                modifier = Modifier.size(PlayingIconSize),
            )
            track.durationMs > 0L -> Text(
                text = androidx.compose.runtime.remember(track.durationMs) { formatDuration(track.durationMs) },
                style = MaterialTheme.typography.bodySmall,
                color = extendedColors.textTertiary,
            )
        }

        if (!libraryAppearance) Spacer(modifier = Modifier.width(SmallGap))

        // -- Source indicator dot + label (dots only when space is tight) --
        if (!libraryAppearance) SourceIndicator(source = track.source, showLabel = fit.showSourceLabels)

        // -- Overflow menu (only when not selecting) --
        if (!selectionActive && onToggleLike != null) LibraryRowHeart(track, onToggleLike)
        if (!selectionActive && showMoreButton && onMoreClick != null) {
            IconButton(onClick = onMoreClick, modifier = Modifier.size(MoreButtonSize)) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = "More options",
                    tint = extendedColors.textTertiary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
    if (libraryAppearance && isPlaying) {
        MineralGlow(width = 2.25.dp, height = 40.dp, haloSpace = 8.dp,
            centerOffsetX = (-6).dp, modifier = Modifier.align(Alignment.CenterStart))
    }
    }
}

// ── Previews ───────────────────────────────────────────────────────────────

@Preview(name = "Normal", showBackground = true, backgroundColor = 0xFF101012)
@Composable
private fun PreviewTrackListItemNormal() {
    StashTheme {
        TrackListItem(
            track = previewTrack(),
            onClick = {},
        )
    }
}

@Preview(name = "Playing", showBackground = true, backgroundColor = 0xFF101012)
@Composable
private fun PreviewTrackListItemPlaying() {
    StashTheme {
        TrackListItem(
            track = previewTrack(),
            onClick = {},
            isPlaying = true,
        )
    }
}

private fun previewTrack(
    isDownloaded: Boolean = true,
): Track = Track(
    id = 1L,
    title = "Wandering Star",
    artist = "Portishead",
    album = "Dummy",
    durationMs = 287_000L,
    source = MusicSource.SPOTIFY,
    isDownloaded = isDownloaded,
)

/**
 * Formats a duration in milliseconds to a human-readable "m:ss" or "h:mm:ss" string.
 */
fun formatDuration(ms: Long): String {
    val totalSeconds = ms / 1_000
    val hours = totalSeconds / 3_600
    val minutes = (totalSeconds % 3_600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

@Composable
internal fun LibraryRowHeart(track: Track, toggle: (Track) -> Unit) {
    val liked = track.isLikedInSonora
    IconButton(onClick = { toggle(track) }) {
        Icon(
            if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
            contentDescription = when {
                track.importedLiked && track.stashLikedAt == null -> "Curtida importada"
                liked -> "Remover das curtidas do Sonora"
                else -> "Curtir no Sonora"
            },
            modifier = Modifier.size(20.dp),
        )
    }
}
