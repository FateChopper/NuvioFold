package com.nuvio.app.features.profiles

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionOnScreen
import com.nuvio.app.core.ui.posterLiftSource
import com.nuvio.app.core.ui.rememberPosterLiftSource
import com.nuvio.app.foldable.motion.AvatarHandover
import com.nuvio.app.foldable.motion.AvatarSize
import com.nuvio.app.foldable.motion.LocalLaunchHandoff

/** The launch screen for a profile chosen in the dock's switcher: only its avatar, which sets off [from] there. */
@Composable
internal fun SwitchedAvatar(profile: NuvioProfile, from: Rect) {
    val handoff = LocalLaunchHandoff.current
    val avatar = rememberPosterLiftSource(key = null)
    AvatarHandover(avatar, chosen = true)
    var middle by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier = Modifier.fillMaxSize().onPlaced {
            middle = it.positionInRoot() + Offset(it.size.width / 2f, it.size.height / 2f)
            handoff?.origin = from.translate(it.positionInRoot() - it.positionOnScreen())
        },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(AvatarSize).graphicsLayer {
            // Where it was in the switcher, until it is taken from here.
            val origin = handoff?.origin ?: return@graphicsLayer
            scaleX = origin.width / size.width
            scaleY = scaleX
            translationX = origin.center.x - middle.x
            translationY = origin.center.y - middle.y
        }.posterLiftSource(avatar), Alignment.Center) { ProfileAvatar(profile) }
    }
}
