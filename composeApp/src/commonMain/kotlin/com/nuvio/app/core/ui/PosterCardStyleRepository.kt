package com.nuvio.app.core.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal const val DefaultPosterCardWidthDp = 126
internal const val DefaultPosterCardHeightDp = 189
internal const val DefaultPosterCardCornerRadiusDp = 12

@Serializable
private data class StoredPosterCardStylePreferences(
    val widthDp: Int = DefaultPosterCardWidthDp,
    val heightDp: Int = DefaultPosterCardHeightDp,
    val cornerRadiusDp: Int = DefaultPosterCardCornerRadiusDp,
    val catalogLandscapeModeEnabled: Boolean = false,
    val hideLabelsEnabled: Boolean = false,
    val alwaysShowLandscapeClearlogo: Boolean = false,
    val showLibraryBadge: Boolean = true,
    // Absent in what older versions stored: a value other than the default was chosen then.
    val widthChosen: Boolean = widthDp != DefaultPosterCardWidthDp,
    val cornerRadiusChosen: Boolean = cornerRadiusDp != DefaultPosterCardCornerRadiusDp,
    val labelsChosen: Boolean = hideLabelsEnabled,
)

data class PosterCardStyleUiState(
    val widthDp: Int = DefaultPosterCardWidthDp,
    val heightDp: Int = DefaultPosterCardHeightDp,
    val cornerRadiusDp: Int = DefaultPosterCardCornerRadiusDp,
    val catalogLandscapeModeEnabled: Boolean = false,
    val hideLabelsEnabled: Boolean = false,
    val alwaysShowLandscapeClearlogo: Boolean = false,
    val showLibraryBadge: Boolean = true,
    val widthChosen: Boolean = false,
    val cornerRadiusChosen: Boolean = false,
    val labelsChosen: Boolean = false,
) {
    /** Until the user chooses, Home leaves out the title under a poster, which shows it, but not under a wide backdrop. */
    val hidesHomeLabels: Boolean get() = if (labelsChosen) hideLabelsEnabled else !catalogLandscapeModeEnabled

    /** Square and wide art rarely shows its title, so only the user's own choice hides the label there. */
    internal fun hidesLabelUnder(shape: NuvioPosterShape): Boolean = hideLabelsEnabled && (labelsChosen || shape == NuvioPosterShape.Poster)
}

object PosterCardStyleRepository {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _uiState = MutableStateFlow(PosterCardStyleUiState())
    val uiState: StateFlow<PosterCardStyleUiState> = _uiState.asStateFlow()

    private var hasLoaded = false

    fun ensureLoaded() {
        if (hasLoaded) return
        loadFromDisk()
    }

    fun onProfileChanged() {
        loadFromDisk()
    }

    fun clearLocalState() {
        hasLoaded = false
        _uiState.value = PosterCardStyleUiState()
    }

    /** Null goes back to the automatic width. */
    fun setWidthDp(widthDp: Int?) {
        val width = widthDp ?: DefaultPosterCardWidthDp
        update { it.copy(widthDp = width, heightDp = width * 3 / 2, widthChosen = widthDp != null) }
    }

    /** Null goes back to the automatic radius. */
    fun setCornerRadiusDp(cornerRadiusDp: Int?) = update {
        it.copy(cornerRadiusDp = cornerRadiusDp ?: DefaultPosterCardCornerRadiusDp, cornerRadiusChosen = cornerRadiusDp != null)
    }

    fun setCatalogLandscapeModeEnabled(enabled: Boolean) {
        ensureLoaded()
        if (_uiState.value.catalogLandscapeModeEnabled == enabled) return
        _uiState.value = _uiState.value.copy(catalogLandscapeModeEnabled = enabled)
        persist()
    }

    fun setHideLabelsEnabled(enabled: Boolean) = update { it.copy(hideLabelsEnabled = enabled, labelsChosen = true) }

    fun setAlwaysShowLandscapeClearlogo(enabled: Boolean) {
        ensureLoaded()
        if (_uiState.value.alwaysShowLandscapeClearlogo == enabled) return
        _uiState.value = _uiState.value.copy(alwaysShowLandscapeClearlogo = enabled)
        persist()
    }

    fun setShowLibraryBadge(enabled: Boolean) {
        ensureLoaded()
        if (_uiState.value.showLibraryBadge == enabled) return
        _uiState.value = _uiState.value.copy(showLibraryBadge = enabled)
        persist()
    }

    fun resetToDefaults() {
        ensureLoaded()
        if (_uiState.value == PosterCardStyleUiState()) return
        _uiState.value = PosterCardStyleUiState()
        persist()
    }

    private fun update(change: (PosterCardStyleUiState) -> PosterCardStyleUiState) {
        ensureLoaded()
        val next = change(_uiState.value)
        if (next == _uiState.value) return
        _uiState.value = next
        persist()
    }

    private fun loadFromDisk() {
        hasLoaded = true

        val payload = PosterCardStyleStorage.loadPayload().orEmpty().trim()
        if (payload.isEmpty()) {
            _uiState.value = PosterCardStyleUiState()
            return
        }

        val stored = runCatching {
            json.decodeFromString<StoredPosterCardStylePreferences>(payload)
        }.getOrNull()

        _uiState.value = if (stored != null) {
            val widthDp = stored.widthDp.takeIf { it > 0 } ?: DefaultPosterCardWidthDp
            val heightDp = stored.heightDp.takeIf { it > 0 } ?: ((widthDp * 3) / 2)
            val cornerRadiusDp = stored.cornerRadiusDp.coerceAtLeast(0)
            PosterCardStyleUiState(
                widthDp = widthDp,
                heightDp = heightDp,
                cornerRadiusDp = cornerRadiusDp,
                catalogLandscapeModeEnabled = stored.catalogLandscapeModeEnabled,
                hideLabelsEnabled = stored.hideLabelsEnabled,
                alwaysShowLandscapeClearlogo = stored.alwaysShowLandscapeClearlogo,
                showLibraryBadge = stored.showLibraryBadge,
                widthChosen = stored.widthChosen,
                cornerRadiusChosen = stored.cornerRadiusChosen,
                labelsChosen = stored.labelsChosen,
            )
        } else {
            PosterCardStyleUiState()
        }
    }

    private fun persist() {
        PosterCardStyleStorage.savePayload(
            json.encodeToString(
                StoredPosterCardStylePreferences(
                    widthDp = _uiState.value.widthDp,
                    heightDp = _uiState.value.heightDp,
                    cornerRadiusDp = _uiState.value.cornerRadiusDp,
                    catalogLandscapeModeEnabled = _uiState.value.catalogLandscapeModeEnabled,
                    hideLabelsEnabled = _uiState.value.hideLabelsEnabled,
                    alwaysShowLandscapeClearlogo = _uiState.value.alwaysShowLandscapeClearlogo,
                    showLibraryBadge = _uiState.value.showLibraryBadge,
                    widthChosen = _uiState.value.widthChosen,
                    cornerRadiusChosen = _uiState.value.cornerRadiusChosen,
                    labelsChosen = _uiState.value.labelsChosen,
                ),
            ),
        )
    }
}