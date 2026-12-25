package com.nuvio.app.features.home.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.format.formatReleaseDateForDisplay
import com.nuvio.app.core.i18n.localizedMediaStatusLabel
import com.nuvio.app.features.details.components.DetailHeroMetaBadge
import com.nuvio.app.features.details.components.ImdbRatingSourceLabel
import com.nuvio.app.features.details.components.RatingsRow
import com.nuvio.app.features.details.components.formatOneDecimal
import com.nuvio.app.features.details.formatRuntimeForDisplay
import com.nuvio.app.features.home.MetaPreview
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.media_movie
import nuvio.composeapp.generated.resources.media_series
import org.jetbrains.compose.resources.stringResource

private const val HERO_RATINGS_LIMIT = 3

@Composable
internal fun HomeHeroMetaRows(
    item: MetaPreview,
    showImdbRating: Boolean,
    showMdbListRatings: Boolean,
    ratingOrder: List<String> = emptyList(),
) {
    val type = item.type.trim().lowercase()
    val isSeries = type == "series" || type == "tv"
    val typeLabel = when (type) {
        "movie" -> stringResource(Res.string.media_movie)
        "series" -> stringResource(Res.string.media_series)
        else -> item.type.replaceFirstChar(Char::uppercase)
    }
    val genre = item.genres.firstOrNull()?.takeIf { it.isNotBlank() }
    val runtime = formatRuntimeForDisplay(item.runtime)?.takeIf { it.isNotBlank() }
    val release = item.releaseInfo?.takeIf { it.isNotBlank() }?.let(::formatReleaseDateForDisplay)
    val status = item.status?.trim()?.takeIf { it.isNotBlank() }
        ?.let { localizedMediaStatusLabel(it, isSeries).uppercase() }
    val badges = listOfNotNull(item.ageRating?.trim()?.takeIf { it.isNotBlank() }, status)
    val language = item.language?.trim()?.takeIf { it.isNotBlank() }?.uppercase()
    val ratings = if (showMdbListRatings) item.externalRatings else emptyList()
    val imdbRating = item.imdbRating?.trim()
        ?.takeIf { showImdbRating && ratings.isEmpty() }
        ?.toDoubleOrNull()
        ?.takeIf { it > 0.0 }
        ?.let(::formatOneDecimal)
    val primaryImdbRating = imdbRating?.takeIf { !isSeries && badges.isEmpty() }
    val secondaryImdbRating = imdbRating?.takeIf { primaryImdbRating == null }
    val rowArrangement = Arrangement.spacedBy(HeroMetaGap)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Where the row is too short for the genre (a pane beside the hinge), the type label goes first.
        OptionalLeadRow(
            keepLead = genre == null,
            lead = {
                Row(horizontalArrangement = rowArrangement, verticalAlignment = Alignment.CenterVertically) {
                    HeroMetaText(text = typeLabel)
                }
            },
        ) {
            genre?.let {
                HeroMetaText(text = it, modifier = Modifier.weight(1f, fill = false))
            }
            runtime?.let {
                HeroMetaText(text = it)
            }
            release?.let {
                HeroMetaText(text = it)
            }
            primaryImdbRating?.let {
                HeroImdbRating(rating = it)
            }
        }

        if (badges.isNotEmpty() || secondaryImdbRating != null || language != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = rowArrangement,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (badges.isNotEmpty()) {
                    DetailHeroMetaBadge(
                        text = badges.first(),
                        secondaryText = badges.getOrNull(1),
                        contentColor = MaterialTheme.colorScheme.onBackground,
                    )
                }
                secondaryImdbRating?.let {
                    HeroImdbRating(rating = it)
                }
                language?.let {
                    HeroMetaText(text = it)
                }
            }
        }

        if (ratings.isNotEmpty()) {
            RatingsRow(
                ratings = ratings,
                maxItems = HERO_RATINGS_LIMIT,
                order = ratingOrder,
            )
        }
    }
}

/**
 * One line: [lead], a [HeroMetaGap], then [content] (a row, so its weighted items work). [lead] is left out when the
 * line is too short for both at full width, unless [keepLead]. Decided from intrinsic widths in this layout pass.
 */
@Composable
private fun OptionalLeadRow(
    keepLead: Boolean,
    lead: @Composable () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    val row = @Composable {
        Row(
            horizontalArrangement = Arrangement.spacedBy(HeroMetaGap),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
    Layout(contents = listOf(lead, row), modifier = Modifier.fillMaxWidth()) { (leadMeasurables, rowMeasurables), constraints ->
        val width = constraints.maxWidth
        val gap = HeroMetaGap.roundToPx()
        val leadMeasurable = leadMeasurables.single()
        val rowMeasurable = rowMeasurables.single()
        val showLead = keepLead ||
            leadMeasurable.maxIntrinsicWidth(constraints.maxHeight) + gap +
            rowMeasurable.maxIntrinsicWidth(constraints.maxHeight) <= width
        val leadPlaceable = if (showLead) leadMeasurable.measure(Constraints(maxWidth = width)) else null
        val rowPlaceable = rowMeasurable.measure(
            Constraints(maxWidth = (width - (leadPlaceable?.width?.plus(gap) ?: 0)).coerceAtLeast(0)),
        )
        val rowX = if (leadPlaceable == null) 0 else leadPlaceable.width + if (rowPlaceable.width > 0) gap else 0
        val height = maxOf(leadPlaceable?.height ?: 0, rowPlaceable.height)
        layout(width, height) {
            leadPlaceable?.placeRelative(0, (height - leadPlaceable.height) / 2)
            rowPlaceable.placeRelative(rowX, (height - rowPlaceable.height) / 2)
        }
    }
}

private val HeroMetaGap = 14.dp

private val HeroMetaStyle: TextStyle
    @Composable get() = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)

@Composable
private fun HeroImdbRating(rating: String) {
    val textStyle = HeroMetaStyle
    Row(verticalAlignment = Alignment.CenterVertically) {
        ImdbRatingSourceLabel(storeTextStyle = textStyle)
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = rating,
            style = textStyle,
            color = Color.White,
            maxLines = 1,
        )
    }
}

@Composable
private fun HeroMetaText(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        modifier = modifier,
        style = HeroMetaStyle,
        color = Color.White.copy(alpha = 0.84f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
