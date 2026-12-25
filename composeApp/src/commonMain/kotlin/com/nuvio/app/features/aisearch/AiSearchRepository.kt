package com.nuvio.app.features.aisearch

import com.nuvio.app.core.poster.CustomPosterScreen
import com.nuvio.app.core.poster.CustomPosterUrlRepository
import com.nuvio.app.core.poster.withCustomPosterUrls
import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.catalog.fetchCatalogPage
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.search.supportsSearch
import com.nuvio.app.features.servers.ServerCatalog
import com.nuvio.app.features.servers.ServerMediaKind
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/** One place to look a title up: an add-on's search catalog or a media server. */
internal class AiSearchSource(
    val isSeries: Boolean,
    val search: suspend (title: String) -> List<MetaPreview>,
)

object AiSearchRepository {
    private const val PARALLEL_LOOKUPS = 4
    private const val LOOKUP_TIMEOUT_MS = 10_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _uiState = MutableStateFlow(AiSearchUiState())
    val uiState: StateFlow<AiSearchUiState> = _uiState.asStateFlow()

    private val _setup = MutableStateFlow<AiSearchSetup>(AiSearchSetup.Checking)
    val setup: StateFlow<AiSearchSetup> = _setup.asStateFlow()

    internal var ai: PhoneAi? = phoneAi()

    /** False where AI search should not even be offered. */
    val isOffered: Boolean get() = ai != null

    private var activeJob: Job? = null
    private var setupJob: Job? = null

    /** Finds out whether the phone's AI can be used. Never starts a download the user didn't ask for. */
    fun checkSetup() {
        if (setupJob?.isActive == true) return
        setupJob = scope.launch {
            _setup.value = when (ai?.status()) {
                PhoneAiStatus.Ready -> AiSearchSetup.Ready
                PhoneAiStatus.NeedsDownload -> AiSearchSetup.NeedsDownload()
                // Started earlier, perhaps before the app was last closed.
                PhoneAiStatus.Downloading -> follow(ai!!)
                PhoneAiStatus.Unavailable, null -> AiSearchSetup.Unavailable
            }
        }
    }

    fun download() {
        val ai = ai ?: return
        if (setupJob?.isActive == true) return
        setupJob = scope.launch { _setup.value = follow(ai) }
    }

    private suspend fun follow(ai: PhoneAi): AiSearchSetup {
        _setup.value = AiSearchSetup.Downloading(null)
        return try {
            ai.download().collect { _setup.value = AiSearchSetup.Downloading(it) }
            AiSearchSetup.Ready
        } catch (error: AiSearchException) {
            AiSearchSetup.NeedsDownload(error.problem)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // The phone's download manager can be switched off or refuse the file.
            AiSearchSetup.NeedsDownload(AiSearchProblem.DownloadFailed)
        }
    }

    /** Stops a running download, or deletes the model to free its space. */
    fun removeModel() {
        val ai = ai ?: return
        val running = setupJob
        clear()
        setupJob = scope.launch {
            running?.cancelAndJoin()
            ai.remove()
            _setup.value = AiSearchSetup.NeedsDownload()
        }
    }

    fun ask(request: String, addons: List<ManagedAddon>) =
        ask(request, sourcesFrom(addons), freshPages(addons, request, CurrentDateProvider.todayIsoDate().year()))

    /**
     * Asks twice: which titles the AI knows for [request], and which of the newest titles on [freshPages] fit it,
     * because the AI has never heard of those.
     */
    internal fun ask(request: String, sources: List<AiSearchSource>, freshPages: List<FreshPage> = emptyList()) {
        val wanted = request.trim()
        val ai = ai
        if (wanted.isEmpty() || ai == null) return
        activeJob?.cancel()
        if (sources.isEmpty() && freshPages.isEmpty()) {
            _uiState.value = AiSearchUiState(wanted, problem = AiSearchProblem.NoSources)
            return
        }
        _uiState.value = AiSearchUiState(wanted, isLoading = true)
        activeJob = scope.launch { answer(ai, wanted, sources, freshPages) }
    }

