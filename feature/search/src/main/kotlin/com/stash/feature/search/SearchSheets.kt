package com.stash.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.stash.core.data.artistphotos.SelectedArtistPhoto
import com.stash.core.ui.visual.VisualDesign
import com.stash.feature.search.contract.CatalogSource
import com.stash.feature.search.contract.DefaultSearchSources
import com.stash.feature.search.contract.SearchResultAction
import com.stash.feature.search.contract.SearchResultType
import com.stash.feature.search.contract.SearchSourceSelection
import com.stash.feature.search.contract.UniversalSearchActions
import com.stash.feature.search.contract.UniversalSearchResult

@Composable
internal fun SearchResultSheet(
    result: UniversalSearchResult,
    shownArtwork: String?,
    artistPhotos: Map<String, SelectedArtistPhoto>,
    preparing: Boolean,
    onDismiss: () -> Unit,
    onAction: (SearchResultAction) -> Unit,
    extraActions: @Composable () -> Unit = {},
) {
    SearchSheet(onDismiss) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SearchArtwork(
                displayedSearchArtwork(result.identity, result.type, shownArtwork ?: result.artworkUrl, artistPhotos),
                result.type.icon,
                result.type == SearchResultType.ARTIST,
                width = 64.dp,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(result.title, Modifier.semantics { heading() }, style = VisualDesign.Heading)
                val description = result.musicMetadata.joinToString(" · ")
                if (description.isNotEmpty()) Text(description, style = VisualDesign.Body, color = VisualDesign.Muted)
            }
        }
        val duration = result.durationMs?.takeIf { it >= 1_000 }?.let { formatSearchDuration(it) }
        val explicit = if (result.isExplicit) stringResource(R.string.universal_search_explicit) else null
        Text(
            listOfNotNull(
                stringResource(result.identity.source.nameRes), stringResource(result.resultLabelRes), duration, explicit,
            ).joinToString(" · "),
            color = VisualDesign.Muted,
            style = VisualDesign.Body,
        )
        val action = result.primarySearchAction
        if (action != null) {
            TextButton({ onAction(action) }, enabled = !preparing) {
                Text(stringResource(action.searchLabel))
            }
        } else {
            Text(stringResource(R.string.universal_search_catalog_only), style = VisualDesign.Body)
        }
        extraActions()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchSheet(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = searchSurface(.045f),
        contentColor = VisualDesign.Ink,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = VisualDesign.Gutter, end = VisualDesign.Gutter, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}
