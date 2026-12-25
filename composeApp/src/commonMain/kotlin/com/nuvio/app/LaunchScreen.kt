package com.nuvio.app

import com.nuvio.app.features.themestore.SkinDarkPage
import com.nuvio.app.foldable.glass.FoldPageGlass
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.profiles.NuvioProfile
import com.nuvio.app.features.profiles.ProfileBackgroundBackdrop
import com.nuvio.app.features.settings.AppBrandWordmark
import com.nuvio.app.features.settings.AppIconOption
import com.nuvio.app.foldable.BootLogoHeight
import com.nuvio.app.foldable.BootName
import com.nuvio.app.foldable.BootNameSpace
import com.nuvio.app.foldable.LocalBootAnimation
import com.nuvio.app.foldable.bootIntro
import com.nuvio.app.foldable.foldPane
import com.nuvio.app.foldable.motion.ContainerTransform.ramp
import com.nuvio.app.foldable.motion.FoldMotion
import com.nuvio.app.foldable.motion.LaunchAvatarStage
import com.nuvio.app.foldable.motion.LaunchHandoff
import com.nuvio.app.foldable.motion.LocalLaunchHandoff
import com.nuvio.app.foldable.motion.MarkFrame
import com.nuvio.app.foldable.motion.homeOpening
import com.nuvio.app.foldable.motion.launchLogoFlight
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.app_brand_name
import org.jetbrains.compose.resources.stringResource

internal val launchWordmarkIcon = if (isIos) AppIconOption.ORIGINAL else null

@Composable
internal fun LaunchScreen(
    profile: NuvioProfile?,
    backdropVisible: Boolean,
    showProfiles: Boolean,
    playIntro: Boolean,
    onIntroFinished: () -> Unit,
    onLoadingShown: () -> Unit,
    modifier: Modifier = Modifier,
    profileChosen: Boolean = false,
    /** The profile was chosen in the dock's switcher, not in the picker. */
    switching: Boolean = false,
    leaving: () -> Float = { 0f },
    profiles: @Composable () -> Unit,
) {
    val contentTransition = updateTransition(showProfiles, label = "launch_screen")
    val arrival = contentTransition.animateFloat({ FoldMotion.travel() }, label = "launch_arrival") { if (it) 1f else 0f }
    // Someone chosen elsewhere is chosen before this is there.
    var departs by remember { mutableStateOf(profileChosen && !switching) }
    LaunchedEffect(profileChosen) { departs = profileChosen }
    val departure = animateFloatAsState(if (departs) 1f else 0f, FoldMotion.travel(), label = "launch_departure")
    val handoff = remember { LaunchHandoff(arrival = arrival::value, departure = departure::value) }
    val departed by remember { derivedStateOf { departure.value == 1f } }
    val currentOnLoadingShown by rememberUpdatedState(onLoadingShown)
    LaunchedEffect(contentTransition.currentState, contentTransition.isRunning, departed) {
        if (departed || !contentTransition.currentState && !contentTransition.isRunning) {
            withFrameNanos { }
            currentOnLoadingShown()
        }
    }
    LaunchPage(handoff) {
        Box(modifier = modifier) {
            Box(Modifier.fillMaxSize().homeOpening(handoff, leaving)) {
                AnimatedVisibility(
                    visible = backdropVisible,
                    enter = fadeIn(tween(NuvioTokens.Motion.cinematicMillis)),
                    exit = fadeOut(tween(NuvioTokens.Motion.slowMillis)),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    ProfileBackgroundBackdrop(
                        profile = profile,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                contentTransition.AnimatedContent(
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = {
                        if (targetState) EnterTransition.None togetherWith ExitTransition.KeepUntilTransitionsFinished
                        else FoldMotion.dissolve()
                    },
                ) { profilesVisible ->
                    if (profilesVisible) {
                        FoldPageGlass(backdrop = false, content = profiles)
                    } else {
                        LoadingContent(playIntro, onIntroFinished, handoff, leaving)
                    }
                }
            }
            LaunchAvatarStage(handoff, profileChosen, leaving)
        }
    }
}

@Composable
private fun LaunchPage(handoff: LaunchHandoff, content: @Composable () -> Unit) = SkinDarkPage {
    CompositionLocalProvider(LocalLaunchHandoff provides handoff, content = content)
}

@Composable
private fun LoadingContent(
    playIntro: Boolean,
    onIntroFinished: () -> Unit,
    handoff: LaunchHandoff,
    leaving: () -> Float,
) {
    val initialLaunch = remember { playIntro }
    val bootAnimation = LocalBootAnimation.current.takeIf { initialLaunch }
    val wordmarkHeight = 49.dp
    val logoHeight = when {
        bootAnimation != null -> BootLogoHeight + BootNameSpace * 2
        initialLaunch -> LaunchLogoHeight
        else -> wordmarkHeight
    }
    val indicatorSize = NuvioTokens.Space.s40
    val indicatorState = remember { MutableTransitionState(false) }
    indicatorState.targetState = !playIntro
    val background = MaterialTheme.nuvio.colors.background
    val backgroundAlpha = remember(handoff) { { 1f - ramp(handoff.arrival(), 0f, 0.6f) } }
    Box(
        modifier = Modifier.fillMaxSize().then(
            when {
                bootAnimation != null -> Modifier.bootIntro(playIntro, onIntroFinished, backgroundAlpha)
                initialLaunch -> Modifier.drawBehind { drawRect(background, alpha = backgroundAlpha()) }.foldPane(startPane = true)
                else -> Modifier.foldPane()
            },
        ),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.launchLogoFlight(handoff, if (initialLaunch) MarkFrame.Symbol else MarkFrame.Wordmark, leaving)) {
            if (bootAnimation != null) {
                bootAnimation(playIntro, onIntroFinished)
            } else if (initialLaunch) {
                LaunchAnimation(onFinished = onIntroFinished)
            } else {
                AppBrandWordmark(
                    icon = launchWordmarkIcon,
                    contentDescription = stringResource(Res.string.app_brand_name),
                    modifier = Modifier.height(wordmarkHeight),
                )
            }
        }
        if (bootAnimation != null) {
            BootName(playIntro, Modifier.graphicsLayer { alpha = 1f - ramp(handoff.arrival() + leaving(), 0f, 0.3f) })
        }
        AnimatedVisibility(
            visibleState = indicatorState,
            modifier = Modifier.offset(y = (logoHeight + indicatorSize) / 2 + MaterialTheme.nuvio.spacing.sectionGap)
                .graphicsLayer { alpha = 1f - ramp(handoff.arrival() + leaving(), 0f, 0.3f) },
            enter = fadeIn(
                tween(
                    durationMillis = NuvioTokens.Motion.sheetEnterMillis,
                    delayMillis = NuvioTokens.Motion.cinematicMillis,
                ),
            ),
        ) {
            NuvioLoadingIndicator(size = indicatorSize)
        }
    }
}
