package com.arflix.tv.ui.screens.details.discord

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiscordPresenceContentTest {

    private val episode = "S1E2 - O episódio"

    @Test
    fun `default mode keeps app name and shows media and episode`() {
        val content = discordPresenceContent(
            mode = DiscordActivityNameMode.DEFAULT,
            customName = "Meu nome",
            title = "Breaking Bad",
            episodeLabel = episode
        )

        assertNull(content.activityName)
        assertEquals("Breaking Bad", content.details)
        assertEquals(episode, content.state)
    }

    @Test
    fun `media mode uses Assistindo plus title and episode as details`() {
        val content = discordPresenceContent(
            mode = DiscordActivityNameMode.MEDIA,
            customName = "",
            title = "Breaking Bad",
            episodeLabel = episode
        )

        assertEquals("Assistindo Breaking Bad", content.activityName)
        assertEquals(episode, content.details)
        assertNull(content.state)
    }

    @Test
    fun `media mode for a movie uses movie title in activity name`() {
        val content = discordPresenceContent(
            mode = DiscordActivityNameMode.MEDIA,
            customName = "",
            title = "Inception",
            episodeLabel = ""
        )

        assertEquals("Assistindo Inception", content.activityName)
        assertNull(content.details)
        assertNull(content.state)
    }

    @Test
    fun `custom mode uses custom name and keeps media and episode`() {
        val content = discordPresenceContent(
            mode = DiscordActivityNameMode.CUSTOM,
            customName = "No ArvioPlus",
            title = "Breaking Bad",
            episodeLabel = episode
        )

        assertEquals("No ArvioPlus", content.activityName)
        assertEquals("Breaking Bad", content.details)
        assertEquals(episode, content.state)
    }

    @Test
    fun `blank custom name falls back to ARVIO`() {
        val content = discordPresenceContent(
            mode = DiscordActivityNameMode.CUSTOM,
            customName = "   ",
            title = "Breaking Bad",
            episodeLabel = ""
        )

        assertEquals("ARVIO", content.activityName)
    }

    @Test
    fun `custom name is trimmed and capped`() {
        val longName = "  " + "a".repeat(DISCORD_ACTIVITY_NAME_MAX_LENGTH + 10) + "  "
        val content = discordPresenceContent(
            mode = DiscordActivityNameMode.CUSTOM,
            customName = longName,
            title = "Breaking Bad",
            episodeLabel = ""
        )

        assertEquals(DISCORD_ACTIVITY_NAME_MAX_LENGTH, content.activityName?.length)
    }

    @Test
    fun `blank episode is dropped from state`() {
        val content = discordPresenceContent(
            mode = DiscordActivityNameMode.DEFAULT,
            customName = "",
            title = "Inception",
            episodeLabel = "   "
        )

        assertNull(content.state)
    }

    @Test
    fun `unknown stored mode falls back to default`() {
        assertEquals(DiscordActivityNameMode.DEFAULT, DiscordActivityNameMode.fromStorage(null))
        assertEquals(DiscordActivityNameMode.DEFAULT, DiscordActivityNameMode.fromStorage("bogus"))
        assertEquals(DiscordActivityNameMode.MEDIA, DiscordActivityNameMode.fromStorage("media"))
        assertEquals(DiscordActivityNameMode.CUSTOM, DiscordActivityNameMode.fromStorage("custom"))
    }
}
