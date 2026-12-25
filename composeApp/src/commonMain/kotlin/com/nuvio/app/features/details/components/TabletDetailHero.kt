package com.nuvio.app.features.details.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.format.extractReleaseYearForDisplay
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.core.ui.LocalVerticalBarPadding
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.formatRuntimeForDisplay
import com.nuvio.app.foldable.details.FoldDetailArtSlot
import com.nuvio.app.foldable.details.FoldHeroTrailer
import com.nuvio.app.foldable.details.FoldTrailerSound
import com.nuvio.app.foldable.hinge.settles
import com.nuvio.app.foldable.home.FoldHeroTitle
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.detail_logo_content_description
import nuvio.composeapp.generated.resources.details_director
import nuvio.composeapp.generated.resources.details_season_count
import nuvio.composeapp.generated.resources.details_writer
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** A title's hero in a pane of its own, or above the sections on a tablet: its art fills all of it. */
@Composable
internal fun TabletDetailHero(
    meta: MetaDetails,
    showOverview: Boolean,
    showOverallRatings: Boolean,
    isMdbListActive: Boolean,
    ratingOrder: List<String> = emptyList(),
    horizontalPadding: Dp,
    art: FoldDetailArtSlot,
    trailer: FoldHeroTrailer,
    actions: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val space = NuvioTokens.Space
    val tabletop = LocalFold.current != null
    var logoLoadError by remember(meta.id, meta.logo) { mutableStateOf(false) }
    val logoUrl = meta.logo?.takeIf { it.isNotBlank() }
    var textBounds by remember { mutableStateOf(Rect.Zero) }

    Box(modifier = modifier.fillMaxWidth()) {
        art({ textBounds }, Modifier.matchParentSize(), Modifier.fillMaxSize())
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .settles("title")
                .padding(LocalVerticalBarPadding.current)
                .widthIn(max = 760.dp)
                .padding(
                    start = horizontalPadding,
                    end = space.s32,
                    top = TabletHeroTopInset,
                    bottom = if (tabletop) space.s16 else space.s32,
                )
                .onPlaced { textBounds = it.boundsInParent() },
        ) {
            if (logoUrl != null && !logoLoadError) {
                AsyncImage(
                    model = logoUrl,
                    contentDescription = stringResource(Res.string.detail_logo_content_description, meta.name),
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .height(120.dp),
                    alignment = Alignment.CenterStart,
                    contentScale = ContentScale.Fit,
                    onError = { logoLoadError = true },
                )
            } else {
                FoldHeroTitle(meta.name, largest = if (tabletop) 48 else 56, maxHeight = if (tabletop) 56.dp else 220.dp)
            }
            if (showOverview) {
                Spacer(modifier = Modifier.height(space.s14))
                TabletHeroMetaRow(meta = meta, showImdbRating = showOverallRatings && !isMdbListActive)
                AnimatedVisibility(
                    visible = isMdbListActive && meta.externalRatings.isNotEmpty(),
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Column {
                        Spacer(modifier = Modifier.height(space.s12))
                        DetailRatingsRow(
                            ratings = meta.externalRatings,
                            modifier = Modifier.widthIn(max = 520.dp),
                            ratingOrder = ratingOrder,
                        )
                    }
                }
            }
            val credit = when {
                !showOverview -> null
                meta.director.isNotEmpty() -> stringResource(Res.string.details_director) to meta.director
                meta.writer.isNotEmpty() -> stringResource(Res.string.details_writer) to meta.writer
                else -> null
            }
            if (meta.genres.isNotEmpty() || credit != null) {
                FlowRow(
                    modifier = Modifier.padding(top = space.s8),
                    horizontalArrangement = Arrangement.spacedBy(space.s16),
                    verticalArrangement = Arrangement.spacedBy(space.s4),
                ) {
                    if (meta.genres.isNotEmpty()) {
                        Text(
                            text = meta.genres.take(4).joinToString(", "),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    credit?.let { (label, names) -> MetaLabelValueRow(label = label, value = names.joinToString(", ")) }
                }
            }
            meta.description?.takeIf { showOverview && it.isNotBlank() }?.let { synopsis ->
                Spacer(modifier = Modifier.height(space.s12))
                ExpandableDescription(
                    text = synopsis,
                    collapsedMaxLines = if (tabletop) 2 else 4,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = NuvioTokens.Type.bodyLg,
                        lineHeight = NuvioTokens.LineHeight.bodyLg,
                        letterSpacing = NuvioTokens.LetterSpacing.none,
                    ),
                )
            }
            if (actions != null) {
                Spacer(modifier = Modifier.height(if (tabletop) space.s16 else space.s24))
                actions()
            }
        }

        FoldTrailerSound(trailer, Modifier.align(Alignment.TopEnd).padding(LocalVerticalBarPadding.current))
    }
}

@Composable
private fun TabletHeroMetaRow(meta: MetaDetails, showImdbRating: Boolean) {
    val colorScheme = MaterialTheme.colorScheme
    val seasonCount = remember(meta.videos) {
        meta.videos.mapNotNull { it.season }.filter { it > 0 }.toSet().size
    }
    val metaItems = buildList {
        meta.releaseInfo?.let(::extractReleaseYearForDisplay)?.let { add(it.toString()) }
        if (seasonCount > 0) add(pluralStringResource(Res.plurals.details_season_count, seasonCount, seasonCount))
        formatRuntimeForDisplay(meta.runtime)?.let(::add)
    }
    val validImdbRating = meta.imdbRating
        ?.takeIf { showImdbRating }
        ?.toDoubleOrNull()
        ?.takeIf { it > 0.0 }
        ?.let(::formatOneDecimal)
    val ratingMedia = remember(meta) { meta.ratingReference() }
    val ratingState by rememberRatingState(ratingMedia)
    val itemStyle = MaterialTheme.typography.titleMedium.copy(
        fontSize = NuvioTokens.Type.bodyLg,
        fontWeight = FontWeight.Bold,
        letterSpacing = NuvioTokens.LetterSpacing.none,
    )

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s16),
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        metaItems.forEach { item ->
            Text(
                text = item,
                style = itemStyle,
                color = colorScheme.onBackground,
                maxLines = 1,
            )
        }
        meta.ageRating?.takeIf { it.isNotBlank() }?.let { rating ->
            DetailHeroMetaBadge(text = rating)
        }
        if (validImdbRating != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ImdbRatingSourceLabel(storeTextStyle = itemStyle)
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = validImdbRating,
                    style = itemStyle,
                    color = colorScheme.onBackground,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        if (ratingState.isAvailable) {
            DetailRating(
                media = ratingMedia,
                title = meta.name,
                state = ratingState,
            )
        }
    }
}

private val TabletHeroTopInset = 96.dp
