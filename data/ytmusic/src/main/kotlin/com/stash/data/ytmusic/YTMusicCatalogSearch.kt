package com.stash.data.ytmusic

import com.stash.core.model.YouTubeVideoId
import com.stash.data.ytmusic.model.AlbumSummary
import com.stash.data.ytmusic.model.ArtistSummary
import com.stash.data.ytmusic.model.MusicVideoType
import com.stash.data.ytmusic.model.TopResultItem
import com.stash.data.ytmusic.model.TrackSummary
import java.io.IOException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlin.math.roundToLong

data class YTMusicCatalogItem(
    val kind: Kind,
    val id: String,
    val title: String,
    val subtitle: String?,
    val artworkUrl: String?,
    val durationMs: Long?,
    val isExplicit: Boolean,
    val rank: Int,
    val releaseTitle: String? = null,
    val releaseYear: String? = null,
    val releaseType: String? = null,
    val artistBrowseId: String? = null,
    // A display label (e.g. Songs) is not evidence of the audio-only recording.
    val verifiedAudio: Boolean = false,
    val audioProvenance: AudioProvenance =
        if (verifiedAudio) AudioProvenance.ART_TRACK else AudioProvenance.UNSPECIFIED,
    val isrc: String? = null,
) {
    enum class Kind { TRACK, VIDEO, ARTIST, ALBUM }
}

// WEB_REMIX summary and filtered shelves, following Metrolist's YouTubeSearchOperations
// and SearchFilter (MetrolistGroup/Metrolist @ 1f125f4d5). Keep Sonora's catalog DTOs.
enum class MusicSearchFilter(internal val params: String, internal val shelf: String, internal val kind: YTMusicCatalogItem.Kind) {
    SONG("EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D", "Songs", YTMusicCatalogItem.Kind.TRACK),
    ARTIST("EgWKAQIgAWoKEAkQChAFEAMQBA%3D%3D", "Artists", YTMusicCatalogItem.Kind.ARTIST),
    ALBUM("EgWKAQIYAWoKEAkQChAFEAMQBA%3D%3D", "Albums", YTMusicCatalogItem.Kind.ALBUM),
}

data class MusicSearchPage(val items: List<YTMusicCatalogItem>, val continuation: String?)

internal fun parseYTMusicCatalog(response: JsonObject): List<YTMusicCatalogItem> {
    val shelves = response.navigatePath("contents", "tabbedSearchResultsRenderer", "tabs")
        ?.asArray()?.firstOrNull()?.asObject()
        ?.navigatePath("tabRenderer", "content", "sectionListRenderer", "contents")?.asArray()
        ?: throw IOException("Unrecognized YouTube Music search response")
    var rank = 0
    return buildList {
        for (section in shelves) {
            val wrapper = section.asObject() ?: continue
            wrapper["musicCardShelfRenderer"]?.asObject()?.let { card ->
                parseTop(card, rank++)?.let { add(it) }
                // A top card can also carry a list of more results.
                card["contents"]?.asArray().orEmpty().forEach { row ->
                    row.asObject()?.let { parseRow(it, null, rank++) }?.let { add(it) }
                }
            }

            val shelf = (wrapper["musicShelfRenderer"] ?: wrapper["itemSectionRenderer"])
                ?.asObject() ?: continue
            val category = shelf.navigatePath("title", "runs")?.asArray()
                ?.firstOrNull()?.asObject()?.get("text")?.asString()
            for (entry in shelf["contents"]?.asArray().orEmpty()) {
                entry.asObject()?.let { parseRow(it, category, rank++) }?.let { add(it) }
            }
        }
    }
}

