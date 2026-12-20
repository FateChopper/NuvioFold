// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// Device preferences belong to the display, independently of the signed-in profile.
internal object FoldOptions {
    var available by mutableStateOf(false)
        private set
    var boost by mutableStateOf(true)
        private set
    var motion by mutableStateOf(false)
        private set
    var bottom by mutableStateOf(false)
        private set
    var subtitles by mutableStateOf(false)
        private set
    var solid by mutableStateOf(false)
        private set
    private var persist: (String, Boolean) -> Unit = { _, _ -> }

    fun attach(read: (String, Boolean) -> Boolean, write: (String, Boolean) -> Unit) {
        persist = write
        boost = read("boost", true)
        motion = read("motion", true)
        bottom = read("bottom", true)
        subtitles = read("subtitles", false)
        solid = read("solid", false)
        available = true
    }

    fun change(name: String, value: Boolean) {
        when (name) {
            "boost" -> boost = value
            "motion" -> motion = value
            "bottom" -> bottom = value
            "subtitles" -> subtitles = value
            "solid" -> solid = value
            else -> return
        }
        persist(name, value)
    }
}
