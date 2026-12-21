// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// Device preferences belong to the display, independently of the signed-in profile.
internal object FoldOptions {
    // Current display policy only. Never persist a rate across screens or launches.
    var animationRate by mutableStateOf(0f)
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
    var lightweight by mutableStateOf(false)
        private set
    // Navigation only. Keep the player's independent motion and opacity settings.
    val simpleDock: Boolean get() = lightweight || (automatic && reduced)
    val animateTabs: Boolean get() = motion && !simpleDock
    val opaqueDock: Boolean get() = simpleDock || solid
    var bottom by mutableStateOf(false)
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
        lightweight = read("lightweight", false)
        bottom = read("bottom", true)
        subtitles = read("subtitles", false)
        automatic = read("automatic", true)
        largeCaptions = read("largeCaptions", false)
        lowCaptions = read("lowCaptions", false)
        clearRim = read("clearRim", true)
        solid = read("solid", false)
        available = true
    }

    fun change(name: String, value: Boolean) {
        when (name) {
            "stillHome" -> stillHome = value
            "roomy" -> roomy = value
            "fixedLabels" -> fixedLabels = value
            "boost" -> boost = value
            "motion" -> motion = value
            "lightweight" -> lightweight = value
            "bottom" -> bottom = value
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
