package com.nuvio.app.features.library

import androidx.compose.animation.core.tween
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.i18n.localizedMediaTypeLabel
import com.nuvio.app.core.poster.withCustomPosterUrl
import com.nuvio.app.core.ui.NuvioDropdownChip
import com.nuvio.app.core.ui.NuvioDropdownOption
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.components.PosterGridRow
import com.nuvio.app.features.home.components.PosterGridSkeletonRow
import com.nuvio.app.foldable.FoldGridState
import com.nuvio.app.foldable.PosterGridHingeGap
import com.nuvio.app.foldable.end
import com.nuvio.app.foldable.fadeScrollEnd
import com.nuvio.app.foldable.hasVerticalHinge
import com.nuvio.app.foldable.rememberHingeSpan
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.library_filter_all_types
import nuvio.composeapp.generated.resources.library_filter_genre
import nuvio.composeapp.generated.resources.library_filter_list
import nuvio.composeapp.generated.resources.library_filter_sort
import nuvio.composeapp.generated.resources.library_filter_type
import nuvio.composeapp.generated.resources.library_filter_watched
import nuvio.composeapp.generated.resources.library_filter_year
import nuvio.composeapp.generated.resources.library_type_all
import nuvio.composeapp.generated.resources.library_watched_filter_all
import nuvio.composeapp.generated.resources.library_watched_filter_unwatched
import nuvio.composeapp.generated.resources.library_watched_filter_watched
import nuvio.composeapp.generated.resources.library_sort_added_asc
import nuvio.composeapp.generated.resources.library_sort_added_desc
import nuvio.composeapp.generated.resources.library_sort_title_asc
import nuvio.composeapp.generated.resources.library_sort_title_desc
import nuvio.composeapp.generated.resources.library_sort_provider_order
import nuvio.composeapp.generated.resources.library_sort_released_asc
import nuvio.composeapp.generated.resources.library_sort_released_desc
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun LibrarySavedControls(
    layoutMode: LibraryLayoutMode,
    sourceMode: LibrarySourceMode,
    sortOption: LibrarySortOption,
    verticalProjection: LibraryVerticalProjection,
    watchedFilter: LibraryWatchedFilter,
    onSectionSelected: (String) -> Unit,
    onTypeSelected: (String?) -> Unit,
    onGenreSelected: (String?) -> Unit,
    onYearSelected: (String?) -> Unit,
    onWatchedFilterSelected: (LibraryWatchedFilter) -> Unit,
    onSortSelected: (LibrarySortOption) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sortOptions = availableLibrarySortOptions(sourceMode)
    val allTypesLabel = stringResource(Res.string.library_filter_all_types)
    val allLabel = stringResource(Res.string.library_type_all)
    // Beside a hinge each row has one pane: chips keep their natural width and wrap.
    val fillChips = !hasVerticalHinge()

    LibraryControlRows(modifier) {
        LibraryFilterRow(stretch = false) {
            if (layoutMode == LibraryLayoutMode.VERTICAL) {
                val selectedSection = verticalProjection.availableSections
                    .firstOrNull { section -> section.type == verticalProjection.selectedSectionKey }
                NuvioDropdownChip(
                    title = stringResource(Res.string.library_filter_list),
                    label = selectedSection?.let { section -> localizedLibrarySectionTitle(section.type, section.displayTitle) }.orEmpty(),
                    selectedKey = verticalProjection.selectedSectionKey,
                    options = verticalProjection.availableSections.map { section ->
                        NuvioDropdownOption(key = section.type, label = localizedLibrarySectionTitle(section.type, section.displayTitle))
                    },
                    enabled = verticalProjection.availableSections.size > 1,
                    onSelected = { option -> onSectionSelected(option.key) },
                )
            }

            if (layoutMode == LibraryLayoutMode.VERTICAL) {
                val typeOptions = buildList {
                    add(NuvioDropdownOption(key = "", label = "$allTypesLabel (${verticalProjection.allTypesCount})"))
                    addAll(
                        verticalProjection.availableTypes.map { type ->
                            NuvioDropdownOption(
                                key = type,
                                label = "${localizedMediaTypeLabel(type)} (${verticalProjection.typeCounts[type] ?: 0})",
                            )
                        },
                    )
                }
                NuvioDropdownChip(
                    title = stringResource(Res.string.library_filter_type),
                    label = verticalProjection.selectedType
                        ?.let(::localizedMediaTypeLabel)
                        ?: allTypesLabel,
                    selectedKey = verticalProjection.selectedType.orEmpty(),
                    options = typeOptions,
                    enabled = typeOptions.size > 1,
                    onSelected = { option -> onTypeSelected(option.key.ifBlank { null }) },
                )
            }

            NuvioDropdownChip(
                title = stringResource(Res.string.library_filter_sort),
                label = librarySortOptionLabel(sortOption),
                selectedKey = sortOption.name,
                options = sortOptions.map { option ->
                    NuvioDropdownOption(key = option.name, label = librarySortOptionLabel(option))
                },
                enabled = sortOptions.size > 1,
                onSelected = { option ->
                    LibrarySortOption.entries
                        .firstOrNull { it.name == option.key }
                        ?.let(onSortSelected)
                },
            )
        }

        if (layoutMode == LibraryLayoutMode.VERTICAL) {
            LibraryFilterRow(stretch = fillChips) {
                if (verticalProjection.availableGenres.isNotEmpty()) {
                    val genreTitle = stringResource(Res.string.library_filter_genre)
                    Box(propagateMinConstraints = true) {
                        NuvioDropdownChip(
                            title = genreTitle,
                            label = "$genreTitle: ${verticalProjection.selectedGenre ?: allLabel}",
                            selectedKey = verticalProjection.selectedGenre.orEmpty(),
                            options = libraryFacetOptions(allLabel, verticalProjection.availableGenres),
                            onSelected = { option -> onGenreSelected(option.key.ifBlank { null }) },
                            fillWidth = fillChips,
                        )
                    }
                }
                if (verticalProjection.availableYears.isNotEmpty()) {
                    val yearTitle = stringResource(Res.string.library_filter_year)
                    Box(propagateMinConstraints = true) {
                        NuvioDropdownChip(
                            title = yearTitle,
                            label = "$yearTitle: ${verticalProjection.selectedYear ?: allLabel}",
                            selectedKey = verticalProjection.selectedYear.orEmpty(),
                            options = libraryFacetOptions(allLabel, verticalProjection.availableYears),
                            onSelected = { option -> onYearSelected(option.key.ifBlank { null }) },
                            fillWidth = fillChips,
                        )
                    }
                }
                val watchedTitle = stringResource(Res.string.library_filter_watched)
                Box(propagateMinConstraints = true) {
                    NuvioDropdownChip(
                        title = watchedTitle,
                        label = "$watchedTitle: ${libraryWatchedFilterLabel(watchedFilter)}",
                        selectedKey = watchedFilter.name,
                        options = LibraryWatchedFilter.entries.map { filter ->
                            NuvioDropdownOption(key = filter.name, label = libraryWatchedFilterLabel(filter))
                        },
                        onSelected = { option ->
                            LibraryWatchedFilter.entries
                                .firstOrNull { it.name == option.key }
                                ?.let(onWatchedFilterSelected)
                        },
                        fillWidth = fillChips,
                    )
                }
            }
        }
    }
}

