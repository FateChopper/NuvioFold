package com.nuvio.app.features.details.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.buildPlaybackVideoId
import com.nuvio.app.features.watching.application.WatchingState
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.fold_details_episode_number
import nuvio.composeapp.generated.resources.fold_details_jump_go
import nuvio.composeapp.generated.resources.fold_details_jump_to_episode
import nuvio.composeapp.generated.resources.fold_details_unwatched_first
import org.jetbrains.compose.resources.stringResource

internal enum class EpisodeOrder { Default, UnwatchedFirst }

/** A request to scroll to and focus [episode]. Compared by identity, so asking twice for one episode scrolls twice. */
internal class EpisodeJump(val episode: MetaVideo)

/** This season's episodes in [order]; unwatched-first keeps the original order within each group. */
internal fun List<MetaVideo>.inOrder(order: EpisodeOrder, isWatched: (MetaVideo) -> Boolean): List<MetaVideo> =
    when (order) {
        EpisodeOrder.Default -> this
        EpisodeOrder.UnwatchedFirst -> sortedBy(isWatched)
    }

/** The episode whose number is [input], if any. */
internal fun List<MetaVideo>.numbered(input: String): MetaVideo? {
    val number = input.trim().toIntOrNull() ?: return null
    return firstOrNull { it.episode == number }
}

internal fun MetaVideo.isWatched(
    metaType: String,
    metaId: String,
    progressByVideoId: Map<String, WatchProgressEntry>,
    watchedKeys: Set<String>,
): Boolean {
    val videoId = buildPlaybackVideoId(
        parentMetaId = metaId,
        seasonNumber = season,
        episodeNumber = episode,
        fallbackVideoId = id,
    )
    return progressByVideoId[videoId]?.isEffectivelyCompleted == true ||
        WatchingState.isEpisodeWatched(watchedKeys = watchedKeys, metaType = metaType, metaId = metaId, episode = this)
}

/** Above a season's episodes: an unwatched-first toggle, and a jump-to-number field behind a search button. */
@Composable
internal fun EpisodeNavigatorBar(
    order: EpisodeOrder,
    onOrderChange: (EpisodeOrder) -> Unit,
    onJump: (String) -> Boolean,
    modifier: Modifier = Modifier,
) {
    var jumpOpen by rememberSaveable { mutableStateOf(false) }
    Row(
        modifier = modifier.fillMaxWidth().height(NuvioTokens.Space.s40),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Chip(
            label = stringResource(Res.string.fold_details_unwatched_first),
            selected = order == EpisodeOrder.UnwatchedFirst,
            onClick = {
                onOrderChange(if (order == EpisodeOrder.Default) EpisodeOrder.UnwatchedFirst else EpisodeOrder.Default)
            },
        )
        Spacer(Modifier.weight(1f))
        if (jumpOpen) {
            EpisodeNumberField(onSubmit = { input -> onJump(input).also { jumped -> if (jumped) jumpOpen = false } })
        } else {
            IconButton(onClick = { jumpOpen = true }) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = stringResource(Res.string.fold_details_jump_to_episode),
                    tint = MaterialTheme.nuvio.colors.textSecondary,
                )
            }
        }
    }
}

/** A short number field, focused as it opens; [onSubmit] returns whether the number named an episode. */
@Composable
private fun EpisodeNumberField(onSubmit: (String) -> Boolean) {
    val tokens = MaterialTheme.nuvio
    val focusRequester = remember { FocusRequester() }
    var input by rememberSaveable { mutableStateOf("") }
    var notFound by remember { mutableStateOf(false) }
    val submit = { notFound = !onSubmit(input) }
    val label = stringResource(Res.string.fold_details_episode_number)
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Row(verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = input,
            onValueChange = { value ->
                input = value.filter(Char::isDigit).take(MaxEpisodeDigits)
                notFound = false
            },
            modifier = Modifier
                .width(JumpFieldWidth)
                .height(NuvioTokens.Space.s36)
                .focusRequester(focusRequester)
                .semantics {
                    contentDescription = label
                    if (notFound) error(label)
                },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = tokens.colors.textPrimary),
            cursorBrush = SolidColor(tokens.colors.textPrimary),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { submit() }),
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(tokens.colors.surfaceCard, tokens.shapes.button)
                        .border(
                            width = tokens.borders.thin,
                            color = if (notFound) tokens.colors.danger else tokens.colors.borderStrong,
                            shape = tokens.shapes.button,
                        )
                        .padding(horizontal = NuvioTokens.Space.s12),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (input.isEmpty()) {
                        Text(label, style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textMuted)
                    }
                    innerTextField()
                }
            },
        )
        IconButton(onClick = submit) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = stringResource(Res.string.fold_details_jump_go),
                tint = tokens.colors.textPrimary,
                modifier = Modifier.size(NuvioTokens.Space.s20),
            )
        }
    }
}

private val JumpFieldWidth = 112.dp
private const val MaxEpisodeDigits = 5
