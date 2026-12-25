package com.nuvio.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.livetv.LiveTvPlayback
import com.nuvio.app.features.livetv.LocalLiveTvSwitch
import com.nuvio.app.features.livetv.isLiveTvContent
import com.nuvio.app.features.party.PartyMedia
import com.nuvio.app.features.player.ExternalPlayerIntentResult
import com.nuvio.app.features.player.ExternalPlayerPlatform
import com.nuvio.app.features.player.PlayerLaunch
import com.nuvio.app.features.player.PlayerLaunchStore
import com.nuvio.app.features.player.PlayerScreen
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watchprogress.ResumePromptRepository
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.foldable.MiniPlayerSession
import com.nuvio.app.foldable.motion.LocalPlaybackFlight
import com.nuvio.app.navigation.NuvioNavigator
import com.nuvio.app.navigation.PlayerRoute

@Composable
internal fun PlayerDestination(
    route: PlayerRoute,
    navController: NuvioNavigator,
    externalPlayerId: String?,
    externalPlayerNotConfiguredText: String,
    externalPlayerFailedText: String,
    onExternalPlayerLaunch: (PlayerLaunch, Double?) -> Unit,
    launchExternalPlayer: (ExternalPlayerIntentResult.Success) -> Boolean,
    openExternalStreamUrl: (String) -> Boolean,
    onOpenPartyMedia: (PartyMedia) -> Unit,
) {
    // A live channel switch swaps the launch in place, so back still leaves the player at once.
    var launchId by rememberSaveable(route.launchId) { mutableStateOf(route.launchId) }
    val flight = LocalPlaybackFlight.current
    CompositionLocalProvider(
        LocalLiveTvSwitch provides { channel ->
            launchId = PlayerLaunchStore.put(LiveTvPlayback.launch(channel, ProfileRepository.activeProfileId))
            flight?.show(picture = null, logo = channel.logoUrl)
        },
        LocalPlaybackFlight provides flight?.takeIf { launchId == route.launchId },
    ) {
        key(launchId) {
            PlayerLaunchDestination(
                launchId = launchId,
                route = route,
                navController = navController,
                externalPlayerId = externalPlayerId,
                externalPlayerNotConfiguredText = externalPlayerNotConfiguredText,
                externalPlayerFailedText = externalPlayerFailedText,
                onExternalPlayerLaunch = onExternalPlayerLaunch,
                launchExternalPlayer = launchExternalPlayer,
                openExternalStreamUrl = openExternalStreamUrl,
                onOpenPartyMedia = onOpenPartyMedia,
            )
        }
    }
}

