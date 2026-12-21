# SPDX-License-Identifier: GPL-3.0-only
"""Adapt discovery and recent searches to the usable width of the Fold window."""
from pathlib import Path
import sys


def replace_once(text, old, new):
    if text.count(old) != 1:
        raise ValueError(f"Expected one discovery anchor: {old[:64]}")
    return text.replace(old, new)


def search_screen(text):
    text = replace_once(text, 'import androidx.compose.ui.focus.FocusRequester', '''import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics''')
    text = replace_once(text, '        val discoverColumns = foldPosterGridColumns(maxWidth)', '''        val discoverColumns = foldPosterGridColumns(maxWidth)
        val focusManager = LocalFocusManager.current
        // Reserve room for the separate 48 dp remove target in each cell.
        val pairHistory = maxWidth >= 640.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)''')
    text = replace_once(text, '                        onSearchPress = { recentQuery -> query = recentQuery },', '''                        pairHistory = pairHistory,
                        onSearchPress = { recentQuery ->
                            query = recentQuery
                            focusManager.clearFocus()
                        },''')
    text = replace_once(text, 'private fun SearchRecentSection(\n', 'private fun SearchRecentSection(\n    pairHistory: Boolean,\n')
    text = replace_once(text, '            text = stringResource(Res.string.compose_search_recent_searches),', '''            text = stringResource(Res.string.compose_search_recent_searches),
            modifier = Modifier.semantics { heading() },''')
    text = replace_once(text, '''        recentSearches.forEach { recentQuery ->
            SearchRecentRow(
                query = recentQuery,
                onSearchPress = { onSearchPress(recentQuery) },
                onRemovePress = { onRemoveSearch(recentQuery) },
            )
        }''', '''        val columns = if (pairHistory && recentSearches.size > 1) 2 else 1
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
        }''')
    return replace_once(text, 'contentDescription = stringResource(Res.string.compose_search_remove_recent_search),',
                        'contentDescription = stringResource(Res.string.compose_search_remove_recent_search) + ", " + query,')


def catalog_screen(text):
    text = replace_once(text, 'import androidx.compose.foundation.layout.PaddingValues', '''import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics''')
    text = replace_once(text, '''    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp)
            .padding(top = 52.dp, bottom = 12.dp),
    )''', '''    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    )''')
    return replace_once(text, '''        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.displaySmall,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }''', '''        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }''')


def apply(root):
    features = Path(root) / "composeApp/src/commonMain/kotlin/com/nuvio/app/features"
    search = features / "search/SearchScreen.kt"
    catalog = features / "catalog/CatalogScreen.kt"
    updated = [(search, search_screen(search.read_text())), (catalog, catalog_screen(catalog.read_text()))]
    for path, content in updated:
        path.write_text(content)


if __name__ == "__main__":
    apply(sys.argv[1])
