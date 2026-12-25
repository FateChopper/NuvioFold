package com.nuvio.app.foldable.motion

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.NavigationBackHandler
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SinglePaneSceneStrategy
import androidx.navigation3.scene.rememberNavigationEventState
import androidx.navigation3.scene.rememberSceneState
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import kotlinx.coroutines.CoroutineScope

/**
 * A [NavDisplay] whose back swipe ends as it began. NavDisplay seeks to where the finger is, but on release it runs the
 * rest on a fixed curve from a standstill. Here the system's events drive a [BackSwipe], and NavDisplay is given that as
 * if it were the finger until the page has come to rest; only then does the page leave the back stack.
 *
 * [onBackStart] is called before the page below is composed, and [onBackCancel] when the top page stays after all. While
 * [isOpening], the back button turns the top page round as a swipe would, from where it is.
 */
@Composable
internal fun <T : Any> BackSwipeNavDisplay(
    entries: List<NavEntry<T>>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    sharedTransitionScope: SharedTransitionScope? = null,
    onBackStart: () -> Unit = {},
    onBackCancel: () -> Unit = {},
    isOpening: () -> Boolean = { false },
    transitionSpec: AnimatedContentTransitionScope<Scene<T>>.() -> ContentTransform,
    popTransitionSpec: AnimatedContentTransitionScope<Scene<T>>.() -> ContentTransform,
    swipeTransitionSpec: AnimatedContentTransitionScope<Scene<T>>.() -> ContentTransform,
) {
    val sceneState = rememberSceneState(
        entries = entries,
        sceneStrategies = remember { listOf(SinglePaneSceneStrategy()) },
        sharedTransitionScope = sharedTransitionScope,
        onBack = onBack,
    )
    val displayState = rememberNavigationEventState(sceneState)
    val scope = rememberCoroutineScope()
    val relay = remember { BackSwipeRelay(scope) }
    CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides relay) {
        NavigationBackHandler(sceneState, displayState, onBackCancelled = onBackCancel, onBackCompleted = onBack)
    }
    BackSwipeEvents(
        enabled = entries.size > 1,
        onStart = {
            relay.finish()
            onBackStart()
            relay.start()
        },
        onMove = { relay.swipe.follow(it.progress) },
        onCancel = relay::cancel,
        onBack = {
            if (isOpening()) {
                onBackStart()
                relay.start()
            }
            relay.complete()
        },
    )
    DisposableEffect(relay, entries.last().contentKey) {
        // A page that leaves in another way takes the swipe with it.
        onDispose { relay.stop() }
    }

    NavDisplay(
        sceneState = sceneState,
        navigationEventState = displayState,
        modifier = modifier,
        transitionSpec = transitionSpec,
        popTransitionSpec = popTransitionSpec,
        predictivePopTransitionSpec = { swipeTransitionSpec() },
    )
}

/** Passes back events on to NavDisplay, which is the only one to listen to this dispatcher. */
private class BackSwipeRelay(scope: CoroutineScope) : NavigationEventDispatcherOwner {
    override val navigationEventDispatcher = NavigationEventDispatcher()
    private val display = DirectNavigationEventInput().also(navigationEventDispatcher::addInput)
    val swipe = BackSwipe(scope) { display.backProgressed(NavigationEvent(progress = it)) }
    private var moving = false
    private var leaving = false

    fun start() {
        if (!moving) display.backStarted(NavigationEvent(progress = swipe.progress))
        moving = true
        swipe.start()
    }

    fun cancel() {
        if (moving) swipe.release(0f) { end(display::backCancelled) }
    }

    fun complete() {
        finish()
        if (!moving) return display.backCompleted()
        leaving = true
        swipe.release(1f, ::finish)
    }

    /** Pops a page that is already on its way out, before anything else happens. */
    fun finish() {
        if (leaving) end(display::backCompleted)
    }

    fun stop() {
        if (moving) end(display::backCancelled)
    }

    private fun end(dispatch: () -> Unit) {
        moving = false
        leaving = false
        swipe.reset()
        dispatch()
    }
}
