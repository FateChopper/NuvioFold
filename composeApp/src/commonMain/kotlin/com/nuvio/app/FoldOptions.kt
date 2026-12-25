// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.app.foldable.dock.FoldDockSide

// Device preferences belong to the display, independently of the signed-in profile.
internal object FoldOptions {
    // Current display policy only. Never persist a rate across screens or launches.
    var animationRate by mutableStateOf(0f)
    // The same for sheets and dialogs over a page: they have windows of their own, without the activity's hint.
    var dialogRate by mutableStateOf(0f)
    var available by mutableStateOf(false)
        private set
    var stillHome by mutableStateOf(false)
        private set
    var roomy by mutableStateOf(false)
        private set
    var fixedLabels by mutableStateOf(false)
        private set
    var boost by mutableStateOf(true)
        private set
    var motion by mutableStateOf(false)
        private set
    /** The page opens from the crease when the device is unfolded, and turns shut on the cover. */
    var unfolding by mutableStateOf(true)
        private set
    var lightweight by mutableStateOf(false)
        private set
    // Navigation only. Keep the player's independent motion and opacity settings.
    // Missed frames never make it opaque: the glass engine only drops the light bending then.
    val simpleDock: Boolean get() = lightweight
    val animateTabs: Boolean get() = motion && !simpleDock
    val opaqueDock: Boolean get() = simpleDock || solid
    /** The hand that holds an open fold. Right until the owner says otherwise. */
    var dockSide by mutableStateOf(FoldDockSide.Right)
        private set
    /** True until the owner has answered which hand they use, on this device. */
    var askForHand by mutableStateOf(false)
        private set
    var subtitles by mutableStateOf(false)
        private set
    var automatic by mutableStateOf(true)
        private set
    var reduced by mutableStateOf(false)
    val useSolidBar: Boolean get() = solid || (automatic && reduced)
    var largeCaptions by mutableStateOf(false)
        private set
    var lowCaptions by mutableStateOf(false)
        private set
    var clearRim by mutableStateOf(true)
        private set
    var solid by mutableStateOf(false)
        private set
    private var persist: (String, Boolean) -> Unit = { _, _ -> }

    fun attach(read: (String, Boolean) -> Boolean, write: (String, Boolean) -> Unit) {
        persist = write
        stillHome = read("stillHome", false)
        roomy = read("roomy", false)
        fixedLabels = read("fixedLabels", false)
        boost = read("boost", true)
        motion = read("motion", true)
        unfolding = read("unfolding", true)
        lightweight = read("lightweight", false)
        // Alpha 8 and older stored "bottom", on by default, so its value says nothing about a choice. It is not read.
        dockSide = when {
            read("dockBottom", false) -> FoldDockSide.Bottom
            read("dockLeft", false) -> FoldDockSide.Left
            else -> FoldDockSide.Right
        }
        askForHand = !read("dockChosen", false)
        subtitles = read("subtitles", false)
        automatic = read("automatic", true)
        largeCaptions = read("largeCaptions", false)
        lowCaptions = read("lowCaptions", false)
        clearRim = read("clearRim", true)
        solid = read("solid", false)
        available = true
    }

    fun chooseDockSide(side: FoldDockSide) {
        dockSide = side
        persist("dockBottom", side == FoldDockSide.Bottom)
        persist("dockLeft", side == FoldDockSide.Left)
    }

    fun finishAskingForHand() {
        askForHand = false
        persist("dockChosen", true)
    }

    fun change(name: String, value: Boolean) {
        when (name) {
            "stillHome" -> stillHome = value
            "roomy" -> roomy = value
            "fixedLabels" -> fixedLabels = value
            "boost" -> boost = value
            "motion" -> motion = value
            "unfolding" -> unfolding = value
            "lightweight" -> lightweight = value
            "subtitles" -> subtitles = value
            "automatic" -> automatic = value
            "largeCaptions" -> largeCaptions = value
            "lowCaptions" -> lowCaptions = value
            "clearRim" -> clearRim = value
            "solid" -> solid = value
            else -> return
        }
        persist(name, value)
    }
}
