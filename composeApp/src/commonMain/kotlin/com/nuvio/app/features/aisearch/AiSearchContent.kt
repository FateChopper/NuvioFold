package com.nuvio.app.features.aisearch

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.components.HomeEmptyStateCard
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.foldable.HingeSplit
import com.nuvio.app.foldable.endBeforeVerticalHinge
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.action_retry
import nuvio.composeapp.generated.resources.ai_search_ask_about
import nuvio.composeapp.generated.resources.ai_search_download
import nuvio.composeapp.generated.resources.ai_search_download_message
import nuvio.composeapp.generated.resources.ai_search_download_title
import nuvio.composeapp.generated.resources.ai_search_downloading
import nuvio.composeapp.generated.resources.ai_search_downloading_message
import nuvio.composeapp.generated.resources.ai_search_downloading_percent
import nuvio.composeapp.generated.resources.ai_search_example_cosy
import nuvio.composeapp.generated.resources.ai_search_example_heist
import nuvio.composeapp.generated.resources.ai_search_example_plot
import nuvio.composeapp.generated.resources.ai_search_example_short
import nuvio.composeapp.generated.resources.ai_search_intro
import nuvio.composeapp.generated.resources.ai_search_looking
import nuvio.composeapp.generated.resources.ai_search_notice
import nuvio.composeapp.generated.resources.ai_search_problem_download
import nuvio.composeapp.generated.resources.ai_search_problem_no_ideas
import nuvio.composeapp.generated.resources.ai_search_problem_no_space
import nuvio.composeapp.generated.resources.ai_search_problem_not_in_sources
import nuvio.composeapp.generated.resources.ai_search_problem_title
import nuvio.composeapp.generated.resources.ai_search_problem_unavailable
import nuvio.composeapp.generated.resources.ai_search_remove
import nuvio.composeapp.generated.resources.ai_search_remove_confirm
import nuvio.composeapp.generated.resources.ai_search_remove_message
import nuvio.composeapp.generated.resources.ai_search_remove_title
import nuvio.composeapp.generated.resources.ai_search_unsupported_message
import nuvio.composeapp.generated.resources.ai_search_unsupported_title
import nuvio.composeapp.generated.resources.compose_search_empty_no_search_catalogs_message
import nuvio.composeapp.generated.resources.media_movies
import nuvio.composeapp.generated.resources.media_series
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** From here on, results sit in two columns (one on each side of a vertical hinge). */
private val TwoColumnWidth = 600.dp

/** Whether [query] reads like a description rather than a title, so that AI search is worth offering. */
internal fun readsLikeDescription(query: String): Boolean = query.trim().split(Regex("\\s+")).size >= 4

/** Everything under the search field in AI search. The AI isn't asked until the user submits. */
internal fun LazyListScope.aiSearchItems(
    state: AiSearchUiState,
    setup: AiSearchSetup,
    width: Dp,
    horizontalPadding: Dp,
    onDownload: () -> Unit,
    onRemoveModel: () -> Unit,
    onCheckSetup: () -> Unit,
    onAsk: (String) -> Unit,
    onPosterClick: ((MetaPreview) -> Unit)?,
    onPosterLongClick: ((MetaPreview) -> Unit)?,
) {
    val side = Modifier.padding(horizontal = horizontalPadding)
    if (setup != AiSearchSetup.Ready) {
        item(key = "ai_setup") { AiSearchSetupCard(setup, onDownload, onRemoveModel, onCheckSetup, side.endBeforeVerticalHinge()) }
        return
    }
    if (state.request.isEmpty()) {
        item(key = "ai_examples") { AiSearchExamples(onAsk, onRemoveModel, side.endBeforeVerticalHinge()) }
        return
    }
    if (state.problem != null) {
        item(key = "ai_problem") {
            AiSearchProblemCard(
                problem = state.problem,
                onRetry = { onAsk(state.request) },
                modifier = side.endBeforeVerticalHinge(),
            )
        }
        return
    }
    if (state.isLoading) {
        item(key = "ai_looking") { AiSearchWaiting(stringResource(Res.string.ai_search_looking), side) }
    }
    val columns = if (width >= TwoColumnWidth) 2 else 1
    state.results.chunked(columns).forEach { row ->
        item(key = "ai_" + row.first().item.stableKey()) {
            val card: @Composable (AiSearchResult, Modifier) -> Unit = { result, modifier ->
                AiSearchResultCard(
                    result = result,
                    onClick = onPosterClick?.let { { it(result.item) } },
                    onLongClick = onPosterLongClick?.let { { it(result.item) } },
                    modifier = modifier,
                )
            }
            if (columns == 1) {
                card(row.first(), side.padding(bottom = 12.dp))
            } else {
                HingeSplit(
                    modifier = Modifier.padding(bottom = 12.dp),
                    fallbackStartWidth = width / 2,
                    start = { card(row.first(), Modifier.padding(start = horizontalPadding, end = 10.dp)) },
                    end = { row.getOrNull(1)?.let { card(it, Modifier.padding(start = 10.dp, end = horizontalPadding)) } },
                )
            }
        }
    }
    // People who start from normal search never see the intro, so this is said here too.
    item(key = "ai_notice") {
        Text(
            text = stringResource(Res.string.ai_search_notice),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = side.endBeforeVerticalHinge(),
        )
    }
}