internal fun LazyListScope.libraryVerticalContent(
    projection: LibraryVerticalProjection,
    columns: Int,
    gridState: FoldGridState,
    watchedKeys: Set<String>,
    fullyWatchedSeriesKeys: Set<String>,
    posterPattern: String,
    onPosterClick: ((LibraryItem) -> Unit)?,
    onPosterLongClick: ((LibraryItem, LibrarySection) -> Unit)?,
) {
    items(
        items = projection.entries.chunked(columns),
        key = { rowEntries ->
            val firstEntry = rowEntries.first()
            "library-vertical:${firstEntry.item.type}:${firstEntry.item.id}"
        },
    ) { rowEntries ->
        val resolvedItems = remember(rowEntries, posterPattern) {
            rowEntries.map { entry ->
                entry.item.toMetaPreview().let {
                    if (posterPattern.isNotBlank()) it.withCustomPosterUrl(posterPattern) else it
                }
            }
        }
        CompositionLocalProvider(LocalLibraryMembershipLookup provides LibraryMembershipLookup.NONE) {
            PosterGridRow(
                items = resolvedItems,
                columns = columns,
                gridState = gridState,
                modifier = libraryContentTransitionModifier()
                    .padding(horizontal = 16.dp),
                watchedKeys = watchedKeys,
                fullyWatchedSeriesKeys = fullyWatchedSeriesKeys,
                onPosterClick = onPosterClick?.let { callback ->
                    { preview -> rowEntries.findEntry(preview)?.item?.let(callback) }
                },
                onPosterLongClick = onPosterLongClick?.let { callback ->
                    { preview ->
                        rowEntries.findEntry(preview)?.let { entry -> callback(entry.item, entry.section) }
                    }
                },
            )
        }
    }
}