internal fun parseMusicPage(response: JsonObject, filter: MusicSearchFilter?): MusicSearchPage {
    val continuation = response.navigatePath("continuationContents", "musicShelfContinuation")?.asObject()
    val appended = response["onResponseReceivedCommands"]?.asArray().orEmpty()
        .firstNotNullOfOrNull { it.asObject()?.navigatePath("appendContinuationItemsAction", "continuationItems")?.asArray() }
    val shelves = when {
        continuation != null -> JsonArray(listOf(JsonObject(mapOf("musicShelfRenderer" to continuation))))
        appended != null -> JsonArray(listOf(JsonObject(mapOf("musicShelfRenderer" to JsonObject(mapOf("contents" to appended))))))
        else -> response.navigatePath("contents", "tabbedSearchResultsRenderer", "tabs")
            ?.asArray()?.firstOrNull()?.asObject()
            ?.navigatePath("tabRenderer", "content", "sectionListRenderer", "contents")?.asArray()
            ?: response.navigatePath("contents", "sectionListRenderer", "contents")?.asArray()
            ?: throw IOException("Unrecognized YouTube Music search response")
    }
    var rank = 0
    var next: String? = null
    val items = mutableListOf<YTMusicCatalogItem>()
    fun readSection(wrapper: JsonObject, category: String?, depth: Int) {
        if (depth > 6) return
        val card = wrapper["musicCardShelfRenderer"]?.asObject()
        if (card != null) parseTop(card, rank++)?.let { items.add(it) }
        val shelf = card ?: (wrapper["musicShelfRenderer"] ?: wrapper["itemSectionRenderer"]
            ?: wrapper["musicPlaylistShelfRenderer"] ?: wrapper["musicCarouselShelfRenderer"])?.asObject()
        if (shelf == null) {
            parseRow(wrapper, category, rank++, nativeOrder = true)?.let { items.add(it) }
            return
        }
        val label = filter?.shelf ?: shelf.navigatePath("title", "runs")?.asArray()
            ?.firstOrNull()?.asObject()?.get("text")?.asString() ?: category
        val rows = shelf["contents"]?.asArray().orEmpty()
        if (filter != null) {
            next = shelf["continuations"]?.asArray()?.firstOrNull()?.asObject()
                ?.navigatePath("nextContinuationData", "continuation")?.asString()
                ?: rows.lastOrNull()?.asObject()?.navigatePath(
                    "continuationItemRenderer", "continuationEndpoint", "continuationCommand", "token",
                )?.asString() ?: next
        }
        rows.forEach { row -> row.asObject()?.let { readSection(it, label, depth + 1) } }
    }
    shelves.forEach { it.asObject()?.let { section -> readSection(section, filter?.shelf, 0) } }
    if (filter == null) return MusicSearchPage(items, null)
    val excluded = items.filter { it.kind == YTMusicCatalogItem.Kind.VIDEO ||
        it.audioProvenance == AudioProvenance.CONFLICTING_CONTENT }.mapTo(hashSetOf()) { it.id }
    return MusicSearchPage(items.filter { it.kind == filter.kind && it.id !in excluded }, next?.takeIf { it.isNotBlank() })
}

private fun parseTop(card: JsonObject, rank: Int): YTMusicCatalogItem? {
    val subtitle = card.navigatePath("subtitle", "runs")?.asArray()
    val label = subtitle?.firstOrNull()?.asObject()?.get("text")?.asString()
    val watch = card.navigatePath("title", "runs")?.asArray()?.firstOrNull()?.asObject()
        ?.navigatePath("navigationEndpoint", "watchEndpoint")?.asObject()
    return when (val top = parseTopResultCard(card)) {
        is TopResultItem.ArtistTop -> top.artist.catalogItem(rank)
        is TopResultItem.TrackTop -> mediaKind(watch, label)?.let {
            val endpoints = listOfNotNull(watch)
            top.track.catalogItem(it, rank, card.hasExplicitBadge(), top.track.album, subtitle.artistBrowseId(),
                provenance = endpoints.audioProvenanceFor(top.track.videoId),
                isrc = endpoints.recordingIsrcFor(top.track.videoId))
        }
        null -> parseAlbumTopCard(card)?.catalogItem(rank, subtitle.artistBrowseId())
    }
}