@Composable
private fun AiSearchResultCard(
    result: AiSearchResult,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val item = result.item
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .combinedClickable(
                enabled = onClick != null,
                role = Role.Button,
                onLongClick = onLongClick,
                onClick = { onClick?.invoke() },
            )
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(84.dp)
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            AsyncImage(
                model = item.poster,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val type = stringResource(if (item.type == "movie") Res.string.media_movies else Res.string.media_series)
            Text(
                text = listOfNotNull(type, item.releaseInfo?.takeIf(String::isNotBlank)).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (result.reason.isNotEmpty()) {
                Text(
                    text = result.reason,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiSearchExamples(onAsk: (String) -> Unit, onRemoveModel: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = stringResource(Res.string.ai_search_intro),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                Res.string.ai_search_example_cosy,
                Res.string.ai_search_example_plot,
                Res.string.ai_search_example_heist,
                Res.string.ai_search_example_short,
            ).forEach { example ->
                val request = stringResource(example)
                Chip(label = request, selected = false, onClick = { onAsk(request) })
            }
        }
        RemoveModelButton(onRemoveModel)
    }
}

/** Fetching it again takes a while, so this asks first. */
@Composable
private fun RemoveModelButton(onRemove: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { asking = true }, contentPadding = PaddingValues(0.dp)) {
        Text(stringResource(Res.string.ai_search_remove))
    }
    if (asking) {
        DialogSurface(
            onDismissRequest = { asking = false },
            title = stringResource(Res.string.ai_search_remove_title),
            message = stringResource(Res.string.ai_search_remove_message),
        ) {
            DialogButtons {
                DialogButton(stringResource(Res.string.action_cancel), onClick = { asking = false }, style = DialogButtonStyle.Secondary)
                DialogButton(
                    stringResource(Res.string.ai_search_remove_confirm),
                    onClick = {
                        asking = false
                        onRemove()
                    },
                    style = DialogButtonStyle.Destructive,
                )
            }
        }
    }
}

@Composable
private fun AiSearchWaiting(message: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NuvioLoadingIndicator(modifier = Modifier.size(22.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AiSearchSetupCard(
    setup: AiSearchSetup,
    onDownload: () -> Unit,
    onStop: () -> Unit,
    onCheckSetup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (setup) {
        AiSearchSetup.Checking, AiSearchSetup.Ready -> Unit
        AiSearchSetup.Unavailable -> HomeEmptyStateCard(
            title = stringResource(Res.string.ai_search_unsupported_title),
            message = stringResource(Res.string.ai_search_unsupported_message),
            modifier = modifier,
            actionLabel = stringResource(Res.string.action_retry),
            onActionClick = onCheckSetup,
        )
        is AiSearchSetup.NeedsDownload -> HomeEmptyStateCard(
            title = stringResource(Res.string.ai_search_download_title),
            message = stringResource(setup.problem?.message() ?: Res.string.ai_search_download_message),
            modifier = modifier,
            actionLabel = stringResource(Res.string.ai_search_download),
            onActionClick = onDownload,
        )
        is AiSearchSetup.Downloading -> HomeEmptyStateCard(
            title = setup.percent?.let { stringResource(Res.string.ai_search_downloading_percent, it) }
                ?: stringResource(Res.string.ai_search_downloading),
            message = stringResource(Res.string.ai_search_downloading_message),
            modifier = modifier,
            actionLabel = stringResource(Res.string.action_cancel),
            onActionClick = onStop,
        )
    }
}

@Composable
private fun AiSearchProblemCard(problem: AiSearchProblem, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    HomeEmptyStateCard(
        title = stringResource(Res.string.ai_search_problem_title),
        message = stringResource(problem.message()),
        modifier = modifier,
        actionLabel = stringResource(Res.string.action_retry),
        onActionClick = onRetry,
    )
}

private fun AiSearchProblem.message(): StringResource = when (this) {
    AiSearchProblem.Unavailable -> Res.string.ai_search_problem_unavailable
    AiSearchProblem.DownloadFailed -> Res.string.ai_search_problem_download
    AiSearchProblem.NoSpace -> Res.string.ai_search_problem_no_space
    AiSearchProblem.NoIdeas -> Res.string.ai_search_problem_no_ideas
    AiSearchProblem.NoSources -> Res.string.compose_search_empty_no_search_catalogs_message
    AiSearchProblem.NotInSources -> Res.string.ai_search_problem_not_in_sources
}

/** Offered above normal results: hands [query] to AI search. */
@Composable
internal fun AskAiRow(query: String, onAsk: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(role = Role.Button, onClick = onAsk)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Text(
            text = stringResource(Res.string.ai_search_ask_about, query),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
