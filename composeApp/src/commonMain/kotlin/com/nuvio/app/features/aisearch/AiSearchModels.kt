package com.nuvio.app.features.aisearch

import com.nuvio.app.features.home.MetaPreview

/** A film or series the AI suggests. It may not exist: [AiSearchRepository] only shows those a source has. */
internal data class AiSuggestion(
    val title: String,
    val year: Int? = null,
    val isSeries: Boolean = false,
    val reason: String = "",
)

enum class AiSearchProblem {
    /** The phone's AI is busy, or gave no answer. */
    Unavailable,

    /** The model could not be fetched, or arrived damaged. */
    DownloadFailed,

    /** No room on the phone for the model. */
    NoSpace,

    /** The AI had no titles for this request. */
    NoIdeas,

    /** No add-on or media server that can be searched. */
    NoSources,

    /** The AI suggested titles, but no source has them. */
    NotInSources,
}

internal class AiSearchException(val problem: AiSearchProblem) : Exception(problem.name)

data class AiSearchResult(
    val item: MetaPreview,
    val reason: String,
)

data class AiSearchUiState(
    /** The request these results answer; empty before the first one. */
    val request: String = "",
    val isLoading: Boolean = false,
    val results: List<AiSearchResult> = emptyList(),
    val problem: AiSearchProblem? = null,
)

/** Whether the phone's AI can be used yet. */
sealed interface AiSearchSetup {
    data object Checking : AiSearchSetup

    /** This phone has too little memory for the model, or a processor the engine doesn't support. */
    data object Unavailable : AiSearchSetup

    /** The model must be fetched once. [problem] is why the last try failed. */
    data class NeedsDownload(val problem: AiSearchProblem? = null) : AiSearchSetup

    data class Downloading(val percent: Int?) : AiSearchSetup

    data object Ready : AiSearchSetup
}