private fun parseRow(entry: JsonObject, category: String?, rank: Int, nativeOrder: Boolean = false): YTMusicCatalogItem? {
    val twoRow = entry["musicTwoRowItemRenderer"]?.asObject()
    if (twoRow != null) {
        if (twoRow.pageType() == "MUSIC_PAGE_TYPE_ALBUM" ||
            (twoRow.pageType() == null && category == "Albums")
        ) {
            return parseAlbumFromTwoRowItem(twoRow)?.catalogItem(
                rank, twoRow.navigatePath("subtitle", "runs")?.asArray().artistBrowseId(),
            )
        }
        return null
    }

    val row = entry["musicResponsiveListItemRenderer"]?.asObject() ?: return null
    val columns = row["flexColumns"]?.asArray()
    val subtitle = columns?.getOrNull(1)?.asObject()
        ?.navigatePath("musicResponsiveListItemFlexColumnRenderer", "text", "runs")?.asArray()
    when (row.pageType()) {
        "MUSIC_PAGE_TYPE_ARTIST" -> return parseArtistFromListItem(row)?.catalogItem(rank)
        "MUSIC_PAGE_TYPE_ALBUM" -> return parseAlbumFromListItem(row)?.catalogItem(rank, subtitle.artistBrowseId())
        null -> if (category == "Artists") return parseArtistFromListItem(row)?.catalogItem(rank)
        else -> return null
    }
    val label = subtitle
        ?.takeIf { it.getOrNull(1)?.asObject()?.get("text")?.asString() == " • " }
        ?.firstOrNull()?.asObject()?.get("text")?.asString()
    val endpoints = listOfNotNull(
        row.navigatePath("navigationEndpoint", "watchEndpoint")?.asObject(),
        columns?.firstOrNull()?.asObject()
            ?.navigatePath("musicResponsiveListItemFlexColumnRenderer", "text", "runs")?.asArray()
            ?.firstOrNull()?.asObject()?.navigatePath("navigationEndpoint", "watchEndpoint")?.asObject(),
        row.navigatePath(
            "overlay", "musicItemThumbnailOverlayRenderer", "content", "musicPlayButtonRenderer",
            "playNavigationEndpoint", "watchEndpoint",
        )?.asObject(),
    )
    // Metrolist responsive rows prefer playlist data, then the row endpoint,
    // the overlay and finally the title. Never silently switch to an unrelated overlay.
    val selectedId = if (nativeOrder) {
        listOfNotNull(
            row.navigatePath("playlistItemData", "videoId")?.asString(),
            row.navigatePath("navigationEndpoint", "watchEndpoint", "videoId")?.asString(),
            row.navigatePath("overlay", "musicItemThumbnailOverlayRenderer", "content",
                "musicPlayButtonRenderer", "playNavigationEndpoint", "watchEndpoint", "videoId")?.asString(),
            endpoints.firstNotNullOfOrNull { it["videoId"]?.asString() },
        ).firstOrNull { YouTubeVideoId.isValid(it) }
    } else null
    val summary = parseTrackSummaryFromListItem(
        row,
        fallbackVideoId = endpoints.firstNotNullOfOrNull { it["videoId"]?.asString() },
    ) ?: return null
    val track = if (selectedId == null) summary else summary.copy(videoId = selectedId)
    val watch = endpoints.firstOrNull {
        it["videoId"]?.asString() == track.videoId && it.rawMediaType() != null
    }
    val fallback = when (category) {
        "Songs" -> "Song"
        "Videos" -> "Video"
        else -> label
    }
    val kind = mediaKind(watch, fallback) ?: return null
    return track.catalogItem(
        kind, rank, row.hasExplicitBadge(), track.album, subtitle.artistBrowseId(),
        provenance = endpoints.audioProvenanceFor(track.videoId),
        isrc = endpoints.recordingIsrcFor(track.videoId),
    )
}

private fun JsonArray?.artistBrowseId(): String? = orEmpty()
    .mapNotNull { it.asObject()?.navigatePath("navigationEndpoint", "browseEndpoint", "browseId")?.asString() }
    .filter { it.startsWith("UC") || it.startsWith("MPLAUC") }
    .distinct().singleOrNull()

private fun JsonObject.pageType(): String? = navigatePath(
    "navigationEndpoint", "browseEndpoint", "browseEndpointContextSupportedConfigs",
    "browseEndpointContextMusicConfig", "pageType",
)?.asString()

