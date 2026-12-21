// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app.features.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope

// The common controls also build on platforms without an Android shader.
internal interface PlayerLens {
    fun draw(layer: DrawScope, point: Offset, pressure: Float, selected: Boolean): Boolean
    companion object {
        var factory: (() -> PlayerLens?)? = null
    }
}
