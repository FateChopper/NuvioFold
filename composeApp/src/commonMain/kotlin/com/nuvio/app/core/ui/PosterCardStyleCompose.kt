package com.nuvio.app.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import com.nuvio.app.features.themestore.LocalSkin
import com.nuvio.app.features.themestore.Skins

/** A screen's own poster style; null follows Settings. */
internal val LocalPosterCardStyle = compositionLocalOf<PosterCardStyleUiState?> { null }

@Composable
internal fun rememberPosterCardStyleUiState(): PosterCardStyleUiState {
    LocalPosterCardStyle.current?.let { return it }
    PosterCardStyleRepository.ensureLoaded()
    val uiState by PosterCardStyleRepository.uiState.collectAsState()
    val skin = LocalSkin.current.skin
    if (uiState.cornerRadiusChosen || skin == Skins.Nuvio) return uiState
    return remember(uiState, skin) { uiState.copy(cornerRadiusDp = skin.posterCorner.value.toInt()) }
}