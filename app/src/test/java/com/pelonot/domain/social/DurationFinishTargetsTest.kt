package com.pelonot.domain.social

import com.pelonot.domain.identity.Avatar
import com.pelonot.domain.model.LiveLeaderboard
import com.pelonot.domain.model.RivalTrace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DurationFinishTargetsTest {
    @Test
    fun `401 at minute 29 still chases a 420 final best`() {
        val tom = DurationFinishTarget(null, "tom", "Tom", 420.0, false)
        val chase = DurationFinishTargets.chases(listOf(tom), 401.0, 1740, 1800).single()

        assertEquals("Tom", chase.target.name)
        assertEquals(19.0, chase.remainingKj, 0.001)
        assertEquals(60, chase.remainingSec)
        assertFalse(chase.passed)
    }

    @Test
    fun `own best and nearest other final best both stay visible`() {
        val own = DurationFinishTarget(1, "you", "You", 410.0, true)
        val tom = DurationFinishTarget(null, "tom", "Tom", 420.0, false)
        val alex = DurationFinishTarget(null, "alex", "Alex", 500.0, false)

        val chases = DurationFinishTargets.chases(listOf(alex, own, tom), 401.0, 1740, 1800)
        assertEquals(listOf("You", "Tom"), chases.map { it.target.name })
        assertEquals(9.0, chases[0].remainingKj, 0.001)
        assertEquals(19.0, chases[1].remainingKj, 0.001)
        assertTrue(DurationFinishTargets.chases(listOf(tom), 421.0, 1740, 1800).single().passed)
    }

    @Test
    fun `same account on two bikes has one target with the higher total`() {
        val local = DurationFinishTarget(2, "tom", "Tom", 400.0, false, 380.0)
        val remote = DurationFinishTarget(null, "tom", "Tom", 420.0, false, 360.0)
        val merged = DurationFinishTargets.merge(listOf(local), listOf(remote))
        assertEquals(1, merged.size)
        assertEquals(2, merged.single().localUserId)
        assertEquals(420.0, merged.single().bestKj, 0.001)
        assertEquals(380.0, merged.single().classBestKj!!, 0.001)
    }

    @Test
    fun `toPacedGhosts turns cloud friend into as-it-stands leaderboard ghost and skips duplicates`() {
        val localTom = LiveLeaderboard.Ghost(
            name = "Tom",
            trace = RivalTrace(listOf(0 to 0.0, 1200 to 210.0)),
            kind = GhostKind.Human,
            identity = RaceIdentity(2, "Tom", Avatar.defaultFor(2), level = null, ftpWatts = 220)
        )
        val localOwnBest = LiveLeaderboard.Ghost(
            name = "20m best",
            trace = RivalTrace(listOf(0 to 0.0, 1200 to 180.0)),
            kind = GhostKind.YourBest
        )
        val targets = listOf(
            DurationFinishTarget(1, "simon", "Simon", 180.0, isYou = true),
            DurationFinishTarget(2, "tom", "Tom", 210.0, isYou = false),
            DurationFinishTarget(null, "alex-acct", "Alex", 240.0, isYou = false)
        )

        val paced = DurationFinishTargets.toPacedGhosts(
            targets = targets,
            durationSec = 1200,
            existing = listOf(localTom, localOwnBest)
        )

        assertEquals(1, paced.size)
        val alex = paced.single()
        assertEquals("Alex", alex.name)
        assertEquals("20M BEST", alex.subtitle)
        assertEquals(GhostKind.Human, alex.kind)
        assertNotNull(alex.identity)
        assertNull(alex.identity?.level)
        // Halfway through a 20-min ride, a 240 kJ best stands at 120 kJ.
        assertEquals(120.0, alex.trace.valueAt(600)!!, 0.5)
    }
}
