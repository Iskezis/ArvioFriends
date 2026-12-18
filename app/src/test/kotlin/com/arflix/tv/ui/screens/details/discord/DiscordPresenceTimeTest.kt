package com.arflix.tv.ui.screens.details.discord

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscordPresenceTimeTest {

    @Test
    fun `episode with known duration sets start and end for the progress bar`() {
        val nowMs = 1_700_000_000_000L
        val time = discordPresenceTime(
            nowMs = nowMs,
            progressMs = 120_000L,
            durationMs = 2_700_000L
        )

        assertEquals(1_699_999_880L, time.startSeconds)
        assertEquals(1_699_999_880L + 2_700L, time.endSeconds)
    }

    @Test
    fun `end is start plus full duration regardless of current position`() {
        val nowMs = 1_700_000_000_000L
        val early = discordPresenceTime(nowMs, 10_000L, 1_500_000L)
        val late = discordPresenceTime(nowMs, 1_200_000L, 1_500_000L)

        assertEquals(1_500L, early.endSeconds - early.startSeconds)
        assertEquals(1_500L, late.endSeconds - late.startSeconds)
        assertTrue(early.startSeconds > late.startSeconds)
    }

    @Test
    fun `live stream without duration keeps elapsed only`() {
        val time = discordPresenceTime(
            nowMs = 1_700_000_000_000L,
            progressMs = 5_000L,
            durationMs = 0L
        )

        assertEquals(1_699_999_995L, time.startSeconds)
        assertEquals(0L, time.endSeconds)
    }

    @Test
    fun `negative position is clamped to zero`() {
        val time = discordPresenceTime(
            nowMs = 1_700_000_000_000L,
            progressMs = -5_000L,
            durationMs = 60_000L
        )

        assertEquals(1_700_000_000L, time.startSeconds)
        assertEquals(1_700_000_060L, time.endSeconds)
    }

    @Test
    fun `sub-second duration still produces a valid one second end`() {
        val time = discordPresenceTime(
            nowMs = 1_700_000_000_000L,
            progressMs = 0L,
            durationMs = 400L
        )

        assertEquals(1_700_000_000L, time.startSeconds)
        assertEquals(1_700_000_001L, time.endSeconds)
    }

    @Test
    fun `start is never below one`() {
        val time = discordPresenceTime(
            nowMs = 500L,
            progressMs = 10_000L,
            durationMs = 60_000L
        )

        assertEquals(1L, time.startSeconds)
        assertEquals(61L, time.endSeconds)
    }
}
