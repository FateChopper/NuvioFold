package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.nuvio.app.features.settings.SettingsSwitchRow
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.fold_playback_rewind_subtitles
import nuvio.composeapp.generated.resources.fold_playback_rewind_subtitles_description
import org.jetbrains.compose.resources.stringResource

/*
 * "Subtitles when I rewind" (r017 E2). Ported in spirit from albertovinaroz/NuvioPro
 * `features/player/PlayerScreenRuntimeAutoSubtitles.kt` (GPL-3.0): when subtitles are off and the user jumps back,
 * an embedded track comes on until playback passes the point the rewind started from, then goes off again.
 *
 * Where Fold differs from P:
 * - P hooks every seek call site; Fold detects the jump from the playback snapshot, so every rewind path counts
 *   (gesture, buttons, scrub, chapter) with one hook and no upstream call-site edits.
 * - Only jumps of 5–120 s count; P takes any rewind. A jump to (near) 0 is a restart, not a missed line.
 * - A source or episode change ends the window and turns the track off; P leaves that to its watermark.
 * - A Watch Party never triggers it. Mute is not a trigger in this round (P has one).
 * - Like P: embedded tracks only (never an addon fetch), the preferred language first, never persisted, a manual
 *   choice during the window is kept, and a later rewind in the window only moves the origin later.
 */

/** The smallest and largest backward jump, in ms, that counts as a rewind. */
internal val FoldRewindRange = 5_000L..120_000L

/** Positions below this, in ms, count as "the start": a jump there is a restart and never triggers. */
internal const val FoldRewindStartMs = 1_000L

/** What the player tells the rewind machine at one snapshot. */
internal data class FoldRewindInput(
    val positionMs: Long,
    /** Changes with the source or the episode. */
    val sourceKey: Any?,
    val selectedSubtitleIndex: Int,
    /** An addon/external subtitle is on (its id, or `useCustomSubtitles`). */
    val addonSubtitleActive: Boolean,
    val inWatchParty: Boolean,
)

/** What the player should do now. */
internal sealed interface FoldRewindAction {
    data object None : FoldRewindAction
    data class TurnOn(val trackIndex: Int) : FoldRewindAction
    data object TurnOff : FoldRewindAction
}

/**
 * The pure state machine. [enabled] and [pickTrack] are read only when a rewind is seen; [manualChoiceSaved] only when
 * a window reaches its origin (it says whether the user saved a subtitle choice during the window).
 */
internal class FoldRewindSubtitlesMachine(
    private val enabled: () -> Boolean,
    private val pickTrack: () -> Int?,
    private val manualChoiceSaved: () -> Boolean = { false },
) {
    private class Window(var originMs: Long, val trackIndex: Int)

    private var window: Window? = null
    private var lastPositionMs: Long? = null
    private var lastSourceKey: Any? = null

    /** True while a track this machine turned on is showing. */
    val windowOpen: Boolean get() = window != null

    fun onSnapshot(input: FoldRewindInput): FoldRewindAction {
        val previous = lastPositionMs
        if (input.sourceKey != lastSourceKey) {
            lastSourceKey = input.sourceKey
            lastPositionMs = input.positionMs
            return if (window != null) {
                window = null
                FoldRewindAction.TurnOff
            } else {
                FoldRewindAction.None
            }
        }
        lastPositionMs = input.positionMs
        val open = window
        if (open != null) {
            if (input.selectedSubtitleIndex != open.trackIndex || input.addonSubtitleActive) {
                window = null // the user chose for themselves: keep their choice
                return FoldRewindAction.None
            }
            if (previous != null && isRewind(previous, input.positionMs)) {
                open.originMs = maxOf(open.originMs, previous)
                return FoldRewindAction.None
            }
            if (input.positionMs >= open.originMs) {
                window = null
                return if (manualChoiceSaved()) FoldRewindAction.None else FoldRewindAction.TurnOff
            }
            return FoldRewindAction.None
        }
        if (previous == null || !isRewind(previous, input.positionMs)) return FoldRewindAction.None
        if (input.inWatchParty || input.selectedSubtitleIndex >= 0 || input.addonSubtitleActive) return FoldRewindAction.None
        if (!enabled()) return FoldRewindAction.None
        val track = pickTrack() ?: return FoldRewindAction.None
        window = Window(originMs = previous, trackIndex = track)
        return FoldRewindAction.TurnOn(track)
    }

    private fun isRewind(fromMs: Long, toMs: Long): Boolean = toMs >= FoldRewindStartMs && (fromMs - toMs) in FoldRewindRange
}

