package com.stash.feature.search.engine

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.stash.feature.search.RecentSearch
import com.stash.feature.search.RecentSearchesStore
import com.stash.feature.search.contract.CatalogIdentity
import com.stash.feature.search.contract.CatalogSource
import com.stash.feature.search.contract.RecentSearchItem
import com.stash.feature.search.contract.RecentSearchKind
import com.stash.feature.search.contract.SearchResultType
import com.stash.feature.search.recentSearchesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal class UniversalSearchHistory @Inject constructor(
    @ApplicationContext context: Context,
    private val legacy: RecentSearchesStore,
) {
    private val store = context.recentSearchesDataStore
    private val key = stringPreferencesKey("universal_entries")

    val recent = store.data.map { it[key] }.combine(legacy.recent) { saved, old ->
        saved?.let(::decodeHistory) ?: old.toUniversalHistory()
    }

    suspend fun record(item: RecentSearchItem) = update {
        (listOf(item) + it.filterNot { previous -> previous.id == item.id }).take(RecentSearchesStore.MAX)
    }

    suspend fun remove(item: RecentSearchItem) = update { entries -> entries.filterNot { it.id == item.id } }

    suspend fun clear() = update { emptyList() }

    private suspend fun update(transform: (List<RecentSearchItem>) -> List<RecentSearchItem>) {
        val old = legacy.recent.first()
        store.edit { prefs ->
            val entries = prefs[key]?.let(::decodeHistory) ?: old.toUniversalHistory()
            prefs[key] = JsonArray(transform(entries).map { entry ->
                JsonObject(buildMap {
                    put("label", JsonPrimitive(entry.label))
                    entry.subtitle?.let { put("subtitle", JsonPrimitive(it)) }
                    entry.resultType?.let { put("resultType", JsonPrimitive(it.name)) }
                    entry.artworkUrl?.let { put("artworkUrl", JsonPrimitive(it)) }
                    entry.browseIdentity?.let { put("browseId", JsonPrimitive(it.catalogId)) }
                    entry.durationMs?.let { put("durationMs", JsonPrimitive(it)) }
                    entry.albumTitle?.let { put("albumTitle", JsonPrimitive(it)) }
                    entry.explicit?.let { put("explicit", JsonPrimitive(it)) }
                    entry.resultIdentity?.let {
                        put("source", JsonPrimitive(it.source.name))
                        put("catalogId", JsonPrimitive(it.catalogId))
                        it.catalogUri?.let { uri -> put("catalogUri", JsonPrimitive(uri)) }
                    }
                })
            }).toString()
        }
    }
}

private fun decodeHistory(raw: String): List<RecentSearchItem> {
    val rows = runCatching { Json.parseToJsonElement(raw) as? JsonArray }.getOrNull()
    return rows.orEmpty().mapNotNull { row ->
        val item = row as? JsonObject ?: return@mapNotNull null
        fun field(key: String) = (item[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        val label = field("label") ?: return@mapNotNull null
        val sourceName = field("source") ?: return@mapNotNull queryHistoryItem(label)
        val source = CatalogSource.entries.firstOrNull { it.name == sourceName } ?: return@mapNotNull null
        val id = field("catalogId") ?: return@mapNotNull null
        val type = field("resultType")?.let { name -> SearchResultType.entries.find { it.name == name } }
            ?: legacyNavigationType(source, id)
        val browse = field("browseId")?.takeIf { source == CatalogSource.SPOTIFY }
            ?.let { CatalogIdentity(CatalogSource.YOUTUBE_MUSIC, it) }
        resultHistoryItem(label, field("subtitle"), CatalogIdentity(source, id, field("catalogUri")),
            type, field("artworkUrl"), browse).copy(
                durationMs = field("durationMs")?.toLongOrNull()?.takeIf { it >= 0 },
                albumTitle = field("albumTitle"),
                explicit = field("explicit")?.toBooleanStrictOrNull(),
            )
    }
}

private fun List<RecentSearch>.toUniversalHistory(): List<RecentSearchItem> = mapNotNull {
    if (it.text.isBlank()) return@mapNotNull null
    when (it.type) {
        RecentSearch.Type.QUERY -> queryHistoryItem(it.text)
        RecentSearch.Type.ARTIST -> it.artistId?.takeIf(String::isNotBlank)?.let { id ->
            resultHistoryItem(it.text, it.subtitle, CatalogIdentity(CatalogSource.YOUTUBE_MUSIC, id),
                SearchResultType.ARTIST, it.thumbnailUrl)
        }
        // Legacy track rows carry only display text. There is no original ID to reopen.
        RecentSearch.Type.TRACK -> null
    }
}.distinctBy(RecentSearchItem::id)

private val whitespace = Regex("""\s+""")

internal fun queryHistoryItem(query: String) = RecentSearchItem(
    id = "query:${query.trim().replace(whitespace, " ").lowercase()}",
    kind = RecentSearchKind.QUERY,
    label = query.trim(),
)

// PR #94 stored only identities. Its only navigable rows were YouTube Music artists and albums.
private fun legacyNavigationType(source: CatalogSource, id: String): SearchResultType? = when {
    source != CatalogSource.YOUTUBE_MUSIC -> null
    id.startsWith("UC") || id.startsWith("MPLAUC") -> SearchResultType.ARTIST
    id.startsWith("MPREb_") || id.startsWith("OLAK5uy_") -> SearchResultType.ALBUM
    else -> null
}

internal fun resultHistoryItem(
    label: String,
    subtitle: String?,
    identity: CatalogIdentity,
    type: SearchResultType? = null,
    artworkUrl: String? = null,
    browseIdentity: CatalogIdentity? = null,
) = RecentSearchItem(
    id = "result:${identity.source.name}:${identity.catalogId}",
    kind = RecentSearchKind.RESULT,
    label = label,
    subtitle = subtitle?.takeIf { it.isNotBlank() },
    resultIdentity = identity,
    resultType = type,
    artworkUrl = artworkUrl,
    browseIdentity = browseIdentity,
)

/** Recover explicit search origins from the previous build. Never infer a chip from an ID. */
suspend fun restoreSavedSearchOrigins(context: Context) {
    val prefs = context.getSharedPreferences("search_playback_origins", Context.MODE_PRIVATE)
    if (prefs.getBoolean("historyImported", false)) return
    val raw = context.recentSearchesDataStore.data.first()[stringPreferencesKey("universal_entries")]
    val entries = raw?.let(::decodeHistory).orEmpty()
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
        val editor = prefs.edit()
        val seen = mutableSetOf<String>()
        for (entry in entries) {
            val identity = entry.resultIdentity ?: continue
            val route = when (identity.source) {
                CatalogSource.YOUTUBE -> "video"
                CatalogSource.YOUTUBE_MUSIC -> "music"
                else -> continue
            }
            val id = identity.catalogId
            if (entry.resultType !in listOf(SearchResultType.TRACK, SearchResultType.VIDEO)) continue
            if (seen.add(id) && !prefs.contains(id)) editor.putString(id, route)
        }
        editor.putBoolean("historyImported", true).apply()
    }
}
