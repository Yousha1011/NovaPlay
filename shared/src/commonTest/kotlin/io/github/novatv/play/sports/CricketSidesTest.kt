package io.github.novatv.play.sports

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

/** A cricket country's sides followed apart: men's team, A / high-performance, women, U19, others. */
class CricketSidesTest {
    @Test fun eachSideItsKind() {
        val kinds = mapOf(
            "Pakistan" to "Men", "Sri Lanka" to "Men", "West Indies" to "Men",
            "India A" to "A", "Pakistan Shaheens" to "A", "England Lions" to "A", "Ireland Wolves" to "A",
            "Bangladesh High Performance" to "A", "Sri Lanka Emerging" to "A",
            "India Women" to "Women", "India A Women" to "Women",
            "Pakistan U19" to "U19", "England Under-19s" to "U19",
            "Prime Minister's XI" to "Other", "India Legends" to "Other", "Australia Masters" to "Other",
        )
        for ((name, kind) in kinds) assertEquals(kind, Cricket.sideKind(name), name)
        // A team named with "A" inside a word isn't an A side.
        assertEquals("Men", Cricket.sideKind("Afghanistan"))
    }

    @Test fun keysByCountryAndSide() {
        // The men's team keeps the key the single "National team" button used.
        assertEquals("CRICKET|nation:Pakistan", Cricket.nationKey("Pakistan"))
        assertEquals("CRICKET|nation:Pakistan|A", Cricket.nationKey("Pakistan", "A"))
        assertEquals(5, Cricket.nationKeys("Pakistan").size)
    }

    @Test fun oldNationalTeamKeepsEverySideUntilChanged() {
        val old = setOf("CRICKET|nation:Pakistan", "CRICKET|leagues:India")
        val now = Cricket.withSplitNations(old)
        assertTrue(Cricket.nationKeys("Pakistan").all { it in now })
        assertTrue("CRICKET|leagues:India" in now)
        // Once saved split by side, the men's key means the men's team only.
        val split = setOf("CRICKET|nation:Pakistan", Cricket.SIDES_SPLIT)
        assertEquals(split, Cricket.withSplitNations(split))
        assertFalse(Cricket.nationKey("Pakistan", "Women") in Cricket.withSplitNations(split))
    }
}