/** The preferred-language embedded text track, else the first; null with none (no addon fetch). */
internal fun pickFoldRewindTrack(tracks: List<SubtitleTrack>, languageTargets: List<String>): Int? {
    if (tracks.isEmpty()) return null
    languageTargets.forEach { target ->
        tracks.firstOrNull { SubtitleLanguageMatching.matchesLanguageCode(it.language, target) }?.let { return it.index }
    }
    return tracks.first().index
}

/** The player as the rewind effect sees it: a seam so the runtime test can use a fake. */
internal interface FoldRewindPlayer {
    val input: FoldRewindInput
    val embeddedTracks: List<SubtitleTrack>
    val languageTargets: List<String>
    /** The saved subtitle preference for this title, compared across a window; never written here. */
    fun savedTrackPreference(): Any?
    /** Shows embedded track [index], or none with -1. Not a user choice: never persisted, never flagged explicit. */
    fun showEmbeddedTrack(index: Int)
}

/** Runs the machine on every snapshot of [player], reading the per-profile setting live from [enabled]. */
@Composable
internal fun BindFoldRewindSubtitles(player: FoldRewindPlayer, enabled: () -> Boolean) {
    LaunchedEffect(player) {
        var savedAtStart: Any? = null
        val machine = FoldRewindSubtitlesMachine(
            enabled = enabled,
            pickTrack = {
                pickFoldRewindTrack(player.embeddedTracks, player.languageTargets)?.also { savedAtStart = player.savedTrackPreference() }
            },
            manualChoiceSaved = { player.savedTrackPreference() != savedAtStart },
        )
        snapshotFlow { player.input }.collect { input ->
            when (val action = machine.onSnapshot(input)) {
                is FoldRewindAction.TurnOn -> player.showEmbeddedTrack(action.trackIndex)
                FoldRewindAction.TurnOff -> player.showEmbeddedTrack(-1)
                FoldRewindAction.None -> Unit
            }
        }
    }
}

private class RuntimeRewindPlayer(private val runtime: PlayerScreenRuntime) : FoldRewindPlayer {
    override val input: FoldRewindInput
        get() = FoldRewindInput(
            positionMs = runtime.playbackSnapshot.positionMs,
            sourceKey = runtime.activePlaybackKey to runtime.activeSourceUrl,
            selectedSubtitleIndex = runtime.selectedSubtitleIndex,
            addonSubtitleActive = runtime.selectedAddonSubtitleId != null || runtime.useCustomSubtitles ||
                runtime.serverSubtitleTracks.isNotEmpty(),
            inWatchParty = runtime.isPartySynced,
        )

    override val embeddedTracks: List<SubtitleTrack> get() = runtime.subtitleTracks

    override val languageTargets: List<String>
        get() = resolvePreferredSubtitleLanguageTargets(
            preferredSubtitleLanguage = runtime.playerSettingsUiState.preferredSubtitleLanguage,
            secondaryPreferredSubtitleLanguage = runtime.playerSettingsUiState.secondaryPreferredSubtitleLanguage,
            deviceLanguages = DeviceLanguagePreferences.preferredLanguageCodes(),
        )

    /** Subtitle fields only: an audio choice in the window is not a manual subtitle choice. */
    override fun savedTrackPreference(): Any? =
        runtime.parentMetaId.takeIf { it.isNotBlank() }?.let(PlayerTrackPreferenceStorage::load)
            ?.let { listOf(it.subtitleType, it.subtitleLanguage, it.subtitleName, it.subtitleTrackId) }

    override fun showEmbeddedTrack(index: Int) {
        runtime.playerController?.selectSubtitleTrack(index)
        runtime.selectedSubtitleIndex = index
    }
}

/** The player's hook (PlayerScreenRuntimeEffects grant): subtitles on rewind for this runtime. */
@Composable
internal fun PlayerScreenRuntime.BindFoldRewindSubtitles() {
    val player = remember(this) { RuntimeRewindPlayer(this) }
    BindFoldRewindSubtitles(player, enabled = FoldPlaybackMemory.Default::rewindSubtitles)
}

/** Settings → Playback → Subtitles: "Subtitles when I rewind", per profile, default off. */
@Composable
internal fun FoldRewindSubtitlesRow(isTablet: Boolean) {
    var checked by remember { mutableStateOf(FoldPlaybackMemory.Default.rewindSubtitles()) }
    SettingsSwitchRow(
        title = stringResource(Res.string.fold_playback_rewind_subtitles),
        description = stringResource(Res.string.fold_playback_rewind_subtitles_description),
        checked = checked,
        isTablet = isTablet,
        onCheckedChange = { enabled ->
            FoldPlaybackMemory.Default.setRewindSubtitles(enabled)
            checked = enabled
        },
    )
}
