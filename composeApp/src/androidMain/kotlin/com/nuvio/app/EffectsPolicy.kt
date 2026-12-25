// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app

/** Session-local frame counters. Never persist observations or lower the refresh rate. */
internal class EffectsPolicy {
    private var severeRun = 0
    private var samples = 0
    private var misses = 0
    private var slowWindows = 0
    private var lastFrame = -1L
    var pending = false
        private set

    fun clear() {
        severeRun = 0
        samples = 0
        misses = 0
        slowWindows = 0
        lastFrame = -1L
        pending = false
    }

    // Ignore first draws, missing vendor metrics and isolated interruptions.
    fun sample(nowMs: Long, renderNs: Long, budgetNs: Long) {
        if (pending || renderNs <= 0L || budgetNs <= 0L) return
        if (lastFrame >= 0L && nowMs - lastFrame > 750L) clear()
        lastFrame = nowMs
        // A very slow renderer may never produce 120 frames before the
        // observer goes idle. Require a continuous run of severe misses.
        severeRun = if (renderNs / budgetNs >= 3L) severeRun + 1 else 0
        if (severeRun >= 8) {
            pending = true
            return
        }
        samples++
        if (renderNs > budgetNs) misses++
        if (samples == 60) {
            slowWindows = if (misses >= 15) slowWindows + 1 else 0
            pending = slowWindows >= 2
            samples = 0
            misses = 0
        }
    }

    fun canApply(nowMs: Long, lastInputMs: Long, touching: Boolean): Boolean =
        pending && !touching && nowMs - lastInputMs >= 1400L
}
