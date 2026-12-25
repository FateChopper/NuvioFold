package com.nuvio.app.features.search

import com.nuvio.app.foldable.glass.foldHeaderBackground
import com.nuvio.app.foldable.glass.FoldPageArt
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import com.nuvio.app.foldable.hinge.KeepRowInColumns
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.network.NetworkCondition
import com.nuvio.app.core.network.NetworkStatusRepository
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.NuvioNetworkOfflineCard
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.nuvioConsumePointerEvents
import com.nuvio.app.core.ui.withDuplicateSafeLazyKeys
import com.nuvio.app.core.ui.ScreenActivityEffect
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.firstEnabledManifestError
import com.nuvio.app.features.addons.hasPendingEnabledManifests
import com.nuvio.app.features.aisearch.AiSearchRepository
import com.nuvio.app.features.aisearch.AiSearchSetup
import com.nuvio.app.features.aisearch.AskAiRow
import com.nuvio.app.features.aisearch.aiSearchItems
import com.nuvio.app.features.aisearch.readsLikeDescription
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.buildAddonCatalogRefreshSignature
import com.nuvio.app.features.home.components.HomeCatalogRowSection
import com.nuvio.app.features.home.components.HomeEmptyStateCard
import com.nuvio.app.features.home.components.homeSectionHorizontalPaddingForWidth
import com.nuvio.app.features.home.components.HomeSkeletonRow
import com.nuvio.app.features.home.components.foldPosterGridColumns
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.foldable.HingeStack
import com.nuvio.app.foldable.endBeforeVerticalHinge
import com.nuvio.app.foldable.rememberFoldGridState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_retry
import nuvio.composeapp.generated.resources.ai_search_placeholder
import nuvio.composeapp.generated.resources.ai_search_title
import nuvio.composeapp.generated.resources.compose_nav_search
import nuvio.composeapp.generated.resources.home_empty_no_sources_title
import nuvio.composeapp.generated.resources.search_empty_no_sources_message
import nuvio.composeapp.generated.resources.compose_search_clear
import nuvio.composeapp.generated.resources.compose_search_discover_title
import nuvio.composeapp.generated.resources.compose_search_empty_failed_message
import nuvio.composeapp.generated.resources.compose_search_empty_failed_title
import nuvio.composeapp.generated.resources.compose_search_empty_no_results_message
import nuvio.composeapp.generated.resources.compose_search_empty_no_results_title
import nuvio.composeapp.generated.resources.compose_search_empty_no_search_catalogs_message
import nuvio.composeapp.generated.resources.compose_search_empty_no_search_catalogs_title
import nuvio.composeapp.generated.resources.compose_search_placeholder
import nuvio.composeapp.generated.resources.compose_search_recent_searches
import nuvio.composeapp.generated.resources.compose_search_remove_recent_search
import org.jetbrains.compose.resources.stringResource

