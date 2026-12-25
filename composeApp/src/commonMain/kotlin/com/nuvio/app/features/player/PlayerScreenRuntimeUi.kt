package com.nuvio.app.features.player

import androidx.compose.foundation.layout.Column
import com.nuvio.app.features.player.upscale.LocalUpscaleContent
import com.nuvio.app.features.player.upscale.UpscaleContent
import com.nuvio.app.features.livetv.LiveTvPlayerChannels
import com.nuvio.app.features.player.skip.creditsStartSeconds
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.nuvio.app.features.tracking.TrackingScrobbleCoordinator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.focusable
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.preferredFrameRate
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioStatusModal
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.features.p2p.P2pStreamingState
import com.nuvio.app.features.party.PartyRepository
import com.nuvio.app.features.p2p.formatP2pMegabytes
import com.nuvio.app.features.p2p.formatP2pSpeed
import com.nuvio.app.features.player.skip.internalSkipAction
import com.nuvio.app.features.servers.ServerStreams
import com.nuvio.app.features.streams.streamAddonInstanceId
import com.nuvio.app.features.usenet.UsenetPlayback
import com.nuvio.app.foldable.dock.FoldDockSide
import com.nuvio.app.foldable.motion.FoldMotion
import com.nuvio.app.foldable.motion.LocalPlaybackFlight
import com.nuvio.app.foldable.motion.PlaybackFlight
import com.nuvio.app.foldable.motion.arrivesWithFold
import com.nuvio.app.foldable.player.foldPlayerHand
import com.nuvio.app.isIos
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun PlayerScreenRuntime.RenderPlayerRuntimeUi(
    partyPanelWidth: Dp,
    partyPanelInset: Dp,
    dockPartyPanel: Boolean,
) {
    val runtime = this
    val isInPip = rememberIsInPictureInPicture()
    val isEpisode = activeSeasonNumber != null && activeEpisodeNumber != null
    val currentGestureFeedback = liveGestureFeedback ?: gestureFeedback
    val isP2pPlaybackActive = activeTorrentInfoHash != null
    val p2pConnecting = p2pStreamingState as? P2pStreamingState.Connecting
    val p2pStats = p2pStreamingState as? P2pStreamingState.Streaming
    val p2pPeerInfo = p2pStats?.let { stats ->
        org.jetbrains.compose.resources.stringResource(
            nuvio.composeapp.generated.resources.Res.string.player_torrent_peer_info,
            stats.seeds,
            stats.peers,
        )
    }
    val p2pDownloadSpeed = p2pStats?.let { formatP2pSpeed(it.downloadSpeed) }
    val p2pLoadingBytes = p2pStats?.let { maxOf(it.downloadedBytes, it.deliveredBytes) } ?: 0L
    val connectingPeerInfo = p2pConnecting?.let { state ->
        org.jetbrains.compose.resources.stringResource(
            nuvio.composeapp.generated.resources.Res.string.player_torrent_peer_info,
            state.seeds,
            state.peers,
        )
    }
    val p2pInitialLoadingMessage = when {
        !isP2pPlaybackActive || initialLoadCompleted -> null
        p2pConnecting != null -> {
            if (p2pSettingsUiState.hideTorrentStats) {
                p2pConnectingPhaseLabel(p2pConnecting.phase)
            } else {
                org.jetbrains.compose.resources.stringResource(
                    nuvio.composeapp.generated.resources.Res.string.player_torrent_connecting_status,
                    p2pConnectingPhaseLabel(p2pConnecting.phase),
                    connectingPeerInfo.orEmpty(),
                    formatP2pSpeed(p2pConnecting.downloadSpeed),
                )
            }
        }
        p2pStats != null -> {
            if (p2pSettingsUiState.hideTorrentStats) {
                null
            } else {
                org.jetbrains.compose.resources.stringResource(
                    nuvio.composeapp.generated.resources.Res.string.player_torrent_loading_status,
                    formatP2pMegabytes(p2pLoadingBytes),
                    p2pPeerInfo.orEmpty(),
                    p2pDownloadSpeed.orEmpty(),
                )
            }
        }
        else -> org.jetbrains.compose.resources.stringResource(
            nuvio.composeapp.generated.resources.Res.string.player_torrent_starting_engine,
        )
    }
    val loadingStats = p2pStats?.takeIf { isP2pPlaybackActive && !initialLoadCompleted }
    val p2pInitialLoadingProgress = loadingStats?.let { stats ->
        p2pInitialLoadingProgress(
            bufferedAheadMs = playbackSnapshot.bufferedAheadMs,
            downloadedBytes = stats.downloadedBytes,
            deliveredBytes = stats.deliveredBytes,
        )
    }
    val showP2pRebufferStats = isP2pPlaybackActive &&
        initialLoadCompleted &&
        stillSnapshot.isLoading &&
        p2pStats != null &&
        !p2pSettingsUiState.hideTorrentStats
    // Read only while buffering is on screen, so playing on does not recompose the player.
    val p2pBufferedAheadMs = if (showP2pRebufferStats) playbackSnapshot.bufferedAheadMs else null
    val p2pRebufferMessage = p2pBufferedAheadMs?.let {
        "${it / 1000L}s buffered · ${p2pPeerInfo.orEmpty()} · ${p2pDownloadSpeed.orEmpty()}"
    }
    val p2pRebufferProgress = p2pBufferedAheadMs?.let { (it / 10_000f).coerceIn(0f, 1f) }
    val gestureCallbacks = rememberSurfaceGestureCallbacks()
    val fold = LocalFold.current?.takeIf { !isInPip }
    // Our animated flat <-> tabletop split moves the video and controls; Alpha's tabletop layout adds the
    // below-hinge caption band and the controls' fade/inset on top of it.
    val tabletopSplit = remember { TabletopPostureSplit() }
    tabletopSplit.Follow(fold, canSplit = !isInPip)
    val controlsFolded = tabletopSplit.controlsShown(tabletop = fold != null)
    val videoModifier = tabletopSplit.videoModifier
    val tabletop = if (fold != null) {
        val total = with(androidx.compose.ui.platform.LocalDensity.current) { layoutSize.height.toDp() }
        rememberTabletopLayout(
            top = fold.bottom,
            available = total - fold.bottom,
            subtitles = com.nuvio.app.FoldOptions.subtitles,
            dimmed = captionCanExpand(controlsVisible, playerControlsLocked, isPanelOpen, isScrubbingTimeline),
        )
    } else null
    val captionBand = tabletop?.band
    val controlArea = when {
        !controlsFolded -> Modifier.fillMaxSize()
        tabletop != null -> tabletopSplit.controlsModifier.then(tabletop.belowHinge)
        else -> tabletopSplit.controlsModifier
    }
    val panelModifier = if (fold != null) Modifier.fillMaxSize().padding(top = fold.bottom) else Modifier.fillMaxSize()
    val playbackGesturesEnabled = initialLoadCompleted && errorMessage == null
    val keyFocusRequester = remember { FocusRequester() }
    LaunchedEffect(keyFocusRequester) {
        keyFocusRequester.requestFocus()
    }

    BindAutoSyncRuntimeEffects() // AutoSync hook

    val bookPostureSplit = remember { BookPostureSplit() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(bookPostureSplit.playerModifier)
            .padding(end = partyPanelInset)
            .clipToBounds()
            .onSizeChanged { layoutSize = it }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || playerControlsLocked) return@onKeyEvent false
                when {
                    event.key == Key.Spacebar -> togglePlayback()
                    event.key == Key.DirectionLeft && playbackGesturesEnabled -> seekBy(-10_000L)
                    event.key == Key.DirectionRight && playbackGesturesEnabled -> seekBy(10_000L)
                    event.key == Key.DirectionUp -> changeVolumeBy(PlayerKeyVolumeStep)
                    event.key == Key.DirectionDown -> changeVolumeBy(-PlayerKeyVolumeStep)
                    else -> return@onKeyEvent false
                }
                true
            }
            .focusRequester(keyFocusRequester)
            .focusable()
            .playerSurfaceTapGestures(
                layoutSize = layoutSize,
                playbackGesturesEnabled = playbackGesturesEnabled,
                playerControlsLockedState = gestureCallbacks.playerControlsLocked,
                onSurfaceTap = gestureCallbacks.onSurfaceTap,
                onSurfaceDoubleTap = gestureCallbacks.onSurfaceDoubleTap,
                activateHoldToSpeedState = gestureCallbacks.activateHoldToSpeed,
                deactivateHoldToSpeedState = gestureCallbacks.deactivateHoldToSpeed,
                revealLockedOverlayState = gestureCallbacks.revealLockedOverlay,
            )
            .playerSurfaceDragGestures(
                gestureController = gestureController,
                layoutSize = layoutSize,
                playbackGesturesEnabled = playbackGesturesEnabled,
                sideGestureSystemEdgeExclusionPx = sideGestureSystemEdgeExclusionPx,
                horizontalSeekSystemEdgeExclusionPx = horizontalSeekSystemEdgeExclusionPx,
                playerControlsLockedState = gestureCallbacks.playerControlsLocked,
                gesturesState = gestureCallbacks.gestures,
                isHoldToSpeedGestureActiveState = gestureCallbacks.isHoldToSpeedGestureActive,
                currentPositionMsState = gestureCallbacks.currentPositionMs,
                currentDurationMsState = gestureCallbacks.currentDurationMs,
                deactivateHoldToSpeedState = gestureCallbacks.deactivateHoldToSpeed,
                showHorizontalSeekPreviewState = gestureCallbacks.showHorizontalSeekPreview,
                showBrightnessFeedbackState = gestureCallbacks.showBrightnessFeedback,
                showVolumeFeedbackState = gestureCallbacks.showVolumeFeedback,
                clearLiveGestureFeedbackState = gestureCallbacks.clearLiveGestureFeedback,
                revealLockedOverlayState = gestureCallbacks.revealLockedOverlay,
                commitHorizontalSeekState = gestureCallbacks.commitHorizontalSeek,
            ),
    ) {
        val playerSurfaceSourceUrl = if (isP2pPlaybackActive) p2pResolvedSourceUrl else activeSourceUrl
        val playbackKey = activePlaybackKey
        val initialPositionRequestKey = currentInitialPositionRequestKey()

        val resolvedAutoEngineState = remember(sourcePlaybackKey) {
            mutableStateOf<AndroidPlaybackEngine?>(null)
        }
        if (!initialLoadCompleted || resolvedAutoEngineState.value == null) {
            resolvedAutoEngineState.value = resolveAutoPlaybackEngine(
                playbackEngineSetting = playerSettingsUiState.androidPlaybackEngine,
                videoId = activeVideoId,
                streamFilename = activeTorrentFilename ?: activeStreamFilename,
                streamName = activeStreamTitle,
                streamDescription = activeStreamSubtitle,
                contentTitle = title,
                genres = playerMeta?.genres.orEmpty(),
                country = playerMeta?.country,
            )
        }
        val resolvedAutoEngine = resolvedAutoEngineState.value

        // The trackers' work can wait for the network, or for an answer from the user.
        var trackersPrepared by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            val media = currentTrackingMedia()
            if (!isLiveTv && media.hasResolvableIdentity) {
                TrackingScrobbleCoordinator.preparePlayback(
                    media = media,
                    progressPercent = ((initialProgressFraction ?: 0f) * 100f).toDouble(),
                )
            }
            trackersPrepared = true
        }

        if (fold != null) Box(modifier = panelModifier.background(Color.Black))
        androidx.compose.runtime.CompositionLocalProvider(
            LocalCaptionBand provides captionBand,
            LocalUpscaleContent provides UpscaleContent(
                anime = isAnime(activeVideoId, playerMeta?.genres.orEmpty(), playerMeta?.country),
            ),
        ) {
            if (playerSurfaceSourceUrl != null) {
                key(playbackKey) {
                    val active = remember { mutableStateOf(true) }
                    DisposableEffect(Unit) {
                        onDispose { active.value = false }
                    }
                    PlatformPlayerSurface(
                        sourceUrl = playerSurfaceSourceUrl,
                        sourceAudioUrl = activeSourceAudioUrl,
                        sourceHeaders = activeSourceHeaders,
                        sourceResponseHeaders = activeSourceResponseHeaders,
                        clearKeys = activeStream?.behaviorHints?.clearKeys,
                        externalSubtitles = externalSubtitles,
                        streamType = activeStreamType,
                        modifier = videoModifier,
                        // The source opens while the trackers get ready; it only plays once they have.
                        playWhenReady = shouldPlay && trackersPrepared,
                        initialPositionMs = activeInitialPositionMs.takeIf { it > 0L },
                        initialProgressFraction = activeInitialProgressFraction,
                        initialPositionRequestKey = initialPositionRequestKey,
                        resizeMode = if (partyPanelInset > 0.dp) PlayerResizeMode.Fit else resizeMode,
                        playbackEngine = playbackEngineOverride ?: resolvedAutoEngine,
                        onInitialPositionHandled = { key, handled ->
                            if (active.value && playbackKey == activePlaybackKey && key == currentInitialPositionRequestKey()) {
                                initialSeekApplied = handled
                            }
                        },
                        onControllerReady = { controller ->
                            if (active.value && playbackKey == activePlaybackKey) {
                                playerController = controller
                                playerControllerSourceUrl = activeSourceUrl
                            }
                        },
                        onSnapshot = { snapshot ->
                            if (!active.value || !updatePlaybackSnapshot(snapshot, playbackKey)) return@PlatformPlayerSurface
                            refreshAudioTracksIfChanged()
                            if (!snapshot.isLoading && trackersPrepared) initialLoadCompleted = true
                            if (snapshot.isPlaying && !snapshot.isLoading) UsenetPlayback.onFirstFrame(activeSourceUrl)
                            if (snapshot.isEnded) {
                                shouldPlay = false
                                controlsVisible = !playerControlsLocked
                            }
                        },
                        onError = { message ->
                            if (!active.value || playbackKey != activePlaybackKey) return@PlatformPlayerSurface
                            if (message != null && tryRefreshExpiredLinkAfterError(message)) {
                                return@PlatformPlayerSurface
                            }
                            if (message != null && tryNextUsenetReleaseAfterError(message)) {
                                return@PlatformPlayerSurface
                            }
                            if (message != null && tryFallbackToNextSourceAfterError(message)) {
                                return@PlatformPlayerSurface
                            }
                            // Engine failover is decided here, driven by its own player setting;
                            // the engine's own decoder/MIME retries have already been tried.
                            if (message != null && maybeFailoverPlaybackEngine(resolvedAutoEngine)) {
                                return@PlatformPlayerSurface
                            }
                            errorMessage = message
                            if (message != null) {
                                scrubbingPositionMs = null
                                controlsVisible = !playerControlsLocked
                                removeFailedStreamFromCache()
                            }
                        },
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = playerSettingsUiState.pauseOverlayEnabled && pausedOverlayVisible && !controlsVisible && !playerControlsLocked && fold == null,
            enter = fadeIn(FoldMotion.fade()),
            exit = fadeOut(FoldMotion.fade()),
        ) {
            PauseMetadataOverlay(
                title = title,
                logo = logo,
                isEpisode = isEpisode,
                seasonNumber = activeSeasonNumber,
                episodeNumber = activeEpisodeNumber,
                episodeTitle = activeEpisodeTitle,
                pauseDescription = activePauseDescription ?: activeStreamSubtitle,
                providerName = activeProviderName,
                metrics = metrics,
                horizontalSafePadding = horizontalSafePadding,
                modifier = Modifier.fillMaxSize(),
            )
        }

        val flight = LocalPlaybackFlight.current?.takeIf { activeVideoId == args.videoId }
        val videoShown = rememberVideoShown()
        val pictureStands = errorMessage == null &&
            (flight?.landed == false || playerSettingsUiState.showLoadingOverlay && !videoShown)
        RenderPlayerControls(
            pictureStands = pictureStands,
            isEpisode = isEpisode,
            folded = controlsFolded,
            modifier = controlArea,
        )
        Box(modifier = tabletopSplit.videoModifier) {
            RenderPlaybackOverlays(
                runtime = runtime,
                hand = with(LocalDensity.current) { foldPlayerHand(layoutSize.width.toDp(), layoutSize.height.toDp()) },
                openingFlight = flight,
                pictureStands = pictureStands,
                currentGestureFeedback = currentGestureFeedback,
                p2pInitialLoadingMessage = p2pInitialLoadingMessage,
                p2pInitialLoadingProgress = p2pInitialLoadingProgress,
                showP2pRebufferStats = showP2pRebufferStats,
                p2pRebufferMessage = p2pRebufferMessage,
                p2pRebufferProgress = p2pRebufferProgress,
                folded = fold != null,
            )
        }
    }
    bookPostureSplit.SidePane { BookPostureSidePanel() }
    Box(modifier = panelModifier) {
        RenderParty(
            runtime = runtime,
            panelWidth = partyPanelWidth,
            modal = !dockPartyPanel,
            panelVisible = showPartyPanel && !isInPip,
        )
    }
    RenderPlayerModals(split = bookPostureSplit, modifier = panelModifier)
}

/**
 * Whether the first frame has been on screen. The engines report a size with it, and may lose it for a moment later on;
 * what has no picture counts as shown after a while.
 */
@Composable
internal fun PlayerScreenRuntime.rememberVideoShown(): Boolean {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(initialLoadCompleted) {
        if (initialLoadCompleted) withTimeoutOrNull(SoundOnlyMillis) { snapshotFlow { playbackSnapshot.videoWidth > 0 }.first { it } }
        shown = initialLoadCompleted
    }
    return shown
}

private const val SoundOnlyMillis = 1_000L

private val PlayerPlaybackSnapshot.bufferedAheadMs: Long
    get() = (bufferedPositionMs - positionMs).coerceAtLeast(0L)

@Composable
private fun p2pConnectingPhaseLabel(phase: String): String = when (phase) {
    "add_magnet" -> org.jetbrains.compose.resources.stringResource(
        nuvio.composeapp.generated.resources.Res.string.player_torrent_fetching_metadata,
    )
    "prepare_stream", "attach_route" -> org.jetbrains.compose.resources.stringResource(
        nuvio.composeapp.generated.resources.Res.string.player_torrent_preparing_stream,
    )
    else -> org.jetbrains.compose.resources.stringResource(
        nuvio.composeapp.generated.resources.Res.string.player_torrent_starting_engine,
    )
}

private val PlayerScreenRuntime.activeAddonLogo: String?
    get() = addonsUiState.addons.firstNotNullOfOrNull { addon ->
        addon.manifest?.takeIf { addon.streamAddonInstanceId(it.id) == activeProviderAddonId }?.logoUrl
    }

private fun PlayerScreenRuntime.currentInitialPositionRequestKey(): String? {
    val positionMs = activeInitialPositionMs.takeIf { it > 0L }
    val start = positionMs?.toString()
        ?: activeInitialProgressFraction?.takeIf { it > 0f }?.let { "f$it" }
        ?: return null
    return "$activePlaybackIdentity:${activeVideoId.orEmpty()}:$start"
}

@Composable
private fun PlayerScreenRuntime.RenderPlayerControls(
    pictureStands: Boolean,
    isEpisode: Boolean,
    folded: Boolean,
    modifier: Modifier,
) {
    val isInPip = rememberIsInPictureInPicture()
    // They come once the picture has made way for the video.
    var arrived by remember { mutableStateOf(!pictureStands) }
    LaunchedEffect(pictureStands) {
        if (!pictureStands && !arrived) delay(FoldMotion.IntoVideoMillis.toLong())
        arrived = !pictureStands
    }
    val partyState by PartyRepository.state.collectAsStateWithLifecycle()
    val partyActive = partyState.party != null
    val playerBadges = rememberPlayerBadges()
    val sleepTimer = rememberSleepTimer()
    var showSleepTimerSheet by remember { mutableStateOf(false) }
    LaunchedEffect(folded) {
        if (folded) {
            controlsVisible = true
            showParentalGuide = false
        }
    }
    AnimatedVisibility(
        visible = (controlsVisible && arrived || folded || showParentalGuide) && !playerControlsLocked && !isInPip &&
            !(folded && isPanelOpen),
        enter = fadeIn(FoldMotion.fade()),
        exit = fadeOut(FoldMotion.fade()),
    ) {
        val overlayHz = com.nuvio.app.FoldOptions.animationRate
        val controlLayer = if (overlayHz > 0f &&
            androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
        ) modifier.preferredFrameRate(overlayHz) else modifier
        PlayerControlsShell(
            title = title,
            streamTitle = activeStreamTitle,
            providerName = activeProviderName,
            seasonNumber = activeSeasonNumber,
            episodeNumber = activeEpisodeNumber,
            episodeTitle = activeEpisodeTitle,
            playbackSnapshot = stillSnapshot,
            displayedPositionMs = displayedPositionMs,
            bufferedPositionMs = bufferedPositionMs,
            metrics = metrics,
            momentsKey = if (isLiveTv) null else foldMomentsKey(parentMetaId, activeSeasonNumber, activeEpisodeNumber),
            resizeMode = resizeMode,
            isLocked = playerControlsLocked,
            useLegacyLayout = playerSettingsUiState.useLegacyPlayerLayout,
            showRemainingTime = showRemainingTime,
            onRuntimeClick = { showRemainingTime = !showRemainingTime },
            releaseInfo = metaUiState.meta?.takeIf { it.id == parentMetaId }?.releaseInfo,
            badges = playerBadges,
            onNextEpisodeClick = if (nextEpisodeInfo?.hasAired == true && !nextEpisodeAutoPlaySearching && nextEpisodeAutoPlayCountdown == null) {
                {
                    if (!partyBlocksControl()) playNextEpisode()
                }
            } else null,
            onInteraction = { controlsActivityTick += 1 },
            showPlaybackControls = controlsVisible,
            onLockToggle = {
                if (playerControlsLocked) unlockPlayerControls() else lockPlayerControls()
            },
            onBack = {
                flushWatchProgress()
                args.onBack()
            },
            onPartyClick = if (!isLiveTv && PartyRepository.available.collectAsStateWithLifecycle().value) {
                { openPartyPanel() }
            } else {
                null
            },
            partyActive = partyActive,
            onTogglePlayback = { togglePlayback() },
            onSeekBack = { seekBy(-10_000L) },
            onSeekForward = { seekBy(10_000L) },
            onResizeModeClick = { cycleResizeMode() },
            onSpeedClick = { cyclePlaybackSpeed() },
            onSubtitleClick = {
                refreshTracks()
                showSubtitleModal = true
            },
            onSubtitleLongClick = { toggleSubtitlesFromControls() },
            onAudioClick = {
                refreshTracks()
                showAudioModal = true
            },
            onVideoSettingsClick = if (isIos) {
                {
                    showVideoSettingsModal = true
                    controlsVisible = true
                }
            } else {
                null
            },
            onSourcesClick = if (activeVideoId != null && !isLiveTv) { { openSourcesPanel() } } else null,
            onEpisodesClick = if (isSeries) { { openEpisodesPanel() } } else null,
            chapters = chapters,
            onChaptersClick = if (chapters.isNotEmpty()) { { openChaptersPanel() } } else null,
            onOpenInExternalPlayer = args.onOpenInExternalPlayer
                // External players cannot be handed ClearKey keys.
                ?.takeUnless { ServerStreams.isServerSourceId(activeProviderAddonId) || activeStream?.behaviorHints?.clearKeys != null }
                ?.let { openExternal ->
                {
                    val loadedSubtitles = addonSubtitles
                        .takeIf { it.isNotEmpty() }
                        ?.map { sub ->
                            SubtitleInput(
                                url = sub.url,
                                name = buildString {
                                    if (!sub.addonName.isNullOrBlank()) append("[${sub.addonName}] ")
                                    append(sub.display)
                                },
                                lang = sub.language,
                            )
                        }
                    PlayerStreamsRepository.pauseSearchForPlayback()
                    openExternal(
                        ExternalPlayerPlaybackRequest(
                            sourceUrl = activeSourceUrl,
                            title = title,
                            streamTitle = activeStreamTitle,
                            sourceHeaders = activeSourceHeaders,
                            resumePositionMs = playbackSnapshot.positionMs,
                            durationMs = playbackSnapshot.durationMs.takeIf { it > 0L },
                            playbackSession = playbackSession,
                            subtitles = loadedSubtitles,
                            season = activeSeasonNumber,
                            episode = activeEpisodeNumber,
                            episodeTitle = activeEpisodeTitle,
                            contentEndSeconds = contentEndMarkerIntervals().creditsStartSeconds(),
                        ),
                    )
                }
            },
            onSubmitIntroClick = if (
                isSeries &&
                playerSettingsUiState.introSubmitEnabled &&
                playerSettingsUiState.introDbApiKey.isNotBlank()
            ) {
                { showSubmitIntroModal = true }
            } else {
                null
            },
            onSwitchEngineClick = if (playerController?.playbackEngine != null) {
                { showSwitchEngineConfirm = true }
            } else {
                null
            },
            onStreamInfoClick = { openStreamInfo() },
            parentalWarnings = parentalWarnings,
            showParentalGuide = showParentalGuide,
            onParentalGuideAnimationComplete = { showParentalGuide = false },
            onScrubChange = { positionMs ->
                isScrubbingTimeline = true
                scrubbingPositionMs = positionMs
            },
            onScrubFinished = { positionMs ->
                val targetMs = if (isPartyControlLocked) ownSeekTarget(positionMs) else positionMs
                if (targetMs == null) {
                    isScrubbingTimeline = false
                    scrubbingPositionMs = null
                } else {
                    finishTimelineScrub(targetMs)
                    playerController?.seekTo(targetMs)
                    scheduleProgressSyncAfterSeek()
                    publishPartyPlayback(positionMs = targetMs)
                }
            },
            horizontalSafePadding = horizontalSafePadding,
            modifier = controlLayer.arrivesWithFold(),
            foldLayout = folded,
            previewScrub = folded && isScrubbingTimeline,
            showPreviewChapter = playerSettingsUiState.chapterTitleEnabled,
            gestureController = gestureController,
            onWake = {
                controlsVisible = true
                controlsActivityTick += 1
            },
            sleepTimerLabel = sleepTimerLabel(sleepTimer),
            onSleepTimerClick = { showSleepTimerSheet = true },
            // In book posture the panels open over the side pane, beside the controls.
            modalOpen = isAnyModalOpen() && bookPostureOrNull() == null,
        )
    }
    AnimatedVisibility(
        visible = folded && playerControlsLocked && !isInPip,
        enter = fadeIn(FoldMotion.fade()),
        exit = fadeOut(FoldMotion.fade()),
    ) {
        FoldLockedControls(
            onUnlock = { unlockPlayerControls() },
            modifier = modifier,
        )
    }
    HoldAutoPlayForEndOfEpisode(timer = sleepTimer, held = nextEpisodeCardDismissed) {
        cancelNextEpisodeAutoPlay()
        nextEpisodeCardDismissed = true
    }
    SleepTimerHost(
        timer = sleepTimer,
        positionMs = { playbackSnapshot.positionMs },
        durationMs = { playbackSnapshot.durationMs },
        autoPlayStarting = { nextEpisodeAutoPlaySearching || nextEpisodeAutoPlayCountdown != null },
        volume = gestureController,
        pause = {
            cancelNextEpisodeAutoPlay()
            setPlaybackPlaying(false)
        },
        controller = playerController,
    )
    if (showSleepTimerSheet) {
        SleepTimerSheet(
            current = sleepTimer.choice,
            onSelect = {
                sleepTimer.select(it)
                showSleepTimerSheet = false
            },
            onDismiss = { showSleepTimerSheet = false },
        )
    }
}

@Composable
private fun BoxScope.RenderPlaybackOverlays(
    openingFlight: PlaybackFlight?,
    pictureStands: Boolean,
    runtime: PlayerScreenRuntime,
    hand: FoldDockSide,
    currentGestureFeedback: GestureFeedbackState?,
    p2pInitialLoadingMessage: String?,
    p2pInitialLoadingProgress: Float?,
    showP2pRebufferStats: Boolean,
    p2pRebufferMessage: String?,
    p2pRebufferProgress: Float?,
    folded: Boolean,
) {
    runtime.run {
        PlayerPlaybackOverlays(
            playerControlsLocked = playerControlsLocked,
            useLegacyLayout = playerSettingsUiState.useLegacyPlayerLayout,
            lockedOverlayVisible = lockedOverlayVisible && !folded,
            showRemainingTime = showRemainingTime,
            playbackSnapshot = stillSnapshot,
            hand = hand,
        displayedPositionMs = displayedPositionMs,
        bufferedPositionMs = bufferedPositionMs,
        metrics = metrics,
        horizontalSafePadding = horizontalSafePadding,
        onUnlock = { unlockPlayerControls() },
        showOpeningOverlay = pictureStands,
        openingFlight = openingFlight,
        backdropArtwork = background ?: poster,
        logo = logo,
        title = title,
        onBackWithProgress = {
            flushWatchProgress()
            args.onBack()
        },
        openingLoadingMessage = if (playerSettingsUiState.showPlayerLoadingStatus) {
            p2pInitialLoadingMessage ?: playerLoadingStatusMessage(
                showStatus = true,
                controllerReady = playerController != null,
                snapshot = stillSnapshot,
            )
        } else null,
        p2pInitialLoadingProgress = p2pInitialLoadingProgress,
        showP2pRebufferStats = showP2pRebufferStats,
        p2pRebufferMessage = p2pRebufferMessage,
        p2pRebufferProgress = p2pRebufferProgress,
        currentGestureFeedback = currentGestureFeedback,
        renderedGestureFeedback = renderedGestureFeedback,
        initialLoadCompleted = initialLoadCompleted,
        pausedOverlayVisible = pausedOverlayVisible,
        activeSkipInterval = activeSkipInterval,
        skipsToPostCredits = activeSkipInterval?.internalSkipAction(skipIntervals, stillSnapshot.durationMs)?.skipsToPostCredits == true,
        skipIntervalDismissed = skipIntervalDismissed,
        controlsVisible = controlsVisible,
        onSkipInterval = { interval ->
            interval.internalSkipAction(skipIntervals, playbackSnapshot.durationMs)?.let { action ->
                val durationMs = playbackSnapshot.durationMs
                val requestedMs = if (durationMs > 0L) action.targetMs.coerceAtMost(durationMs - 1) else action.targetMs
                val seekMs = if (isPartyControlLocked) ownSeekTarget(requestedMs) else requestedMs
                if (seekMs != null) {
                    playerController?.seekTo(seekMs)
                    scheduleProgressSyncAfterSeek()
                    publishPartyPlayback(positionMs = seekMs)
                    skipIntervalDismissed = true
                }
            }
        },
        onDismissSkipInterval = { skipIntervalDismissed = true },
        sliderEdgePadding = sliderEdgePadding,
        // Above a tabletop hinge there is no bar to keep clear of.
        overlayBottomPadding = if (folded) 0.dp else overlayBottomPadding,
        isSeries = isSeries,
        nextEpisodeInfo = nextEpisodeInfo,
        showNextEpisodeCard = showNextEpisodeCard,
        nextEpisodeAutoPlaySearching = nextEpisodeAutoPlaySearching,
        nextEpisodeAutoPlaySourceName = nextEpisodeAutoPlaySourceName,
        nextEpisodeAutoPlayCountdown = nextEpisodeAutoPlayCountdown,
        blurUnwatchedEpisodes = metaScreenSettingsUiState.blurUnwatchedEpisodes,
        onPlayNextEpisode = {
            if (!partyBlocksControl()) playNextEpisode()
        },
        onDismissNextEpisode = {
            cancelNextEpisodeAutoPlay()
            nextEpisodeCardDismissed = true
            showNextEpisodeCard = false
        },
        stillWatchingCountdown = stillWatchingCountdown,
        onContinueStillWatching = { if (!partyBlocksControl()) onStillWatchingContinue() },
        onExitStillWatching = { exitFromStillWatching() },
        errorMessage = errorMessage,
            onDismissError = {
                flushWatchProgress()
                args.onBack()
                com.nuvio.app.foldable.MiniPlayerSession.dismiss() // a failed stream gets no resume card
            },
        )
    }
}

/** Whether [RenderPlayerModals] shows a panel. The intro and engine-switch dialogs open their own windows. */
private fun PlayerScreenRuntime.closeChannelsPanel() {
    showChannelsPanel = false
    controlsVisible = true
}

private fun PlayerScreenRuntime.isAnyModalOpen(): Boolean =
    showAudioModal || showSubtitleModal || showVideoSettingsModal || showStreamInfo ||
        showSourcesPanel || showEpisodesPanel || (showChaptersPanel && chapters.isNotEmpty()) || showChannelsPanel

@Composable
private fun PlayerScreenRuntime.RenderPlayerModals(split: BookPostureSplit, modifier: Modifier) {
    // Outside the pane, so a posture change that moves the pane keeps the picker and this session's opened files.
    val openSubtitleFilePicker = rememberSubtitleFilePicker { url, name -> openSubtitleFile(subtitleFromFile(url, name)) }
    split.ModalPane(modifier = modifier, open = isAnyModalOpen()) {
        PlayerSidePanel(visible = showChannelsPanel, onDismiss = ::closeChannelsPanel) {
            Column(Modifier.fillMaxSize().padding(top = 24.dp)) {
                PlayerPanelHeader(stringResource(Res.string.live_tv_channels), Modifier.padding(horizontal = 24.dp)) {
                    PlayerDialogButton(label = stringResource(Res.string.action_close), onClick = ::closeChannelsPanel)
                }
                LiveTvPlayerChannels(playingId = activeVideoId, contentPadding = 24.dp)
            }
        }
        PlayerChaptersPanel(
            visible = showChaptersPanel && chapters.isNotEmpty(),
            chapters = chapters,
            positionMs = displayedPositionMs,
            durationMs = stillSnapshot.durationMs,
            onChapterSelected = { selectChapter(it) },
            onDismiss = {
                showChaptersPanel = false
                controlsVisible = true
            },
        )
        PlayerScreenModalHosts(
            pendingP2pSwitch = pendingP2pSwitch,
            onPendingP2pSwitchChanged = { pendingP2pSwitch = it },
            onP2pEpisodeStreamSelected = { stream, episode, isAutoPlay ->
                switchToP2pEpisodeStream(stream, episode, isAutoPlay)
            },
            onP2pSourceStreamSelected = { stream -> switchToP2pSourceStream(stream) },
            onNextEpisodeAutoPlaySearchingChanged = { nextEpisodeAutoPlaySearching = it },
            onNextEpisodeAutoPlayCountdownChanged = { nextEpisodeAutoPlayCountdown = it },
            onNextEpisodeAutoPlaySourceNameChanged = { nextEpisodeAutoPlaySourceName = it },
            showAudioModal = showAudioModal,
            audioTracks = serverAudioTracks.ifEmpty { audioTracks },
            selectedAudioIndex = serverAudioTracks.firstOrNull { it.isSelected }?.index ?: selectedAudioIndex,
            onAudioTrackSelected = { index ->
                if (serverAudioTracks.isNotEmpty()) {
                    selectServerAudioTrack(index)
                } else {
                    selectedAudioIndex = index
                    persistAudioPreference(audioTracks.firstOrNull { it.index == index })
                    playerController?.selectAudioTrack(index)
                }
                scope.launch {
                    kotlinx.coroutines.delay(200)
                    showAudioModal = false
                }
            },
            onAudioModalDismissed = { showAudioModal = false },
            showAudioDelay = playerController?.supportsAudioDelay == true,
            supportsAssStyleCustomization = playerController?.supportsAssStyleCustomization == true,
            audioDelayMs = audioDelayMs,
            onAudioDelayChanged = { delayMs -> setAudioDelay(delayMs) },
            showAudioAmplification = playerController?.supportsAudioAmplification == true,
            audioAmplificationDb = audioAmplificationDb,
            keepAudioAmplification = playerSettingsUiState.persistAudioAmplification,
            onAudioAmplificationChanged = { db -> setAudioAmplification(db) },
            onKeepAudioAmplificationChanged = { keep -> setKeepAudioAmplification(keep) },
            showCenterMix = centerMixAvailable,
            centerMixLevelDb = centerMixLevelDb,
            onCenterMixLevelChanged = { db -> setCenterMixLevel(db) },
            showNightMode = playerController?.supportsNightMode == true,
            nightMode = activeNightMode,
            onNightModeChanged = { mode -> setNightMode(mode) },
            showSubtitleModal = showSubtitleModal,
            subtitleTracks = serverSubtitleTracks.ifEmpty { subtitleTracks },
            selectedSubtitleIndex = if (serverSubtitleTracks.isEmpty()) {
                selectedSubtitleIndex
            } else {
                serverSubtitleTracks.firstOrNull { it.isSelected }?.index ?: -1
            },
            addonSubtitles = visibleAddonSubtitles,
            selectedAddonSubtitleId = selectedAddonSubtitleId,
            isLoadingAddonSubtitles = isLoadingAddonSubtitles,
            subtitleStyle = activeSubtitleStyle,
            subtitleDelayMs = subtitleDelayMs,
            selectedAddonSubtitle = selectedAddonSubtitle,
            subtitleAutoSyncState = subtitleAutoSyncState,
            onBuiltInSubtitleTrackSelected = { index -> selectBuiltInSubtitleByUser(index) },
            onAddonSubtitleSelected = { addon -> selectAddonSubtitleByUser(addon) },
            onAddonSubtitleLongPress = { addon -> openSubtitleSyncPanel(addon) },
            onSubtitleStyleChanged = { style ->
                if (isAssSubtitleStyleActive) {
                    PlayerSettingsRepository.setAssSubtitleStyle(style)
                } else {
                    PlayerSettingsRepository.setSubtitleStyle(style)
                }
            },
            onSubtitleDelayChanged = { delayMs -> setSubtitleDelay(delayMs) },
            onSubtitleDelayReset = { setSubtitleDelay(0) },
            onAutoSyncCapture = { captureSubtitleAutoSyncTime() },
            onAutoSyncCueSelected = { cue -> applySubtitleAutoSyncCue(cue) },
            onAutoSyncReload = { loadSubtitleAutoSyncCues(force = true) },
            onSubtitleModalDismissed = {
                subtitleSyncPanel = null
                showSubtitleModal = false
            },
            onOpenSubtitleFile = openSubtitleFilePicker,
            showVideoSettingsModal = showVideoSettingsModal,
            playerSettings = playerSettingsUiState,
            onVideoSettingsChanged = {
                playerController?.configureIosVideoOutput(PlayerSettingsRepository.uiState.value)
            },
            onVideoSettingsModalDismissed = { showVideoSettingsModal = false },
            showSourcesPanel = showSourcesPanel,
            sourceStreamsState = sourceStreamsState,
            contentTitle = title,
            activeEpisodeTitle = activeEpisodeTitle,
            currentStream = PlayerCurrentStream(
                url = activeSourceUrl,
                name = activeStreamTitle,
                description = activeStreamSubtitle,
                addonId = activeProviderAddonId,
                infoHash = activeStream?.p2pInfoHash ?: activeTorrentInfoHash,
                fileIdx = activeStream?.p2pFileIdx ?: activeTorrentFileIdx,
                filename = activeSourceFilename,
            ),
            onSourceFilterSelected = PlayerStreamsRepository::selectSourceFilter,
            onSourceStreamSelected = { stream -> switchToSource(stream) },
            onReloadSources = {
                val vid = activeVideoId
                if (vid != null) {
                    PlayerStreamsRepository.loadSources(
                        type = contentType ?: parentMetaType,
                        parentMetaId = parentMetaId,
                        videoId = vid,
                        season = activeSeasonNumber,
                        episode = activeEpisodeNumber,
                        forceRefresh = true,
                    )
                }
            },
            onSourcesPanelDismissed = {
                showSourcesPanel = false
                PlayerStreamsRepository.stopSourcesLoading()
                controlsVisible = true
            },
            isSeries = isSeries,
            showEpisodesPanel = showEpisodesPanel,
            allEpisodes = playerMetaVideos,
            parentMetaType = parentMetaType,
            parentMetaId = parentMetaId,
            activeSeasonNumber = activeSeasonNumber,
            activeEpisodeNumber = activeEpisodeNumber,
            watchProgressByVideoId = watchProgressUiState.byVideoIdForContent(parentMetaId),
            watchedKeys = watchedUiState.watchedKeys,
            blurUnwatchedEpisodes = metaScreenSettingsUiState.blurUnwatchedEpisodes,
            episodeStreamsPanelState = episodeStreamsPanelState,
            episodeStreamsRepoState = episodeStreamsRepoState,
            onEpisodeSelected = ::selectPanelEpisode,
            onEpisodeStreamFilterSelected = PlayerStreamsRepository::selectEpisodeStreamsFilter,
            onEpisodeStreamSelected = { stream, episode -> switchToEpisodeStream(stream, episode) },
            onBackToEpisodes = ::backToPanelEpisodes,
            onReloadEpisodeStreams = ::reloadPanelEpisodeStreams,
            onEpisodesPanelDismissed = {
                showEpisodesPanel = false
                episodeStreamsPanelState = EpisodeStreamsPanelState()
                PlayerStreamsRepository.clearEpisodeStreams()
                controlsVisible = true
            },
            showSubmitIntroModal = showSubmitIntroModal,
            activeVideoId = activeVideoId,
            metaUiState = metaUiState,
            displayedPositionMs = displayedPositionMs,
            submitIntroSegmentType = submitIntroSegmentType,
            onSubmitIntroSegmentTypeChanged = { submitIntroSegmentType = it },
            submitIntroStartTimeStr = submitIntroStartTimeStr,
            onSubmitIntroStartTimeChanged = { submitIntroStartTimeStr = it },
            submitIntroEndTimeStr = submitIntroEndTimeStr,
            onSubmitIntroEndTimeChanged = { submitIntroEndTimeStr = it },
            onSubmitIntroDismissed = { showSubmitIntroModal = false },
            onSubmitIntroSuccess = {
                submitIntroStartTimeStr = "00:00"
                submitIntroEndTimeStr = "00:00"
                submitIntroSegmentType = "intro"
                showSubmitIntroModal = false
            },
        )
        LaunchedEffect(showSubtitleModal) {
            if (!showSubtitleModal) subtitleSyncPanel = null
        }
        SubtitleSyncPanel(
            panel = subtitleSyncPanel.takeIf { showSubtitleModal },
            positionMs = displayedPositionMs,
            userDelayMs = subtitleDelayMs,
            onAction = { action -> applySubtitleSyncAction(action) },
            onDismiss = { subtitleSyncPanel = null },
        )
        StreamInfoOverlay(
            visible = showStreamInfo,
            addonName = activeProviderName,
            addonLogo = activeAddonLogo,
            streamName = activeStreamTitle,
            streamDescription = activeStreamSubtitle,
            playbackEngine = playerController?.playbackEngine,
            serverPlayback = serverPlaybackSummary(),
            mediaInfo = streamMediaInfo,
            audioTrack = audioTracks.firstOrNull { it.index == selectedAudioIndex },
            subtitleTrack = subtitleTracks.firstOrNull { it.index == selectedSubtitleIndex }.takeIf { !useCustomSubtitles },
            addonSubtitle = selectedAddonSubtitle.takeIf { useCustomSubtitles },
            onDismiss = { showStreamInfo = false },
        )
        val switchEngineTarget = playerController?.playbackEngine?.switchTarget
        if (switchEngineTarget != null) {
            NuvioStatusModal(
                isVisible = showSwitchEngineConfirm,
                title = stringResource(Res.string.player_engine_switch_title, switchEngineTarget.label),
                message = stringResource(Res.string.player_engine_switch_message),
                confirmText = stringResource(Res.string.action_switch),
                dismissText = stringResource(Res.string.action_cancel),
                onConfirm = {
                    showSwitchEngineConfirm = false
                    switchPlaybackEngine()
                },
                onDismiss = { showSwitchEngineConfirm = false },
            )
        }
    }
}

/** Plays a downloaded copy of [episode] if there is one, otherwise lists its streams in the episodes panel. */
internal fun PlayerScreenRuntime.selectPanelEpisode(episode: MetaVideo) {
    val playedDownload = selectDownloadedEpisodeForPlayback(
        parentMetaId = parentMetaId,
        episode = episode,
        onDownloadedEpisodeSelected = { item, video -> switchToDownloadedEpisode(item, video) },
    )
    if (playedDownload) return
    loadPanelEpisodeStreams(episode, forceRefresh = false)
    episodeStreamsPanelState = EpisodeStreamsPanelState(showStreams = true, selectedEpisode = episode)
}

internal fun PlayerScreenRuntime.backToPanelEpisodes() {
    episodeStreamsPanelState = EpisodeStreamsPanelState()
    PlayerStreamsRepository.clearEpisodeStreams()
}

internal fun PlayerScreenRuntime.reloadPanelEpisodeStreams() {
    episodeStreamsPanelState.selectedEpisode?.let { loadPanelEpisodeStreams(it, forceRefresh = true) }
}

private fun PlayerScreenRuntime.loadPanelEpisodeStreams(episode: MetaVideo, forceRefresh: Boolean) {
    PlayerStreamsRepository.loadEpisodeStreams(
        type = contentType ?: parentMetaType,
        parentMetaId = parentMetaId,
        videoId = episode.id,
        season = episode.season,
        episode = episode.episode,
        forceRefresh = forceRefresh,
    )
}
