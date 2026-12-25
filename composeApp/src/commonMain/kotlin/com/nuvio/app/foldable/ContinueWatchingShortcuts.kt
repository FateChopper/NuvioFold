package com.nuvio.app.foldable

import com.nuvio.app.core.deeplink.buildMetaDeepLinkUrl
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watchprogress.ContinueWatchingItem

/** A launcher shortcut to one title's details. */
internal data class TitleShortcut(val id: String, val label: String, val deepLink: String)

/**
 * The launcher's shortcuts to the active profile's Continue Watching (N11): the first [Limit] titles of the row, each
 * opening the title's details. They follow the row (none while it is hidden), and go at a profile switch and at
 * sign-out.
 */
internal object ContinueWatchingShortcuts {
    const val Limit = 3

    /** Publishes [profileId]'s row, unless that profile is no longer active. Titles without a name are left out. */
    fun update(profileId: Int, items: List<ContinueWatchingItem>) {
        if (profileId != ProfileRepository.activeProfileId) return
        val titles = items.filter { it.parentMetaId.isNotBlank() && it.title.isNotBlank() }.distinctBy { it.parentMetaId }
        LauncherShortcuts.publish(
            titles.take(Limit).map { item ->
                TitleShortcut(
                    id = "cw:${item.parentMetaType}:${item.parentMetaId}",
                    label = item.title,
                    deepLink = buildMetaDeepLinkUrl(item.parentMetaType, item.parentMetaId),
                )
            },
        )
    }

    fun clear() = LauncherShortcuts.publish(emptyList())
}

/** The app's dynamic launcher shortcuts. */
internal expect object LauncherShortcuts {
    /** Replaces the shortcuts with [shortcuts], in order, unless they already show them; none removes them all. */
    fun publish(shortcuts: List<TitleShortcut>)
}