@Composable
fun SearchScreen(
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    onPosterClick: ((MetaPreview) -> Unit)? = null,
    onPosterLongClick: ((MetaPreview) -> Unit)? = null,
    searchFocusRequestCount: Int = 0,
    scrollToTopRequests: Flow<Unit> = emptyFlow(),
) {
    val focusRequester = remember { FocusRequester() }
    // The tabletop header pane's scroll; hoisted so it outlives flat ↔ tabletop, which recomposes that pane.
    val topPaneListState = rememberLazyListState()
    var isSearchFocused by remember { mutableStateOf(false) }

    ScreenActivityEffect(listState) { screenActive ->
        if (!screenActive) {
            isSearchFocused = false
            listState.stopScroll()
        }
    }

    ScreenActivityEffect(searchFocusRequestCount) { screenActive ->
        if (screenActive && searchFocusRequestCount > 0) {
            focusRequester.requestFocus()
        }
    }

    LaunchedEffect(Unit) {
        AddonRepository.initialize()
        WatchedRepository.ensureLoaded()
        SearchHistoryRepository.ensureLoaded()
    }

    val addonsUiState by AddonRepository.uiState.collectAsStateWithLifecycle()
    val uiState by SearchRepository.uiState.collectAsStateWithLifecycle()
    val discoverUiState by SearchRepository.discoverUiState.collectAsStateWithLifecycle()
    val homeCatalogSettingsUiState by remember {
        HomeCatalogSettingsRepository.snapshot()
        HomeCatalogSettingsRepository.uiState
    }.collectAsStateWithLifecycle()
    val recentSearches by SearchHistoryRepository.uiState.collectAsStateWithLifecycle()
    val watchedUiState by WatchedRepository.uiState.collectAsStateWithLifecycle()
    val fullyWatchedSeriesKeys by WatchedRepository.fullyWatchedSeriesKeys.collectAsStateWithLifecycle()
    val networkStatusUiState by NetworkStatusRepository.uiState.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    // In AI search the query is a description, asked only when submitted; the live catalog search rests.
    var aiSearch by rememberSaveable { mutableStateOf(false) }
    val aiUiState by AiSearchRepository.uiState.collectAsStateWithLifecycle()
    val aiSetup by AiSearchRepository.setup.collectAsStateWithLifecycle()
    var lastRequestedQuery by rememberSaveable { mutableStateOf<String?>(null) }
    var observedOfflineState by remember { mutableStateOf(false) }
    val showDiscover = query.isBlank() && !aiSearch
    val discoverInFocus by remember(showDiscover, listState) {
        derivedStateOf {
            showDiscover && listState.firstVisibleItemIndex > 0
        }
    }

    ScreenActivityEffect(scrollToTopRequests) { screenActive ->
        if (!screenActive) return@ScreenActivityEffect
        scrollToTopRequests.collect {
            listState.animateScrollToItem(0)
        }
    }

    val addonRefreshKey = remember(addonsUiState.addons) {
        buildAddonCatalogRefreshSignature(addonsUiState.addons)
    }
    val addonManifestsLoading = addonsUiState.addons.hasPendingEnabledManifests()

    ScreenActivityEffect(addonRefreshKey, homeCatalogSettingsUiState.hideUnreleasedContent) { screenActive ->
        if (!screenActive) return@ScreenActivityEffect
        SearchRepository.refreshDiscover(addonsUiState.addons)
    }

    ScreenActivityEffect(query, addonRefreshKey, homeCatalogSettingsUiState.hideUnreleasedContent, aiSearch) { screenActive ->
        if (!screenActive || aiSearch) return@ScreenActivityEffect
        val normalizedQuery = query.trim()
        if (normalizedQuery.isBlank()) {
            lastRequestedQuery = null
            SearchRepository.clear()
        } else {
            delay(350)
            lastRequestedQuery = normalizedQuery
            SearchRepository.search(
                query = normalizedQuery,
                addons = addonsUiState.addons,
            )
        }
    }

    ScreenActivityEffect(listState, showDiscover, discoverUiState.canLoadMore, discoverUiState.isLoading) { screenActive ->
        if (!screenActive || !showDiscover) return@ScreenActivityEffect

        snapshotFlow {
                val layoutInfo = listState.layoutInfo
                val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                lastVisible >= layoutInfo.totalItemsCount - 4
            }
            .filter { it && discoverUiState.canLoadMore && !discoverUiState.isLoading }
            .collect {
                SearchRepository.loadMoreDiscover()
            }
    }

    ScreenActivityEffect(query, lastRequestedQuery, uiState.isLoading, uiState.sections) { screenActive ->
        if (!screenActive) return@ScreenActivityEffect
        val normalizedQuery = query.trim()
        if (normalizedQuery.isBlank()) return@ScreenActivityEffect
        if (lastRequestedQuery != normalizedQuery) return@ScreenActivityEffect
        if (uiState.isLoading || uiState.sections.isEmpty()) return@ScreenActivityEffect
        SearchHistoryRepository.recordSearch(normalizedQuery)
    }

    ScreenActivityEffect(networkStatusUiState.condition, query, addonRefreshKey) { screenActive ->
        if (!screenActive) return@ScreenActivityEffect
        when (networkStatusUiState.condition) {
            NetworkCondition.NoInternet,
            NetworkCondition.ServersUnreachable,
            -> {
                observedOfflineState = true
            }

            NetworkCondition.Online -> {
                if (!observedOfflineState) return@ScreenActivityEffect
                observedOfflineState = false

                val normalizedQuery = query.trim()
                if (normalizedQuery.isBlank()) {
                    SearchRepository.refreshDiscover(
                        addons = addonsUiState.addons,
                        forceRefresh = true,
                    )
                } else if (!aiSearch) {
                    SearchRepository.search(
                        query = normalizedQuery,
                        addons = addonsUiState.addons,
                        forceRefresh = true,
                    )
                }
            }

            NetworkCondition.Unknown,
            NetworkCondition.Checking,
            -> Unit
        }
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
    ) {
        // Alpha's poster column count; our FoldGridState splits it per side when a vertical hinge crosses the grid.
        val discoverGridState = rememberFoldGridState(maxWidth, fallbackColumns = foldPosterGridColumns(maxWidth))
        val discoverColumns = discoverGridState.columns
        FoldPageArt {
            val scrolled = (listState.firstVisibleItemIndex - 1).coerceAtLeast(0)
            val items = uiState.sections.run { getOrNull(scrolled) ?: firstOrNull() }?.items
            items?.firstOrNull()?.poster ?: discoverUiState.items.run { getOrNull(scrolled * discoverColumns) ?: firstOrNull() }?.poster
        }
        val focusManager = LocalFocusManager.current
        val searchScope = rememberCoroutineScope()
        fun showFirstResult() {
            if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
                searchScope.launch { listState.scrollToItem(0) }
            }
        }
        fun useHistory(value: String) {
            query = value
            focusManager.clearFocus()
            showFirstResult()
        }
        fun askAi(request: String) {
            aiSearch = true
            query = request
            if (request.isBlank()) return
            focusManager.clearFocus()
            showFirstResult()
            if (AiSearchRepository.setup.value == AiSearchSetup.Ready) AiSearchRepository.ask(request, addonsUiState.addons)
        }
        ScreenActivityEffect(aiSearch) { screenActive ->
            if (screenActive && aiSearch) AiSearchRepository.checkSetup()
        }
        // What was typed before the phone's AI was ready is asked once it is.
        LaunchedEffect(aiSetup) {
            if (aiSearch && aiSetup == AiSearchSetup.Ready && aiUiState.request.isEmpty()) askAi(query)
        }
        val completions = remember(isSearchFocused, query, recentSearches) {
            if (isSearchFocused) foldCompletions(query.trim(), recentSearches) else emptyList()
        }
        // Reserve room for the separate 48 dp remove target in each cell.
        val pairHistory = maxWidth >= 640.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val homeSectionPadding = remember(maxWidth) {
            homeSectionHorizontalPaddingForWidth(maxWidth.value)
        }
        val tabletop = LocalFold.current != null
        // Moving the header detaches its focus target, which drops focus: take it back if the user was typing.
        val typing = isSearchFocused
        LaunchedEffect(tabletop) {
            if (typing) {
                withFrameNanos {}
                focusRequester.requestFocus()
            }
        }
        val headerTitle = when {
            aiSearch -> stringResource(Res.string.ai_search_title)
            query.isNotBlank() -> stringResource(Res.string.compose_nav_search)
            // In tabletop, listState scrolls only the results pane; Discover's heading stays in view in the top pane.
            discoverInFocus && !tabletop -> stringResource(Res.string.compose_search_discover_title)
            else -> stringResource(Res.string.compose_nav_search)
        }
        val header = remember {
            // Moved, not recreated, between the flat and tabletop layouts, so the field keeps its state.
            movableContentOf { title: String ->
                SearchHeader(
                    title = title,
                    query = query,
                    onQueryChange = {
                        query = it
                        if (it.isBlank()) AiSearchRepository.clear()
                        showFirstResult()
                    },
                    aiSearch = aiSearch,
                    onAiSearchChange = { on ->
                        if (on) {
                            askAi(query)
                        } else {
                            aiSearch = false
                            AiSearchRepository.clear()
                        }
                        showFirstResult()
                    },
                    onAsk = { askAi(query) },
                    focusRequester = focusRequester,
                    onFocusChanged = { isSearchFocused = it },
                )
            }
        }

        val headerItems: LazyListScope.() -> Unit = {
            if (showDiscover) {
                if (isSearchFocused && recentSearches.isNotEmpty()) {
                    item(key = "recent_searches") {
                        SearchRecentSection(
                            recentSearches = recentSearches,
                            pairHistory = pairHistory,
                            onSearchPress = { useHistory(it) },
                            onRemoveSearch = SearchHistoryRepository::removeSearch,
                        )
                    }
                }
                discoverHeader(
                    state = discoverUiState,
                    onTypeSelected = SearchRepository::selectDiscoverType,
                    onCatalogSelected = SearchRepository::selectDiscoverCatalog,
                    onGenreSelected = SearchRepository::selectDiscoverGenre,
                )
            }
        }

        // The list gets one fixed answer per composition: a new one landing mid-measure would change its item count.
        val aiAnswer = aiUiState
        val aiReadiness = aiSetup
        val resultItems: LazyListScope.() -> Unit = {
            if (aiSearch) {
                aiSearchItems(
                    state = aiAnswer,
                    setup = aiReadiness,
                    width = this@BoxWithConstraints.maxWidth,
                    horizontalPadding = homeSectionPadding,
                    onDownload = AiSearchRepository::download,
                    onRemoveModel = AiSearchRepository::removeModel,
                    onCheckSetup = AiSearchRepository::checkSetup,
                    onAsk = { askAi(it) },
                    onPosterClick = onPosterClick,
                    onPosterLongClick = onPosterLongClick,
                )
            } else if (showDiscover) {
                discoverGrid(
                    state = discoverUiState,
                    isSourceLoading = addonManifestsLoading,
                    columns = discoverColumns,
                    gridState = discoverGridState,
                    networkCondition = networkStatusUiState.condition,
                    onRetry = {
                        NetworkStatusRepository.requestRefresh(force = true)
                        if (addonsUiState.addons.firstEnabledManifestError() != null) {
                            AddonRepository.refreshAll()
                        } else {
                            SearchRepository.refreshDiscover(
                                addons = addonsUiState.addons,
                                forceRefresh = true,
                            )
                        }
                    },
                    watchedKeys = watchedUiState.watchedKeys,
                    fullyWatchedSeriesKeys = fullyWatchedSeriesKeys,
                    onPosterClick = onPosterClick,
                    onPosterLongClick = onPosterLongClick,
                )
            } else {
                val normalizedQuery = query.trim()
                if (completions.isNotEmpty()) {
                    item(key = "fold_recent_matches") {
                        FoldHistoryMatches(normalizedQuery, completions) { useHistory(it) }
                    }
                }
                val titlesMissing = uiState.emptyStateReason == SearchEmptyStateReason.NoResults
                if (AiSearchRepository.isOffered && (titlesMissing || readsLikeDescription(normalizedQuery))) {
                    item(key = "ask_ai") {
                        AskAiRow(
                            query = normalizedQuery,
                            onAsk = { askAi(normalizedQuery) },
                            modifier = Modifier
                                .padding(horizontal = homeSectionPadding)
                                .padding(bottom = 12.dp)
                                .endBeforeVerticalHinge(),
                        )
                    }
                }
                val isWaitingForSearch = normalizedQuery.isNotBlank() && lastRequestedQuery != normalizedQuery
                when {
                    isWaitingForSearch -> {
                        items(2) {
                            HomeSkeletonRow(
                                horizontalPadding = homeSectionPadding,
                            )
                        }
                    }

                    (uiState.isLoading || addonManifestsLoading) && uiState.sections.isEmpty() -> {
                        items(2) {
                            HomeSkeletonRow(
                                horizontalPadding = homeSectionPadding,
                            )
                        }
                    }

                    uiState.sections.isEmpty() -> {
                        item {
                            SearchEmptyStateCard(
                                reason = uiState.emptyStateReason,
                                errorMessage = uiState.errorMessage,
                                networkCondition = networkStatusUiState.condition,
                                onRetry = {
                                    if (normalizedQuery.isNotBlank()) {
                                        NetworkStatusRepository.requestRefresh(force = true)
                                        if (addonsUiState.addons.firstEnabledManifestError() != null) {
                                            AddonRepository.refreshAll()
                                        } else {
                                            SearchRepository.search(
                                                query = normalizedQuery,
                                                addons = addonsUiState.addons,
                                                forceRefresh = true,
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .padding(horizontal = homeSectionPadding)
                                    .endBeforeVerticalHinge(),
                            )
                        }
                    }

                    else -> {
                        items(
                            items = uiState.sections.withDuplicateSafeLazyKeys { section -> section.key },
                            key = { section -> section.lazyKey },
                        ) { keyedSection ->
                            val section = keyedSection.value
                            HomeCatalogRowSection(
                                section = section,
                                modifier = Modifier.padding(bottom = 12.dp),
                                watchedKeys = watchedUiState.watchedKeys,
                                fullyWatchedSeriesKeys = fullyWatchedSeriesKeys,
                                onPosterClick = onPosterClick,
                                onPosterLongClick = onPosterLongClick,
                            )
                        }
                        if (uiState.isLoading) {
                            item(key = "search_loading_more") {
                                HomeSkeletonRow(
                                    horizontalPadding = homeSectionPadding,
                                )
                            }
                        }
                    }
                }
            }
        }

        val recentsShown = showDiscover && isSearchFocused && recentSearches.isNotEmpty()
        val discoverItems = if (showDiscover) DiscoverHeaderItems + (if (discoverUiState.selectedCatalog != null) 1 else 0) else 0
        KeepRowInColumns(
            state = listState,
            columns = if (showDiscover) discoverColumns else 1,
            header = if (tabletop) 0 else 1 + discoverItems + (if (recentsShown) 1 else 0),
        )
        if (tabletop) {
            // Tabletop: the field and filters above the hinge, the results below it, each scrolling on its own.
            HingeStack(
                modifier = Modifier.fillMaxSize(),
                top = {
                    NuvioScreen(horizontalPadding = 0.dp, listState = topPaneListState) {
                        item { header(headerTitle) }
                        headerItems()
                    }
                },
                bottom = {
                    NuvioScreen(horizontalPadding = 0.dp, topPadding = NuvioTokens.Space.s16, listState = listState) {
                        resultItems()
                    }
                },
            )
        } else {
            NuvioScreen(
                horizontalPadding = 0.dp,
                listState = listState,
                modifier = Modifier.fillMaxSize(),
            ) {
                stickyHeader { header(headerTitle) }
                headerItems()
                resultItems()
            }
        }
    }
}

@Composable
private fun SearchHeader(
    title: String,
    query: String,
    onQueryChange: (String) -> Unit,
    aiSearch: Boolean,
    onAiSearchChange: (Boolean) -> Unit,
    onAsk: () -> Unit,
    focusRequester: FocusRequester,
    onFocusChanged: (Boolean) -> Unit,
) {
    Box(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .foldHeaderBackground(MaterialTheme.colorScheme.background)
                .nuvioConsumePointerEvents(),
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
        ) {
            NuvioScreenHeader(
                title = title,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Spacer(modifier = Modifier.height(6.dp))
            Box(modifier = Modifier.padding(horizontal = 16.dp).endBeforeVerticalHinge(halfOpenedOnly = true)) {
                NuvioInputField(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = stringResource(if (aiSearch) Res.string.ai_search_placeholder else Res.string.compose_search_placeholder),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
                    shape = RoundedCornerShape(NuvioTokens.Radius.xl),
                    modifier = Modifier
                        .focusRequester(focusRequester)
                        .onFocusChanged { onFocusChanged(it.isFocused) },
                    onSearch = if (aiSearch) onAsk else null,
                    trailingContent = {
                        Row {
                            if (query.isNotBlank()) {
                                IconButton(onClick = { onQueryChange("") }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = stringResource(Res.string.compose_search_clear),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (AiSearchRepository.isOffered) {
                                IconToggleButton(checked = aiSearch, onCheckedChange = onAiSearchChange) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoAwesome,
                                        contentDescription = stringResource(Res.string.ai_search_title),
                                        tint = MaterialTheme.colorScheme.run { if (aiSearch) primary else onSurfaceVariant },
                                    )
                                }
                            }
                        }
                    },
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

@Composable
private fun SearchEmptyStateCard(
    reason: SearchEmptyStateReason?,
    errorMessage: String?,
    networkCondition: NetworkCondition,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (
        reason == SearchEmptyStateReason.RequestFailed &&
        (networkCondition == NetworkCondition.NoInternet || networkCondition == NetworkCondition.ServersUnreachable)
    ) {
        NuvioNetworkOfflineCard(
            condition = networkCondition,
            modifier = modifier,
            onRetry = onRetry,
        )
        return
    }

    val title: String
    val message: String

    when (reason) {
        SearchEmptyStateReason.NoActiveAddons -> {
            title = stringResource(Res.string.home_empty_no_sources_title)
            message = stringResource(Res.string.search_empty_no_sources_message)
        }

        SearchEmptyStateReason.NoSearchCatalogs -> {
            title = stringResource(Res.string.compose_search_empty_no_search_catalogs_title)
            message = stringResource(Res.string.compose_search_empty_no_search_catalogs_message)
        }

        SearchEmptyStateReason.RequestFailed -> {
            title = stringResource(Res.string.compose_search_empty_failed_title)
            message = errorMessage ?: stringResource(Res.string.compose_search_empty_failed_message)
        }

        SearchEmptyStateReason.NoResults, null -> {
            title = stringResource(Res.string.compose_search_empty_no_results_title)
            message = stringResource(Res.string.compose_search_empty_no_results_message)
        }
    }

    HomeEmptyStateCard(
        modifier = modifier,
        title = title,
        message = message,
        actionLabel = if (reason == SearchEmptyStateReason.RequestFailed) {
            stringResource(Res.string.action_retry)
        } else {
            null
        },
        onActionClick = if (reason == SearchEmptyStateReason.RequestFailed) onRetry else null,
    )
}

@Composable
private fun SearchRecentSection(
    pairHistory: Boolean,
    recentSearches: List<String>,
    onSearchPress: (String) -> Unit,
    onRemoveSearch: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(Res.string.compose_search_recent_searches),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(modifier = Modifier.height(4.dp))
        val columns = if (pairHistory && recentSearches.size > 1) 2 else 1
        for (first in recentSearches.indices step columns) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                repeat(columns) { offset ->
                    val recentQuery = recentSearches.getOrNull(first + offset)
                    if (recentQuery == null) {
                        Spacer(modifier = Modifier.weight(1f))
                    } else {
                        SearchRecentRow(
                            query = recentQuery,
                            onSearchPress = { onSearchPress(recentQuery) },
                            onRemovePress = { onRemoveSearch(recentQuery) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
    }
}

@Composable
internal fun SearchRecentRow(
    query: String,
    onSearchPress: () -> Unit,
    onRemovePress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onSearchPress)
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = query,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        IconButton(onClick = onRemovePress) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(Res.string.compose_search_remove_recent_search) + ", " + query,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}


// Use only the current profile's existing history. Matching never contacts a provider.
private fun foldCompletions(term: String, history: List<String>): List<String> {
    if (term.isEmpty()) return emptyList()
    val prefix = mutableListOf<String>()
    val other = mutableListOf<String>()
    for (entry in history) {
        if (entry.equals(term, ignoreCase = true)) continue
        val start = entry.indexOf(term, ignoreCase = true)
        if (start == 0) prefix.add(entry)
        else if (start > 0 && other.size < 5) other.add(entry)
        if (prefix.size == 5) break
    }
    return (prefix + other).take(5)
}

@Composable
private fun FoldHistoryMatches(term: String, matches: List<String>, select: (String) -> Unit) {
    val palette = MaterialTheme.colorScheme
    val heading = stringResource(Res.string.compose_search_recent_searches)
    androidx.compose.runtime.key(term) {
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item {
                Text(heading, style = MaterialTheme.typography.labelMedium,
                    color = palette.onSurfaceVariant, modifier = Modifier.widthIn(max = 112.dp),
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            items(matches) { value ->
                val label = remember(value, term, palette.primary) {
                    buildAnnotatedString {
                        append(value)
                        val start = value.indexOf(term, ignoreCase = true)
                        if (start >= 0 && term.isNotEmpty()) {
                            addStyle(SpanStyle(color = palette.primary, fontWeight = FontWeight.Bold),
                                start, start + term.length)
                        }
                    }
                }
                Box(
                    modifier = Modifier.widthIn(max = 248.dp).heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(palette.surfaceContainerHigh)
                        .clickable(role = androidx.compose.ui.semantics.Role.Button) { select(value) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(text = label, color = palette.onSurface,
                        style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
