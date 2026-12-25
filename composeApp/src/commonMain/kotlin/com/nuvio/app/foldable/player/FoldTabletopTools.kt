package com.nuvio.app.foldable.player

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material.icons.rounded.VerticalAlignBottom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.nuvio.app.FoldOptions
import com.nuvio.app.features.player.FoldMoments
import com.nuvio.app.features.player.FoldMomentsStore
import com.nuvio.app.features.player.PlayerChapter
import com.nuvio.app.features.player.PlayerChapters
import com.nuvio.app.features.player.PlayerControlAction
import com.nuvio.app.features.player.formatPlaybackTime
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs

/** The moments saved under [key], which survive a layout change and the next visit, and whether the tools bar shows them. */
@Stable
internal class FoldMomentsState(private val key: String?) {
    var moments by mutableStateOf(FoldMoments(FoldMomentsStore.Default.marks(key)))
        private set
    var open by mutableStateOf(false)
        private set
    var editing by mutableStateOf(false)
        private set

    fun show(shown: Boolean) {
        open = shown
        editing = false
    }

    fun edit(edited: Boolean) {
        editing = edited
    }

    fun keep(next: FoldMoments) {
        moments = next
        FoldMomentsStore.Default.setMarks(key, next.marks)
        if (next.marks.isEmpty()) editing = false
    }

    /** Where a jump to [to] lands; "Return" then goes back to [from]. */
    fun jump(from: Long, to: Long, durationMs: Long): Long {
        moments = moments.copy(previous = from)
        return moments.target(to, 0L, durationMs)
    }
}

/** The chapter starts a jump goes to from where playback is; [restarts] when the earlier one is the chapter playing. */
internal data class FoldChapterJumps(val back: Long?, val restarts: Boolean, val next: Long?)

internal fun foldChapterJumps(chapters: List<PlayerChapter>, position: Long, duration: Long): FoldChapterJumps {
    val current = PlayerChapters.indexAt(chapters, position)
    val start = chapters.getOrNull(current)?.startMs
    // At a chapter boundary, step back instead of seeking to the same frame.
    val restarts = start != null && position - start >= 3000L
    return FoldChapterJumps(
        back = chapters.getOrNull(if (restarts) current else current - 1)?.startMs?.takeIf { it in 0L..<position },
        restarts = restarts,
        next = chapters.getOrNull(current + 1)?.startMs?.takeIf { it > position && it < duration },
    )
}

/** Moments first, then the player's own [actions] and what only the tabletop has. */
@Composable
internal fun foldTabletopTools(
    clock: FoldPlayerClock,
    state: FoldMomentsState,
    canJump: Boolean,
    chapters: List<PlayerChapter>,
    actions: List<PlayerControlAction>,
    sleepTimerLabel: String?,
    onSleepTimerClick: (() -> Unit)?,
    interact: (() -> Unit) -> () -> Unit,
    jump: (Long) -> Unit,
): List<FoldTool> = buildList {
    if (canJump) {
        val saved = state.moments.marks.size
        add(
            FoldTool(
                stringResource(Res.string.fold_moments), stringResource(Res.string.fold_moments_open), rememberVectorPainter(Icons.Rounded.Bolt),
                detail = if (saved > 0) "$saved/${FoldMoments.Max}" else null,
                lit = true,
                onClick = interact { state.show(true) },
            ),
        )
    }
    actions.forEach { action ->
        val painter = action.painter ?: action.icon?.let { rememberVectorPainter(it) }
        add(
            FoldTool(
                action.label, action.description, painter, tint = action.tint,
                onLongClick = action.onLongClick?.let(interact), onClick = interact(action.onClick),
            ),
        )
    }
    if (onSleepTimerClick != null) {
        val name = stringResource(Res.string.fold_sleep_timer)
        add(FoldTool(sleepTimerLabel ?: name, name, rememberVectorPainter(Icons.Rounded.Bedtime), onClick = interact(onSleepTimerClick)))
    }
    if (canJump && chapters.isNotEmpty()) {
        val jumps by remember(clock, chapters) { derivedStateOf { foldChapterJumps(chapters, clock.positionMs(), clock.durationMs) } }
        jumps.back?.let { back ->
            add(
                FoldTool(
                    stringResource(if (jumps.restarts) Res.string.fold_chapter_restart else Res.string.fold_chapter_previous),
                    stringResource(if (jumps.restarts) Res.string.fold_chapter_restart_description else Res.string.fold_chapter_previous_description),
                    rememberVectorPainter(Icons.Rounded.FastRewind),
                    detail = formatPlaybackTime(back),
                    onClick = { jump(back) },
                ),
            )
        }
        jumps.next?.let { next ->
            add(
                FoldTool(
                    stringResource(Res.string.fold_chapter_next), stringResource(Res.string.fold_chapter_next_description),
                    rememberVectorPainter(Icons.Rounded.FastForward), detail = formatPlaybackTime(next), onClick = { jump(next) },
                ),
            )
        }
    }
    if (FoldOptions.available) addAll(captionTools(interact))
}

