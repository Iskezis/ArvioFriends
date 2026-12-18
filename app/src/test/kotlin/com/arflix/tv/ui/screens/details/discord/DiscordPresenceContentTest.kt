package com.arflix.tv.ui.screens.details.discord

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiscordPresenceContentTest {

    @Test
    fun `default mode uses Arvio and shows media and episode`() {
        val content = discordPresenceContent(
            mode = DiscordActivityNameMode.DEFAULT,
            customName = "Meu nome",
            title = "Breaking Bad",
            isSeries = true,
            episodeNumber = 2,
            progressMs = 50_000L,
            durationMs = 100_000L
        )

        assertEquals("Arvio", content.activityName)
        assertEquals("Breaking Bad", content.details)
        assertEquals("Episódio 2", content.state)
    }

    @Test
    fun `default mode for a movie uses the title and progress state`() {
        val content = discordPresenceContent(
            mode = DiscordActivityNameMode.DEFAULT,
            customName = "",
            title = "Inception",
            isSeries = false,
            episodeNumber = null,
            progressMs = 10_000L,
            durationMs = 100_000L
        )

        assertEquals("Arvio", content.activityName)
        assertEquals("Inception", content.details)
        assertEquals("No início...", content.state)
    }

    @Test
    fun `media mode uses the title as activity name, episode as details and progress as state`() {
        val content = discordPresenceContent(
            mode = DiscordActivityNameMode.MEDIA,
            customName = "",
            title = "Breaking Bad",
            isSeries = true,
            episodeNumber = 2,
            progressMs = 50_000L,
            durationMs = 100_000L
        )

        assertEquals("Breaking Bad", content.activityName)
        assertEquals("Episódio 2", content.details)
        assertEquals("Na metade...", content.state)
    }

    @Test
    fun `media mode for a movie uses Filme as details and progress as state`() {
        val content = discordPresenceContent(
            mode = DiscordActivityNameMode.MEDIA,
            customName = "",
            title = "Inception",
            isSeries = false,
            episodeNumber = null,
            progressMs = 90_000L,
            durationMs = 100_000L
        )

        assertEquals("Inception", content.activityName)
        assertEquals("Filme", content.details)
        assertEquals("Quase terminando...", content.state)
    }

    @Test
    fun `media mode without an episode number still labels the episode`() {
        val content = discordPresenceContent(
            mode = DiscordActivityNameMode.MEDIA,
            customName = "",
            title = "Breaking Bad",
            isSeries = true,
            episodeNumber = null,
            progressMs = 0L,
            durationMs = 100_000L
        )

        assertEquals("Episódio", content.details)
        assertEquals("No início...", content.state)
    }

    @Test
    fun `default mode without an episode number still labels the episode`() {
        val content = discordPresenceContent(
            mode = DiscordActivityNameMode.DEFAULT,
            customName = "",
            title = "Breaking Bad",
            isSeries = true,
            episodeNumber = null,
            progressMs = 0L,
            durationMs = 100_000L
        )

        assertEquals("Episódio", content.state)
    }

    @Test
    fun `custom mode uses custom name and keeps media and episode`() {
        val content = discordPresenceContent(
            mode = DiscordActivityNameMode.CUSTOM,
            customName = "No ArvioPlus",
            title = "Breaking Bad",
            isSeries = true,
            episodeNumber = 2,
            progressMs = 10_000L,
            durationMs = 100_000L
        )

        assertEquals("No ArvioPlus", content.activityName)
        assertEquals("Breaking Bad", content.details)
        assertEquals("Episódio 2", content.state)
    }

    @Test
    fun `custom mode strips a leading Assistindo verb`() {
        assertEquals("no ArvioPlus", discordCustomActivityName("Assistindo no ArvioPlus"))
        assertEquals("ArvioPlus", discordCustomActivityName("assistindo ArvioPlus"))
        assertEquals("Arvio", discordCustomActivityName("Assistindo"))
        assertEquals("Arvio", discordCustomActivityName("  Assistindo  "))
    }

    @Test
    fun `blank custom name falls back to Arvio`() {
        val content = discordPresenceContent(
            mode = DiscordActivityNameMode.CUSTOM,
            customName = "   ",
            title = "Breaking Bad",
            isSeries = true,
            episodeNumber = 1,
            progressMs = 0L,
            durationMs = 0L
        )

        assertEquals("Arvio", content.activityName)
        assertEquals("Episódio 1", content.state)
    }

    @Test
    fun `custom name is trimmed and capped`() {
        val longName = "  " + "a".repeat(DISCORD_ACTIVITY_NAME_MAX_LENGTH + 10) + "  "
        val content = discordPresenceContent(
            mode = DiscordActivityNameMode.CUSTOM,
            customName = longName,
            title = "Breaking Bad",
            isSeries = true,
            episodeNumber = 1,
            progressMs = 0L,
            durationMs = 0L
        )

        assertEquals(DISCORD_ACTIVITY_NAME_MAX_LENGTH, content.activityName?.length)
    }

    @Test
    fun `media title is capped in the activity name and details`() {
        val longTitle = "a".repeat(DISCORD_ACTIVITY_NAME_MAX_LENGTH + 10)
        val content = discordPresenceContent(
            mode = DiscordActivityNameMode.MEDIA,
            customName = "",
            title = longTitle,
            isSeries = false,
            episodeNumber = null,
            progressMs = 0L,
            durationMs = 100_000L
        )

        assertEquals(DISCORD_ACTIVITY_NAME_MAX_LENGTH, content.activityName?.length)
        assertEquals("Filme", content.details)
    }

    @Test
    fun `blank title falls back to Arvio`() {
        val content = discordPresenceContent(
            mode = DiscordActivityNameMode.DEFAULT,
            customName = "",
            title = "   ",
            isSeries = false,
            episodeNumber = null,
            progressMs = 0L,
            durationMs = 0L
        )

        assertEquals("Arvio", content.activityName)
        assertEquals("Arvio", content.details)
        assertNull(content.state)
    }

    @Test
    fun `unknown duration drops the progress state`() {
        val content = discordPresenceContent(
            mode = DiscordActivityNameMode.MEDIA,
            customName = "",
            title = "Inception",
            isSeries = false,
            episodeNumber = null,
            progressMs = 5_000L,
            durationMs = 0L
        )

        assertNull(content.state)
    }

    @Test
    fun `asset url keeps external images and shrinks tmdb images for Discord`() {
        assertEquals("", discordAssetUrl(null))
        assertEquals("", discordAssetUrl("   "))
        assertEquals(
            "https://image.tmdb.org/t/p/w500/poster.jpg",
            discordAssetUrl("https://image.tmdb.org/t/p/w780/poster.jpg")
        )
        assertEquals(
            "https://image.tmdb.org/t/p/w780/backdrop.jpg",
            discordAssetUrl("https://image.tmdb.org/t/p/original/backdrop.jpg")
        )
        assertEquals(
            "https://image.tmdb.org/t/p/w780/backdrop.jpg",
            discordAssetUrl("https://image.tmdb.org/t/p/w1280/backdrop.jpg")
        )
        assertEquals(
            "https://image.tmdb.org/t/p/w500/poster.jpg",
            discordAssetUrl("http://image.tmdb.org/t/p/w780/poster.jpg")
        )
        assertEquals(
            "https://cdn.example.com/art.jpg",
            discordAssetUrl(" https://cdn.example.com/art.jpg ")
        )
    }

    @Test
    fun `progress state covers start, middle and end`() {
        assertEquals("No início...", discordProgressState(0L, 100_000L))
        assertEquals("No início...", discordProgressState(30_000L, 100_000L))
        assertEquals("Na metade...", discordProgressState(34_000L, 100_000L))
        assertEquals("Na metade...", discordProgressState(50_000L, 100_000L))
        assertEquals("Na metade...", discordProgressState(66_000L, 100_000L))
        assertEquals("Quase terminando...", discordProgressState(67_000L, 100_000L))
        assertEquals("Quase terminando...", discordProgressState(100_000L, 100_000L))
    }

    @Test
    fun `progress state clamps negative and oversized positions`() {
        assertEquals("No início...", discordProgressState(-5_000L, 100_000L))
        assertEquals("Quase terminando...", discordProgressState(250_000L, 100_000L))
    }

    @Test
    fun `progress state is null without a known duration`() {
        assertNull(discordProgressState(5_000L, 0L))
        assertNull(discordProgressState(5_000L, -1L))
    }

    @Test
    fun `unknown stored mode falls back to default`() {
        assertEquals(DiscordActivityNameMode.DEFAULT, DiscordActivityNameMode.fromStorage(null))
        assertEquals(DiscordActivityNameMode.DEFAULT, DiscordActivityNameMode.fromStorage("bogus"))
        assertEquals(DiscordActivityNameMode.MEDIA, DiscordActivityNameMode.fromStorage("media"))
        assertEquals(DiscordActivityNameMode.CUSTOM, DiscordActivityNameMode.fromStorage("custom"))
    }
}
