package com.nuvio.app.foldable

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/** Where the user is on one Settings page: how far it is scrolled and what is typed in its search. */
@Stable
internal class SettingsPlace(item: Int = 0, offset: Int = 0, query: String = "", searchVisible: Boolean = false) {
    val list = LazyListState(item, offset)
    var query by mutableStateOf(query)
    var searchVisible by mutableStateOf(searchVisible)
}

/** The [SettingsPlace] of every page visited, shared by the one-column and the two-pane Settings so folding keeps it. */
@Stable
internal class SettingsPlaces(private val places: MutableMap<String, SettingsPlace> = mutableMapOf()) {
    fun of(page: String): SettingsPlace = places.getOrPut(page, ::SettingsPlace)

    companion object {
        private const val Fields = 5
        val Saver = listSaver<SettingsPlaces, Any>(
            save = { all ->
                all.places.flatMap { (page, place) ->
                    listOf(page, place.list.firstVisibleItemIndex, place.list.firstVisibleItemScrollOffset, place.query, place.searchVisible)
                }
            },
            restore = { saved ->
                SettingsPlaces(
                    saved.chunked(Fields).associateTo(mutableMapOf()) { (page, item, offset, query, searchVisible) ->
                        page as String to SettingsPlace(item as Int, offset as Int, query as String, searchVisible as Boolean)
                    },
                )
            },
        )
    }
}

@Composable
internal fun rememberSettingsPlaces(): SettingsPlaces = rememberSaveable(saver = SettingsPlaces.Saver) { SettingsPlaces() }
