package com.nuvio.app.features.livetv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveTvGuideTest {
    private val hour = 3_600_000L
    private val now = 1_800_000_000_000L
    private fun channel(name: String, guideId: String? = null) = LiveTvChannel(id = name, name = name, streamUrl = "http://tv.test/$name", guideId = guideId)

    @Test
    fun readsTimesWithAndWithoutAZone() {
        assertEquals(1_798_144_200_000L, parseGuideTime("20261224203000 +0000"))
        assertEquals(parseGuideTime("20261224203000 +0000"), parseGuideTime("20261224213000 +0100"))
        assertEquals(parseGuideTime("20261224203000 +0000"), parseGuideTime("20261224150000 -0530"))
        assertEquals(parseGuideTime("20261224203000"), parseGuideTime("202612242030"))
        assertEquals(0L, parseGuideTime("19700101000000"))
        assertNull(parseGuideTime("tomorrow"))
        assertNull(parseGuideTime("20261324203000"))
    }

    @Test
    fun findsNowAndNextByIdOrByName() {
        val byId = channel("One", guideId = "ONE.test")
        val byName = channel("Channel Two FHD")
        val builder = LiveTvGuideBuilder(listOf(byId, byName), now)
        builder.channel("two.test", "Channel Two")
        builder.channel("three.test", "Channel Three")
        assertTrue(builder.wants("one.TEST"))
        assertTrue(builder.wants("two.test"))
        assertFalse(builder.wants("three.test"))
        builder.programme("one.test", "Later", now + hour, now + 2 * hour)
        builder.programme("one.test", "Now", now - hour, now + hour)
        builder.programme("one.test", "Over", now - 2 * hour, now - hour)
        builder.programme("two.test", "Two now", now, now + hour)
        val guide = builder.build()
        assertEquals("Now", guide.nowOn(byId, now)?.title)
        assertEquals(0.5f, guide.nowOn(byId, now)?.progress(now))
        assertEquals("Later", guide.nextOn(byId, now)?.title)
        assertEquals("Two now", guide.nowOn(byName, now)?.title)
        assertNull(guide.nextOn(byName, now))
        assertEquals(2, guide.programmesFor(byId).size)
    }

    @Test
    fun aSecondGuideOnlyFillsGaps() {
        val one = channel("One", guideId = "1")
        val two = channel("Two", guideId = "2")
        fun guide(vararg titles: Pair<String, String>) = LiveTvGuideBuilder(listOf(one, two), now)
            .apply { titles.forEach { (id, title) -> programme(id, title, now, now + hour) } }.build()
        val both = guide("1" to "First") + guide("1" to "Other", "2" to "Second")
        assertEquals("First", both.nowOn(one, now)?.title)
        assertEquals("Second", both.nowOn(two, now)?.title)
    }
}
