package com.nuvio.app.foldable.details

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.Image
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.BackdropFocusState
import com.nuvio.app.core.ui.focusedAlignment
import com.nuvio.app.core.ui.rememberBackdropFocusState
import com.nuvio.app.core.ui.revealAlpha
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.components.HeroTrailerPlayerSurface
import com.nuvio.app.features.details.components.loadedBackdropImageBitmap
import com.nuvio.app.foldable.art.FoldArtBox
import com.nuvio.app.foldable.glass.LocalFoldSolidGlass
import com.nuvio.app.foldable.home.FoldAmbientState
import com.nuvio.app.foldable.home.FoldArtLight
import com.nuvio.app.foldable.home.FoldGlassButton
import com.nuvio.app.foldable.home.foldAmbient
import com.nuvio.app.foldable.home.foldArtMelt
import com.nuvio.app.foldable.home.rememberFoldArtLight
import com.nuvio.app.foldable.home.rememberFoldLightStyle
import com.nuvio.app.foldable.motion.FoldMotion
import com.nuvio.app.foldable.motion.rememberArrival
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.fold_details_mute_trailer
import nuvio.composeapp.generated.resources.fold_details_unmute_trailer
import org.jetbrains.compose.resources.stringResource

private const val ArtZoom = 1.08f

/** Darker than on Home: a title page has a paragraph on its art. */
private const val TextLuminance = 0.05f

/** A title page's muted trailer: it plays in place of the art once it is [ready]. */
internal class FoldHeroTrailer(
    val sourceUrl: String?,
    val sourceAudioUrl: String?,
    val ready: Boolean,
    val muted: Boolean,
    val playWhenReady: () -> Boolean,
    val onMuteToggle: () -> Unit,
    val onReady: () -> Unit,
    val onFinished: () -> Unit,
)

/** The picture of a title page, kept above its layouts: a hero that is new to the page starts with it, and does not load it again. */
@Stable
private class DetailPicture(val url: String, val focus: BackdropFocusState) {
    var image by mutableStateOf<Image?>(null)
    var painter by mutableStateOf<Painter?>(null)
    var light by mutableStateOf<FoldArtLight?>(null)
}

@Composable
private fun rememberDetailPicture(meta: MetaDetails, ambient: FoldAmbientState): DetailPicture? {
    val url = meta.background ?: meta.poster ?: return null
    val focus = rememberBackdropFocusState(url)
    val picture = remember(url, focus) { DetailPicture(url, focus) }
    val light = rememberFoldArtLight(url, picture.image, rememberFoldLightStyle())
    SideEffect { picture.light = light }
    LaunchedEffect(light) { light?.let { ambient.show(it.ambient) } }
    return picture
}

/**
 * The art of a title page, or its trailer, melting into the page below and shaded behind [text]. [placed] sizes and moves
 * the picture inside this box.
 */
@Composable
private fun FoldDetailArt(
    name: String,
    picture: DetailPicture,
    trailer: FoldHeroTrailer,
    text: () -> Rect,
    onLoaded: (Painter, ImageBitmap?) -> Unit,
    modifier: Modifier,
    placed: Modifier,
) {
    val focus = picture.focus
    val light = picture.light
    // Held back until its light is known, so it never flashes brighter behind the text.
    val reveal by animateFloatAsState(if (light == null) 0f else focus.revealAlpha, FoldMotion.fade())
    val trailerAlpha by animateFloatAsState(if (trailer.ready) 1f else 0f, FoldMotion.fade())
    val alignment = focus.focusedAlignment(Alignment.TopCenter)
    val artBox = remember { FoldArtBox(ArtZoom) }
    val zoomed = placed.graphicsLayer {
        scaleX = ArtZoom
        scaleY = ArtZoom
    }
    Box(modifier.foldArtMelt(light, alignment, ArtZoom, TextLuminance, text)) {
        AsyncImage(
            model = artBox.request(picture.url),
            contentDescription = name,
            placeholder = picture.painter,
            modifier = zoomed.then(with(artBox) { Modifier.measured() }).graphicsLayer { alpha = reveal },
            alignment = alignment,
            contentScale = ContentScale.Crop,
            onSuccess = { state ->
                focus.onImageLoaded(state.result.image)
                picture.image = state.result.image
                picture.painter = state.painter
                onLoaded(state.painter, loadedBackdropImageBitmap(state.result))
            },
            onError = { focus.onImageFailed() },
        )
        if (trailer.sourceUrl != null) {
            HeroTrailerPlayerSurface(
                sourceUrl = trailer.sourceUrl,
                sourceAudioUrl = trailer.sourceAudioUrl,
                playWhenReady = trailer.playWhenReady(),
                muted = trailer.muted,
                modifier = zoomed.graphicsLayer { alpha = trailerAlpha },
                onReady = trailer.onReady,
                onEnded = trailer.onFinished,
                onError = trailer.onFinished,
            )
        }
    }
}

/** [FoldDetailArt] for the hero that shows it: where its text is, and the art's place in the hero and in its own box. */
internal typealias FoldDetailArtSlot = @Composable (text: () -> Rect, modifier: Modifier, placed: Modifier) -> Unit

/**
 * One art for all layouts of a title page, so folding never shows an empty hero while art loads that is already there.
 * Lights [ambient] with its colours. Where the hero stays the same, a playing trailer goes on in its new place.
 */
@Composable
internal fun rememberDetailArt(
    meta: MetaDetails,
    ambient: FoldAmbientState,
    trailer: FoldHeroTrailer,
    onLoaded: (Painter, ImageBitmap?) -> Unit,
): FoldDetailArtSlot {
    val currentTrailer by rememberUpdatedState(trailer)
    val currentOnLoaded by rememberUpdatedState(onLoaded)
    val name by rememberUpdatedState(meta.name)
    val picture by rememberUpdatedState(rememberDetailPicture(meta, ambient))
    return remember {
        movableContentOf { text: () -> Rect, modifier: Modifier, placed: Modifier ->
            picture?.let { FoldDetailArt(name, it, currentTrailer, text, currentOnLoaded, modifier, placed) }
        }
    }
}

/** Turns a playing trailer's sound on and off, level with the back button. */
@Composable
internal fun FoldTrailerSound(trailer: FoldHeroTrailer, modifier: Modifier = Modifier) {
    if (!trailer.ready || trailer.sourceUrl == null) return
    val shown = rememberArrival(0, FoldMotion.fade())
    FoldGlassButton(
        icon = if (trailer.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
        label = stringResource(if (trailer.muted) Res.string.fold_details_unmute_trailer else Res.string.fold_details_mute_trailer),
        solid = LocalFoldSolidGlass.current,
        modifier = modifier.statusBarsPadding().padding(top = 6.dp, end = 16.dp).graphicsLayer { alpha = shown.value },
        onClick = trailer.onMuteToggle,
    )
}

/** The top of the page's own light, for a header that covers what scrolls under it. */
@Composable
internal fun FoldAmbientHeader(ambient: FoldAmbientState, screenHeight: Dp) = Box(
    Modifier
        .wrapContentHeight(align = Alignment.Top, unbounded = true)
        .fillMaxWidth()
        .height(screenHeight)
        .foldAmbient(ambient, MaterialTheme.colorScheme.background),
)
