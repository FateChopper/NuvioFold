// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app

fun main() {
    val p = EffectsPolicy()
    var now = 0L
    fun frames(n: Int, slow: Int, budget: Long = 8_333_333L) {
        repeat(n) { i ->
            now += 9
            p.sample(now, if (i < slow) 12_000_000L else 7_000_000L, budget)
        }
    }
    frames(120,120,16_666_666L)
    check(!p.pending)
    frames(60,15)
    check(!p.pending)
    frames(60,14)
    frames(60,15)
    check(!p.pending)
    now += 2000
    frames(60,60)
    check(!p.pending)
    frames(60,15)
    check(p.pending)
    check(!p.canApply(now+1400,now,true))
    check(!p.canApply(now+1399,now,false))
    check(p.canApply(now+1400,now,false))
    p.clear()
    repeat(120) { p.sample(++now, 40_000_000L, -1L) }
    check(!p.pending)
    frames(120,120)
    check(p.pending)
    p.clear()
    check(!p.pending && !p.canApply(now+5000,now,false))
    fun stalled(n: Int) = repeat(n) {
        now += 65L
        p.sample(now, 65_000_000L, 16_666_667L)
    }
    stalled(7)
    check(!p.pending)
    now += 800L
    stalled(7)
    check(!p.pending)
    frames(1, 0)
    stalled(7)
    check(!p.pending)
    stalled(1)
    check(p.pending && !p.canApply(now+1700,now,true))
    check(!p.canApply(now+1000,now,false) && p.canApply(now+1400,now,false))
    println("Adaptive navigation checks passed for 60 and 120 Hz, slow frames, gaps, idle time and reset.")
}