internal fun LazyListScope.libraryVerticalSkeletonItems(columns: Int, gridState: FoldGridState) {
    items(
        count = 2,
        key = { index -> "library-vertical-skeleton:$index" },
    ) {
        PosterGridSkeletonRow(
            columns = columns,
            gridState = gridState,
            modifier = libraryContentTransitionModifier()
                .padding(horizontal = 16.dp),
        )
    }
}

internal fun LazyItemScope.libraryContentTransitionModifier(): Modifier =
    Modifier.animateItem(
        fadeInSpec = tween(durationMillis = 160),
        placementSpec = tween(durationMillis = 180),
        fadeOutSpec = tween(durationMillis = 90),
    )

@Composable
private fun librarySortOptionLabel(option: LibrarySortOption): String =
    when (option) {
        LibrarySortOption.DEFAULT -> stringResource(Res.string.library_sort_provider_order)
        LibrarySortOption.ADDED_DESC -> stringResource(Res.string.library_sort_added_desc)
        LibrarySortOption.ADDED_ASC -> stringResource(Res.string.library_sort_added_asc)
        LibrarySortOption.RELEASED_DESC -> stringResource(Res.string.library_sort_released_desc)
        LibrarySortOption.RELEASED_ASC -> stringResource(Res.string.library_sort_released_asc)
        LibrarySortOption.TITLE_ASC -> stringResource(Res.string.library_sort_title_asc)
        LibrarySortOption.TITLE_DESC -> stringResource(Res.string.library_sort_title_desc)
    }

private fun libraryFacetOptions(
    allLabel: String,
    options: List<LibraryFilterOption>,
): List<NuvioDropdownOption> =
    listOf(NuvioDropdownOption(key = "", label = allLabel)) +
        options.map { option -> NuvioDropdownOption(key = option.key, label = "${option.key} (${option.count})") }

private val LibraryChipGap = 8.dp

/** Between the two rows when they stack: wider than [LibraryChipGap] between wrapped lines, so they read as two rows. */
private val LibraryRowGap = 12.dp

/**
 * Lays out the Type/Sort row and, if present, the Genre/Year/Watched row. When a vertical hinge crosses the controls,
 * the first row ends [PosterGridHingeGap] before it and the second starts as far after it, top-aligned, like the
 * grid's panes below. Otherwise the rows stack [LibraryRowGap] apart.
 */
@Composable
private fun LibraryControlRows(modifier: Modifier, rows: @Composable () -> Unit) {
    val hinge = rememberHingeSpan()
    Layout(rows, modifier.then(hinge.modifier)) { measurables, constraints ->
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val span = if (constraints.hasBoundedWidth) with(hinge) { verticalIn(width) } else null
        if (span == null) {
            val placeables = measurables.map { it.measure(loose) }
            val gap = LibraryRowGap.roundToPx()
            val height = placeables.sumOf { it.height } + gap * (placeables.size - 1).coerceAtLeast(0)
            return@Layout layout(placeables.maxOfOrNull { it.width } ?: 0, height) {
                var y = 0
                placeables.forEach { row ->
                    row.placeRelative(0, y)
                    y += row.height + gap
                }
            }
        }
        // Distances from the start edge, so placeRelative mirrors them in RTL.
        val ltr = layoutDirection == LayoutDirection.Ltr
        val clearance = PosterGridHingeGap.roundToPx()
        val firstEnd = (if (ltr) span.first else width - span.end) - clearance
        val secondStart = (if (ltr) span.end else width - span.first) + clearance
        val first = measurables[0].measure(loose.copy(maxWidth = firstEnd.coerceAtLeast(0)))
        val second = measurables.getOrNull(1)?.measure(loose.copy(maxWidth = (width - secondStart).coerceAtLeast(0)))
        layout(width, maxOf(first.height, second?.height ?: 0)) {
            first.placeRelative(0, 0)
            second?.placeRelative(secondStart, 0)
        }
    }
}

/**
 * Chips at natural width, [LibraryChipGap] apart. With [stretch], chips that fit on one line fill it. Chips that don't
 * fit wrap onto a second line, and only if that line overflows too does it scroll, with [fadeScrollEnd].
 */