@Composable
private fun PlayerLaunchDestination(
    launchId: Long,
    route: PlayerRoute,
    navController: NuvioNavigator,
    externalPlayerId: String?,
    externalPlayerNotConfiguredText: String,
    externalPlayerFailedText: String,
    onExternalPlayerLaunch: (PlayerLaunch, Double?) -> Unit,
    launchExternalPlayer: (ExternalPlayerIntentResult.Success) -> Boolean,
    openExternalStreamUrl: (String) -> Boolean,
    onOpenPartyMedia: (PartyMedia) -> Unit,
) {
    val onBack = rememberGuardedPopBackStack(navController, route)
    val launch = remember(launchId) { PlayerLaunchStore.get(launchId) }
    if (launch == null) {
        LaunchedEffect(launchId) {
            onBack()
        }
        Box(modifier = Modifier.fillMaxSize())
        return
    }
    val live = isLiveTvContent(launch.contentType)
    LaunchedEffect(launch.videoId) {
        launch.videoId?.takeUnless { live }?.let { ResumePromptRepository.markPlayerEntered(it) }
    }
    // While composing, not in an effect: the player below reads it in the same pass. Also runs when the activity is
    // recreated and the saved launch comes back.
    if (live) remember(launchId) { LiveTvPlayback.begin(launchId, launch.sourceUrl) }
    // Before PlayerScreen, so this is disposed after the player has written its live launch back to the store.
    DisposableEffect(launchId) {
        onDispose {
            if (live) {
                LiveTvPlayback.end(launchId)
                return@onDispose
            }
            MiniPlayerSession.onPlayerExit(launchId) { live ->
                live.videoId?.let { WatchProgressRepository.progressForVideo(it, live.parentMetaId, live.seasonNumber, live.episodeNumber) }
            }
        }
    }
    PlayerScreen(
        profileId = launch.profileId,
        title = launch.title,
        sourceUrl = launch.sourceUrl,
        sourceAudioUrl = launch.sourceAudioUrl,
        sourceHeaders = launch.sourceHeaders,
        sourceResponseHeaders = launch.sourceResponseHeaders,
        externalSubtitles = launch.externalSubtitles,
        streamType = launch.streamType,
        logo = launch.logo,
        poster = launch.poster,
        background = launch.background,
        seasonNumber = launch.seasonNumber,
        episodeNumber = launch.episodeNumber,
        episodeTitle = launch.episodeTitle,
        episodeThumbnail = launch.episodeThumbnail,
        streamTitle = launch.streamTitle,
        streamSubtitle = launch.streamSubtitle,
        initialBingeGroup = launch.bingeGroup,
        pauseDescription = launch.pauseDescription,
        providerName = launch.providerName,
        providerAddonId = launch.providerAddonId,
        contentType = launch.contentType,
        videoId = launch.videoId,
        parentMetaId = launch.parentMetaId,
        parentMetaType = launch.parentMetaType,
        torrentInfoHash = launch.torrentInfoHash,
        torrentFileIdx = launch.torrentFileIdx,
        torrentFilename = launch.torrentFilename,
        torrentTrackers = launch.torrentTrackers,
        initialPositionMs = launch.initialPositionMs,
        initialProgressFraction = launch.initialProgressFraction,
        contentLanguage = launch.contentLanguage,
        subtitleExtras = launch.subtitleExtras,
        launchId = launchId,
        sourceFilename = launch.sourceFilename,
        stream = launch.stream,
        sourceFromLinkCache = launch.sourceFromLinkCache,
        sourceAutoSelected = launch.sourceAutoSelected,
        onBack = {
            if (!live) MiniPlayerSession.markUserBack(launchId)
            onBack()
        },
        onOpenInExternalPlayer = { request ->
            val playerLaunch = PlayerLaunch(
                profileId = launch.profileId,
                title = launch.title,
                sourceUrl = request.sourceUrl,
                sourceHeaders = request.sourceHeaders,
                logo = launch.logo,
                poster = launch.poster,
                background = launch.background,
                seasonNumber = launch.seasonNumber,
                episodeNumber = launch.episodeNumber,
                episodeTitle = launch.episodeTitle,
                episodeThumbnail = launch.episodeThumbnail,
                streamTitle = request.streamTitle ?: launch.streamTitle,
                streamSubtitle = launch.streamSubtitle,
                bingeGroup = launch.bingeGroup,
                pauseDescription = launch.pauseDescription,
                providerName = launch.providerName,
                providerAddonId = launch.providerAddonId,
                contentType = launch.contentType,
                videoId = launch.videoId,
                parentMetaId = launch.parentMetaId,
                parentMetaType = launch.parentMetaType,
                initialPositionMs = request.resumePositionMs,
                subtitleExtras = launch.subtitleExtras,
            )
            onExternalPlayerLaunch(playerLaunch, request.contentEndSeconds)
            val intentResult = ExternalPlayerPlatform.buildIntent(
                request = request,
                playerId = externalPlayerId,
            )
            when (intentResult) {
                is ExternalPlayerIntentResult.Success -> {
                    val launched = launchExternalPlayer(intentResult)
                    if (!launched) {
                        NuvioToastController.show(externalPlayerFailedText)
                    } else if (externalPlayerId == "infuse") {
                        onBack()
                    }
                }
                ExternalPlayerIntentResult.NotConfigured -> {
                    NuvioToastController.show(externalPlayerNotConfiguredText)
                }
                ExternalPlayerIntentResult.Failed -> {
                    NuvioToastController.show(externalPlayerFailedText)
                }
            }
        },
        onOpenExternalUrl = { url ->
            openExternalStreamUrl(url)
        },
        onOpenPartyMedia = onOpenPartyMedia,
        modifier = Modifier.fillMaxSize(),
    )
}
