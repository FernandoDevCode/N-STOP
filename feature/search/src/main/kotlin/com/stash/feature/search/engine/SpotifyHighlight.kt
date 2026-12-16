package com.stash.feature.search.engine

import com.stash.feature.search.contract.CatalogSource
import com.stash.feature.search.contract.SearchResultType
import com.stash.feature.search.contract.UniversalSearchResult

/** A local decision about the single editorial slot. Category and Top ranks are immutable. */
internal data class MusicHighlight(
    val result: UniversalSearchResult?,
    val versionMissing: Boolean = false,
)

private enum class Qualifier(val pattern: String) {
    LIVE("live|ao vivo|en vivo"),
    SLOWED("slowed(?: down)?|slow motion|desacelerad[ao]"),
    SPED_UP("sped ?up|acelerad[ao]"),
    REMIX("remix(?:ed)?"),
    ACOUSTIC("acoustic|acustic[ao]|unplugged"),
    REMASTER("remaster(?:ed|izad[ao])?"),
    INSTRUMENTAL("instrumental"),
    COVER("cover"),
    EDIT("(?:radio )?edit"),
    CLEAN("clean|censurad[ao]"),
    EXPLICIT("explicit|explicit[ao]"),
    DEMO("demo"),
    KARAOKE("karaoke"),
    EXTENDED("extended"),
    ;

    val words = Regex("""\b(?:$pattern)\b""")
}

private val separators = Regex("""[^\p{L}\p{M}\p{N}]+""")
private val year = Regex("""\b(?:19|20)\d{2}\b""")
private fun words(value: String) = searchTextKey(value).replace(separators, " ").trim()
private fun qualifiers(value: String) = Qualifier.entries.filterTo(mutableSetOf()) { it.words.containsMatchIn(value) }

private val versionWords = Regex(Qualifier.entries.joinToString("|") { it.words.pattern })
private val versionExtras = Regex("""\b(?:version|versao|reverb|and|plus|down)\b""")

private fun UniversalSearchResult.credits() =
    (artistNames + listOfNotNull(subtitle)).map(::words).filter(String::isNotBlank)

/**
 * Use whole words and a title boundary. Never treat a word inside an artist name
 * or an unrelated title containing the query as evidence of the requested version.
 */
internal fun musicHighlight(query: String, music: List<UniversalSearchResult>): MusicHighlight {
    val official = music.firstOrNull { it.identity.source == CatalogSource.YOUTUBE_MUSIC }
        ?: music.firstOrNull { it.identity.source == CatalogSource.SPOTIFY && it.topRank == 0 }
    val normal = MusicHighlight(official)
    val text = words(query)
    if (!versionWords.containsMatchIn(text)) return normal
    if (official != null) {
        val title = words(official.title)
        // Treat literal titles, artists and title + credit pairs as names.
        if (title == text || official.credits().any { text == "$title $it" || text == "$it $title" }) {
            return normal
        }
    }
    val tracks = music.filter { it.identity.source != CatalogSource.YOUTUBE && it.type == SearchResultType.TRACK }
    val first = versionWords.findAll(text).firstOrNull { it.range.first > 0 } ?: return normal
    val before = text.substring(0, first.range.first).trim()
    val suffix = text.substring(first.range.first)
    val requirements = qualifiers(suffix)
    val residual = versionExtras.replace(versionWords.replace(suffix, " "), " ")
        .let { year.replace(it, " ") }.let(::words)
    // Non-qualifying words after the version must have a real context (credit or venue).
    val context = residual.takeIf { it.isNotEmpty() }
    if (context != null && !context.startsWith("at ") && !context.startsWith("in ") &&
        tracks.none { context in it.credits() || words(it.title) == before } &&
        !versionWords.containsMatchIn(text.substringAfterLast(' '))
    ) return normal

    val requestedYear = year.find(text)?.value
    val titleQuery = if (requestedYear != null && (Qualifier.REMASTER in requirements || Qualifier.LIVE in requirements)) {
        before.removeSuffix(" $requestedYear")
    } else before
    val compatible = tracks.sortedWith(compareBy<UniversalSearchResult> { it.topRank ?: Int.MAX_VALUE }
        .thenBy { it.providerRank }).firstOrNull { track ->
        val credits = track.credits()
        val candidate = words(track.title)
        val base = sequenceOf(titleQuery).plus(credits.asSequence().flatMap {
            sequenceOf(titleQuery.removePrefix("$it "), titleQuery.removeSuffix(" $it"))
        }).firstOrNull { it.isNotBlank() && (candidate == it || candidate.startsWith("$it ")) }
            ?: return@firstOrNull false
        val tail = candidate.removePrefix(base).trim()
        val label = words(track.versionLabel.orEmpty())
        // "Time After Time (Remastered)" does not satisfy "Time remastered".
        val tailVersion = year.replace(tail, "").trim()
        if (tailVersion.isNotEmpty() && !tailVersion.startsWith("version ") &&
            versionWords.find(tailVersion)?.range?.first != 0 && tail != label) return@firstOrNull false
        val description = words("$tail $label")
        if ("reverb" in suffix && "reverb" !in description) return@firstOrNull false
        if ("radio edit" in suffix && "radio edit" !in description) return@firstOrNull false
        if (context != null && context !in credits && " $context " !in " $description ") return@firstOrNull false
        val evidence = qualifiers(description)
        val release = words(track.release?.title.orEmpty())
        if (Qualifier.REMASTER in requirements && Qualifier.REMASTER.words.containsMatchIn(release)) {
            evidence += Qualifier.REMASTER
        }
        if (track.explicitKnown) {
            val rating = if (track.isExplicit) Qualifier.EXPLICIT else Qualifier.CLEAN
            if (rating in requirements) evidence += rating
            if (track.isExplicit && Qualifier.CLEAN in requirements ||
                !track.isExplicit && Qualifier.EXPLICIT in requirements) return@firstOrNull false
        }
        if (requestedYear != null && requestedYear !in base &&
            requestedYear !in description && requestedYear !in release) return@firstOrNull false
        evidence == requirements
    }
    return MusicHighlight(compatible, versionMissing = compatible == null)
}