internal fun JsonObject.rawMediaType(): String? = navigatePath(
    "watchEndpointMusicSupportedConfigs", "watchEndpointMusicConfig", "musicVideoType",
)?.asString()

/** Only an ATV endpoint bound to this exact id is sufficient; conflicts fail closed. */
internal fun List<JsonObject>.audioProvenanceFor(videoId: String): AudioProvenance {
    val types = filter { it["videoId"]?.asString() == videoId }.mapNotNull { it.rawMediaType() }.toSet()
    return when {
        types.isEmpty() -> AudioProvenance.UNSPECIFIED
        types == setOf("MUSIC_VIDEO_TYPE_ATV") -> AudioProvenance.ART_TRACK
        types.size > 1 || "MUSIC_VIDEO_TYPE_OMV" in types || "MUSIC_VIDEO_TYPE_PODCAST_EPISODE" in types ->
            AudioProvenance.CONFLICTING_CONTENT
        else -> AudioProvenance.UNSPECIFIED
    }
}

private fun List<JsonObject>.recordingIsrcFor(videoId: String): String? =
    filter { it["videoId"]?.asString() == videoId }
        .mapNotNull { normalizedRecordingIsrc(it["isrc"]?.asString()) }.distinct().singleOrNull()


private fun mediaKind(watch: JsonObject?, label: String?): YTMusicCatalogItem.Kind? =
    when (MusicVideoType.fromInnerTube(watch?.rawMediaType())) {
        MusicVideoType.ATV -> YTMusicCatalogItem.Kind.TRACK
        MusicVideoType.OMV, MusicVideoType.UGC, MusicVideoType.OFFICIAL_SOURCE_MUSIC ->
            YTMusicCatalogItem.Kind.VIDEO
        MusicVideoType.PODCAST_EPISODE -> null
        null -> when (label) {
            "Song" -> YTMusicCatalogItem.Kind.TRACK
            "Video", "Music video" -> YTMusicCatalogItem.Kind.VIDEO
            else -> null
        }
    }

private fun JsonObject.hasExplicitBadge(): Boolean =
    this["badges"]?.asArray().orEmpty().any {
        it.asObject()?.navigatePath("musicInlineBadgeRenderer", "icon", "iconType")
            ?.asString() == "MUSIC_EXPLICIT_BADGE"
    }

private fun TrackSummary.catalogItem(
    kind: YTMusicCatalogItem.Kind,
    rank: Int,
    explicit: Boolean,
    releaseTitle: String?,
    artistBrowseId: String?,
    provenance: AudioProvenance,
    isrc: String?,
): YTMusicCatalogItem? {
    if (!YouTubeVideoId.isValid(videoId) || title.isBlank()) return null
    return YTMusicCatalogItem(
        kind, videoId, title, artist.takeIf { it.isNotBlank() }, thumbnailUrl,
        durationSeconds.takeIf { it.isFinite() && it > 0 }?.let { (it * 1000).roundToLong() },
        explicit, rank, releaseTitle = releaseTitle?.takeIf { it.isNotBlank() }, artistBrowseId = artistBrowseId,
        verifiedAudio = provenance == AudioProvenance.ART_TRACK,
        audioProvenance = provenance,
        isrc = isrc,
    )
}

private fun ArtistSummary.catalogItem(rank: Int): YTMusicCatalogItem? {
    if (id.isBlank() || name.isBlank()) return null
    return YTMusicCatalogItem(YTMusicCatalogItem.Kind.ARTIST, id, name, null, avatarUrl, null, false, rank)
}

private fun AlbumSummary.catalogItem(rank: Int, artistBrowseId: String?): YTMusicCatalogItem? {
    if (id.isBlank() || title.isBlank()) return null
    return YTMusicCatalogItem(
        YTMusicCatalogItem.Kind.ALBUM, id, title, artist.takeIf { it.isNotBlank() },
        thumbnailUrl, null, false, rank, title, year, releaseType, artistBrowseId,
    )
}