/** Where the subtitles go in tabletop, and how they look below the hinge. */
@Composable
private fun captionTools(interact: (() -> Unit) -> () -> Unit): List<FoldTool> = buildList {
    val below = FoldOptions.subtitles
    add(
        FoldTool(
            stringResource(Res.string.fold_captions_place), stringResource(Res.string.fold_captions_place_description),
            rememberVectorPainter(Icons.Rounded.Subtitles),
            detail = stringResource(if (below) Res.string.fold_captions_below else Res.string.fold_captions_on_video),
            checked = below,
            onClick = interact { FoldOptions.change("subtitles", !below) },
        ),
    )
    if (!below) return@buildList
    val large = FoldOptions.largeCaptions
    val low = FoldOptions.lowCaptions
    add(
        FoldTool(
            stringResource(Res.string.fold_captions_size), stringResource(Res.string.fold_captions_size_description),
            rememberVectorPainter(Icons.Rounded.FormatSize),
            detail = stringResource(if (large) Res.string.fold_captions_large else Res.string.fold_captions_standard),
            checked = large,
            onClick = interact { FoldOptions.change("largeCaptions", !large) },
        ),
    )
    add(
        FoldTool(
            stringResource(Res.string.fold_captions_position), stringResource(Res.string.fold_captions_position_description),
            rememberVectorPainter(Icons.Rounded.VerticalAlignBottom),
            detail = stringResource(if (low) Res.string.fold_captions_lower else Res.string.fold_captions_center),
            checked = low,
            onClick = interact { FoldOptions.change("lowCaptions", !low) },
        ),
    )
}

/** The saved moments in place of the tools: play one, save this one, or take one out while editing. */
@Composable
internal fun foldMomentTools(
    clock: FoldPlayerClock,
    state: FoldMomentsState,
    interact: (() -> Unit) -> () -> Unit,
    jump: (Long) -> Unit,
): List<FoldTool> = buildList {
    val moments = state.moments
    val editing = state.editing
    @Composable
    fun tool(icon: ImageVector, label: String, description: String, detail: String? = null, enabled: Boolean = true, lit: Boolean = false, onClick: () -> Unit) {
        add(FoldTool(label, description, rememberVectorPainter(icon), detail, lit, enabled = enabled, onClick = onClick))
    }
    fun step(deltaMs: Long): () -> Unit = { jump(moments.target(clock.positionMs(), deltaMs, clock.durationMs)) }

    tool(
        Icons.AutoMirrored.Rounded.ArrowBack, stringResource(Res.string.fold_moments_back), stringResource(Res.string.fold_moments_back_description),
        lit = true, onClick = interact { state.show(false) },
    )
    if (!editing) {
        val full = moments.marks.size >= FoldMoments.Max
        val near by remember(clock, moments) { derivedStateOf { moments.marks.any { abs(it - clock.positionMs()) < 1000L } } }
        tool(
            Icons.Rounded.BookmarkAdd,
            stringResource(if (full) Res.string.fold_moments_full else if (near) Res.string.fold_moment_saved else Res.string.fold_moment_save),
            stringResource(
                if (full) Res.string.fold_moments_full_description
                else if (near) Res.string.fold_moment_saved_description
                else Res.string.fold_moment_save_description,
            ),
            enabled = !full && !near,
            onClick = interact { state.keep(moments.save(clock.positionMs(), clock.durationMs)) },
        )
    }
    moments.marks.forEachIndexed { index, mark ->
        val time = formatPlaybackTime(mark)
        if (editing) {
            tool(
                Icons.Rounded.Close, stringResource(Res.string.fold_moment_remove), stringResource(Res.string.fold_moment_remove_description, time),
                detail = time, onClick = interact { state.keep(moments.remove(mark)) },
            )
        } else {
            tool(
                Icons.Rounded.PlayArrow, stringResource(Res.string.fold_moment_scene, index + 1), stringResource(Res.string.fold_moment_play, time),
                detail = time,
            ) { jump(mark) }
        }
    }
    if (!editing) {
        moments.previous?.let { previous ->
            tool(
                Icons.Rounded.Undo, stringResource(Res.string.fold_moment_return), stringResource(Res.string.fold_moment_return_description),
                detail = formatPlaybackTime(previous),
            ) { jump(previous) }
        }
        tool(
            Icons.Rounded.Replay5, stringResource(Res.string.fold_moment_replay), stringResource(Res.string.fold_moment_replay_description),
            detail = stringResource(Res.string.fold_moment_seconds, 5), onClick = step(-5_000L),
        )
        tool(
            Icons.Rounded.Forward30, stringResource(Res.string.fold_moment_skip), stringResource(Res.string.fold_moment_skip_description),
            detail = stringResource(Res.string.fold_moment_seconds, 30), onClick = step(30_000L),
        )
    }
    if (moments.marks.isNotEmpty()) {
        tool(
            if (editing) Icons.Rounded.Check else Icons.Rounded.Edit,
            stringResource(if (editing) Res.string.fold_moments_done else Res.string.fold_moments_edit),
            stringResource(if (editing) Res.string.fold_moments_done_description else Res.string.fold_moments_edit_description),
            onClick = interact { state.edit(!editing) },
        )
    }
}
