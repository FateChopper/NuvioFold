package com.nuvio.app.foldable.motion

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.material3.MotionScheme

/**
 * The app's motion vocabulary. Things that move use a spring, so they can be caught and turned round; things that only
 * change opacity use a short fade. With the system's animations off (duration scale 0) Compose jumps to the end of all
 * of them.
 *
 * Whole screens animate as one layer over a still, opaque one: two fading full-screen layers cost twice the fill.
 */
internal object FoldMotion {
    /**
     * Screens, containers and anything else that opens across the window: 90 % there after 217 ms. No bounce, as it
     * would pass the window's edge or the hinge.
     */
    fun <T> travel(threshold: T? = null): FiniteAnimationSpec<T> = spring(Spring.DampingRatioNoBouncy, 320f, threshold)

    /** The way back, a little quicker: 90 % there after 193 ms. */
    fun <T> back(threshold: T? = null): FiniteAnimationSpec<T> = spring(Spring.DampingRatioNoBouncy, 406f, threshold)

    /** Home opening from the chosen avatar: 90 % there after 318 ms. */
    fun <T> reveal(): FiniteAnimationSpec<T> = spring(Spring.DampingRatioNoBouncy, 150f)

    /** Content rising into its place, with a slight overshoot. */
    fun <T> arrive(): FiniteAnimationSpec<T> = spring(0.8f, 190f)

    /** Small round things that pop: avatars, and whatever the finger lets go of. */
    fun <T> lively(): FiniteAnimationSpec<T> = spring(0.7f, 420f)

    /** Things that stay in place: menus, toggles, a control that appears. Settles in about 250 ms. */
    fun <T> settle(threshold: T? = null): FiniteAnimationSpec<T> = spring(0.9f, 900f, threshold)

    /** In under the finger; [lively] back out. */
    fun <T> press(): FiniteAnimationSpec<T> = tween(90)

    fun <T> fade(): FiniteAnimationSpec<T> = tween(FadeMillis)

    /** The picture that stood in for the video gives way to its first frame. */
    fun <T> intoVideo(): FiniteAnimationSpec<T> = tween(IntoVideoMillis)

    const val FadeMillis = 160
    const val IntoVideoMillis = 260

    /** Nobody sees this time pass; it only has to be the same for everything a swipe moves. */
    private const val SwipeMillis = 300

    /** How far a screen that fades in or out is from its full size. */
    const val RecedeScale = 0.92f

    /** The same under a back swipe, which has to be seen to follow the finger. */
    const val SwipeScale = 0.84f

    /** The same vocabulary for Material's sheets, menus and switches. */
    object Scheme : MotionScheme {
        override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = travel()
        override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = settle()
        override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = travel()
        override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = fade()
        override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = fade()
        override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = fade()
    }

    /** A screen opens over the current one. */
    fun AnimatedContentTransitionScope<*>.push(): ContentTransform =
        fadeIn(fade()) + scaleIn(travel(), RecedeScale) togetherWith ExitTransition.KeepUntilTransitionsFinished

    /** The top screen leaves the one below it. */
    fun pop(): ContentTransform =
        EnterTransition.None togetherWith fadeOut(fade()) + scaleOut(back(), RecedeScale)

    /**
     * [pop] under the finger: the page shrinks as one, and only gives way to the one below when most of the swipe is done,
     * so that two pages of text do not lie over each other. Without [scale] it dissolves all the way, to show that it follows.
     */
    fun swipe(scale: Boolean = true): ContentTransform {
        if (!scale) return EnterTransition.None togetherWith fadeOut(followFinger())
        val fade = fadeOut(tween(SwipeMillis, easing = { 1f - ContainerTransform.pageAlpha(1f - it) }))
        return EnterTransition.None togetherWith fade + scaleOut(followFinger(), SwipeScale)
    }

    /** For a transition that a back swipe seeks through: as far along as the finger. */
    fun <T> followFinger(): FiniteAnimationSpec<T> = tween(SwipeMillis, easing = LinearEasing)

    /** Neither screen moves: into and out of video, whose surface cannot scale. */
    fun dissolve(): ContentTransform = fadeIn(fade()) togetherWith fadeOut(fade())

    /** The screens move themselves; both stay until the last one has settled. */
    fun AnimatedContentTransitionScope<*>.held(): ContentTransform =
        EnterTransition.None togetherWith ExitTransition.KeepUntilTransitionsFinished
}
