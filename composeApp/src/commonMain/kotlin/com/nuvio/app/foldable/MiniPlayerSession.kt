package com.nuvio.app.foldable

import com.nuvio.app.features.player.PlayerLaunch
import com.nuvio.app.features.player.PlayerLaunchStore
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.navigation.PlayerRoute
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update

/** What the mini player shows after the user backs out of the player. Part 1: a paused resume card, no live video. */
internal data class MiniPlayerItem(
    val launch: PlayerLaunch,   // the launch that was playing
    val positionMs: Long,       // where to resume
    val durationMs: Long?,      // null when unknown (the progress bar hides)
)

internal object MiniPlayerSession {
    private val mutableItem = MutableStateFlow<MiniPlayerItem?>(null)
    val item: StateFlow<MiniPlayerItem?> = mutableItem.asStateFlow()

    fun show(item: MiniPlayerItem) {
        mutableItem.value = item
    }

    /** The launch whose player the user backed out of, until that player is disposed. */
    private var userBackedLaunchId: Long? = null

    /** Called on the user's back only (not a launch failure): the player's exit may then show a card. */
    fun markUserBack(launchId: Long) {
        userBackedLaunchId = launchId
    }

    /**
     * Called when the player for [launchId] is disposed, after it wrote its live launch (episode or source switched in
     * place) to `PlayerLaunchStore`. Shows the card for that live launch, and only after [markUserBack].
     */
    fun onPlayerExit(launchId: Long, progressFor: (PlayerLaunch) -> WatchProgressEntry?) {
        if (userBackedLaunchId != launchId) return
        userBackedLaunchId = null
        val live = PlayerLaunchStore.get(launchId) ?: return
        miniPlayerItemOnExit(live, progressFor(live))?.let(::show)
    }

    /** Clears the card, and any pending one from a back that is still closing the player. */
    fun dismiss() {
        mutableItem.value = null
        userBackedLaunchId = null
    }

    /** Dismisses the card, and any pending user back, when its `launch.profileId` differs from [activeProfileId]. No-op when empty or equal. */
    fun onActiveProfile(activeProfileId: Int) {
        mutableItem.update { item -> item?.takeIf { it.launch.profileId == activeProfileId } }
        val backedLaunch = userBackedLaunchId?.let(PlayerLaunchStore::get)
        if (backedLaunch != null && backedLaunch.profileId != activeProfileId) userBackedLaunchId = null
    }

    private var accountRecorded = false
    private var lastAccountId: String? = null

    /**
     * Dismisses the card and any pending user back when [accountId] differs from the last value passed (null = signed out).
     * The first call only records it.
     */
    fun onAccount(accountId: String?) {
        if (accountRecorded && accountId != lastAccountId) dismiss()
        accountRecorded = true
        lastAccountId = accountId
    }

    /** Test seam: forgets the recorded account, so the next [onAccount] is a first call again. */
    internal fun forgetAccount() {
        accountRecorded = false
        lastAccountId = null
    }

    /** Puts `launch.copy(initialPositionMs = positionMs)` into `PlayerLaunchStore`, clears [item] and returns the route to open. Null when empty. */
    fun restore(): PlayerRoute? {
        val current = mutableItem.getAndUpdate { null } ?: return null
        val launchId = PlayerLaunchStore.put(current.launch.copy(initialPositionMs = current.positionMs))
        return PlayerRoute(launchId = launchId, title = current.launch.title)
    }
}

/** Below this the player was barely started, so there is nothing worth resuming. */
private const val MiniPlayerMinPositionMs = 10_000L

/** At or past this fraction of a known duration the playback counts as finished. */
private const val MiniPlayerFinishedFraction = 0.95

/** The item to show when the player is left at [progress] (falls back to `launch.initialPositionMs`). Null when completed, below 10 s or at ≥ 95 % of a known duration. */
internal fun miniPlayerItemOnExit(launch: PlayerLaunch, progress: WatchProgressEntry?): MiniPlayerItem? {
    val positionMs = progress?.lastPositionMs ?: launch.initialPositionMs
    val durationMs = progress?.durationMs?.takeIf { it > 0L }
    if (progress?.isCompleted == true) return null
    if (positionMs < MiniPlayerMinPositionMs) return null
    if (durationMs != null && positionMs >= durationMs * MiniPlayerFinishedFraction) return null
    return MiniPlayerItem(launch = launch, positionMs = positionMs, durationMs = durationMs)
}
