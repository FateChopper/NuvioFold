package com.nuvio.app.foldable.player

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.features.player.bookPostureOrNull
import com.nuvio.app.foldable.hinge.LocalFoldBend
import com.nuvio.app.foldable.home.FoldAmbientFromArt
import com.nuvio.app.foldable.home.FoldAmbientState
import com.nuvio.app.foldable.home.foldAmbient

private val LocalFoldPlayerLight = staticCompositionLocalOf<FoldAmbientState?> { null }

/** Lights the halves of a bent player that hold no video with the title's [art], loaded the first time the device starts to bend. */
@Composable
internal fun FoldPlayerLight(art: String?, content: @Composable () -> Unit) {
    val state = remember { FoldAmbientState() }
    val bent = LocalFold.current != null || bookPostureOrNull() != null || LocalFoldBend.current?.begun == true
    var wanted by remember { mutableStateOf(bent) }
    if (bent) wanted = true
    if (wanted) {
        FoldAmbientFromArt(state) { art }
        LaunchedEffect(state) { state.follow() }
    }
    CompositionLocalProvider(LocalFoldPlayerLight provides state, content)
}

/** Opaque: the light of [FoldPlayerLight], black without art. */
@Composable
internal fun Modifier.foldPlayerLit(): Modifier =
    LocalFoldPlayerLight.current?.let { foldAmbient(it, Color.Black) } ?: background(Color.Black)