    private suspend fun answer(
        ai: PhoneAi,
        request: String,
        sources: List<AiSearchSource>,
        freshPages: List<FreshPage>,
    ) = coroutineScope {
        val freshTitles = async { loadFreshTitles(freshPages, request, CurrentDateProvider.todayIsoDate()) }
        val known = MutableStateFlow(emptyMap<Int, AiSearchResult>())
        val fresh = MutableStateFlow(emptyList<AiSearchResult>())
        fun results() =
            alternate(known.value.entries.sortedBy { it.key }.map { it.value }, fresh.value).distinctBy { it.item.stableKey() }
        fun showSoFar() = publish(AiSearchUiState(request, isLoading = true, results = results()))

        var problem: AiSearchProblem? = null
        // Each title is looked up as soon as the AI has written it down.
        val lookUps = mutableListOf<Job>()
        val permits = Semaphore(PARALLEL_LOOKUPS)
        try {
            ai.suggestTitles(request).collect { suggestion ->
                val place = lookUps.size
                lookUps += launch {
                    val item = permits.withPermit { firstMatch(suggestion, sources) } ?: return@launch
                    known.update { it + (place to AiSearchResult(item, suggestion.reason)) }
                    showSoFar()
                }
            }
        } catch (error: AiSearchException) {
            problem = error.problem
        }
        // One question at a time: the phone runs one model.
        val titles = freshTitles.await()
        if (titles.isNotEmpty()) {
            try {
                ai.pickFrom(titles, request).collect { pick ->
                    fresh.update { it + pick }
                    showSoFar()
                }
            } catch (error: AiSearchException) {
                problem = problem ?: error.problem
            }
        }
        lookUps.joinAll()
        val results = results()
        publish(
            AiSearchUiState(
                request = request,
                results = results,
                problem = when {
                    results.isNotEmpty() -> null
                    lookUps.isNotEmpty() -> AiSearchProblem.NotInSources
                    else -> problem ?: AiSearchProblem.NoIdeas
                },
            ),
        )
    }

    /** The AI's best known title stays first, in case one particular title was meant; then new and known take turns. */
    private fun alternate(known: List<AiSearchResult>, fresh: List<AiSearchResult>): List<AiSearchResult> =
        (0 until maxOf(known.size, fresh.size)).flatMap { listOfNotNull(known.getOrNull(it), fresh.getOrNull(it)) }

    fun clear() {
        activeJob?.cancel()
        _uiState.value = AiSearchUiState()
    }

    /** Drops [state] when another request has taken over, or the screen was cleared. */
    private fun publish(state: AiSearchUiState) = _uiState.update { if (it.request == state.request) state else it }

    private suspend fun firstMatch(suggestion: AiSuggestion, sources: List<AiSearchSource>): MetaPreview? =
        // The AI mixes up films and series, so the other kind is worth a look too.
        sources.sortedBy { it.isSeries != suggestion.isSeries }.firstNotNullOfOrNull { source ->
            val candidates = try {
                withTimeoutOrNull(LOOKUP_TIMEOUT_MS) { source.search(suggestion.title) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            candidates?.let { bestMatch(suggestion, it) }
        }

    private fun sourcesFrom(addons: List<ManagedAddon>): List<AiSearchSource> {
        val catalogs = addons.enabledAddons().flatMap { addon ->
            val manifest = addon.manifest ?: return@flatMap emptyList()
            manifest.catalogs
                .filter { it.supportsSearch() && it.type in SEARCHED_TYPES }
                .map { catalog ->
                    AiSearchSource(isSeries = catalog.type != "movie") { title ->
                        fetchCatalogPage(manifest.transportUrl, catalog.type, catalog.id, search = title)
                            .items.withCustomPosterUrls(searchPosterPattern())
                    }
                }
        }
        val servers = ServerCatalog.searchTargets()
            .filter { it.kind == ServerMediaKind.MOVIE || it.kind == ServerMediaKind.SERIES }
            .map { target ->
                AiSearchSource(isSeries = target.kind == ServerMediaKind.SERIES) { title ->
                    ServerCatalog.searchSection(target, title).items
                }
            }
        return catalogs + servers
    }

    private val SEARCHED_TYPES = setOf("movie", "series", "anime")
}

internal fun searchPosterPattern(): String {
    CustomPosterUrlRepository.ensureLoaded()
    return CustomPosterUrlRepository.patternForScreen(CustomPosterScreen.SEARCH)
}