@Composable
private fun LibraryFilterRow(
    stretch: Boolean,
    content: @Composable () -> Unit,
) {
    val scrollState = rememberScrollState()
    SubcomposeLayout { constraints ->
        val width = constraints.maxWidth
        val gap = LibraryChipGap.roundToPx()
        val chips = subcompose(LibraryChipLine.First, content)
        val widths = chips.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        val wrapAt = libraryChipsOnFirstLine(widths, gap, width)
        val restWidths = widths.drop(wrapAt)
        val firstWidths = when {
            stretch && restWidths.isEmpty() -> stretchedWidths(widths, gap, width)
            else -> widths.take(wrapAt).map { minOf(it, width) } // a lone chip wider than the row ellipsizes
        }
        val lines = buildList {
            add(chips.take(wrapAt).measureAt(firstWidths))
            when {
                restWidths.isEmpty() -> Unit
                restWidths.sum() + gap * (restWidths.size - 1) <= width -> add(chips.drop(wrapAt).measureAt(restWidths))
                // Composes the chips again and places only the second line's; unplaced chips stay out of accessibility.
                // When a new label stops the line overflowing, this slot is disposed, and a chip sheet open in it
                // closes without its exit animation.
                else -> add(
                    subcompose(LibraryChipLine.ScrollingSecond) {
                        Layout(content, Modifier.fadeScrollEnd(scrollState).horizontalScroll(scrollState)) { all, _ ->
                            placeChipLines(listOf(all.drop(wrapAt).measureAt(restWidths)), gap)
                        }
                    }.map { it.measure(Constraints(maxWidth = width)) },
                )
            }
        }
        placeChipLines(lines, gap)
    }
}

private enum class LibraryChipLine { First, ScrollingSecond }

/** How many chips of [widths] px, [gap] px apart, fit on a first line of [width] px; always at least one. */
internal fun libraryChipsOnFirstLine(widths: List<Int>, gap: Int, width: Int): Int {
    var end = 0
    widths.forEachIndexed { index, chip ->
        end += if (index == 0) chip else gap + chip
        if (index > 0 && end > width) return index
    }
    return widths.size
}

/** Grows chips of [widths] to fill [width]: equal shares when each fits one, otherwise each gains the same extra. */
private fun stretchedWidths(widths: List<Int>, gap: Int, width: Int): List<Int> {
    val count = widths.size
    val free = width - gap * (count - 1)
    val equalShare = free / count
    return if (widths.all { it <= equalShare }) {
        List(count) { index -> if (index == count - 1) free - equalShare * (count - 1) else equalShare }
    } else {
        val slack = free - widths.sum()
        val extra = slack / count
        widths.mapIndexed { index, chip -> chip + extra + if (index == count - 1) slack - extra * count else 0 }
    }
}

private fun List<Measurable>.measureAt(widths: List<Int>): List<Placeable> =
    zip(widths) { chip, width -> chip.measure(Constraints.fixedWidth(width)) }

/** Lays [lines] out top to bottom and each line start to end, [gap] apart. */
private fun MeasureScope.placeChipLines(lines: List<List<Placeable>>, gap: Int): MeasureResult {
    val heights = lines.map { line -> line.maxOfOrNull { it.height } ?: 0 }
    val lineWidth = lines.maxOfOrNull { line -> line.sumOf { it.width } + gap * (line.size - 1).coerceAtLeast(0) } ?: 0
    return layout(lineWidth, heights.sum() + gap * (lines.size - 1).coerceAtLeast(0)) {
        var y = 0
        lines.forEachIndexed { index, line ->
            var x = 0
            line.forEach { chip ->
                chip.placeRelative(x, y + (heights[index] - chip.height) / 2)
                x += chip.width + gap
            }
            y += heights[index] + gap
        }
    }
}

@Composable
private fun libraryWatchedFilterLabel(filter: LibraryWatchedFilter): String =
    when (filter) {
        LibraryWatchedFilter.ALL -> stringResource(Res.string.library_watched_filter_all)
        LibraryWatchedFilter.WATCHED -> stringResource(Res.string.library_watched_filter_watched)
        LibraryWatchedFilter.UNWATCHED -> stringResource(Res.string.library_watched_filter_unwatched)
    }

private fun List<LibraryVerticalEntry>.findEntry(preview: MetaPreview): LibraryVerticalEntry? =
    firstOrNull { entry -> entry.item.id == preview.id && entry.item.type == preview.type }
