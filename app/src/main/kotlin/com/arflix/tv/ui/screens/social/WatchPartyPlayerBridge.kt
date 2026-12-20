package com.arflix.tv.ui.screens.social

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.arflix.tv.data.model.MediaType
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs

private fun partyItemMatches(item: PartyQueueItem?, mediaType: MediaType, mediaId: Int, season: Int?, episode: Int?): Boolean {
    if (item == null) return false
    if (item.mediaType != mediaType || item.mediaId != mediaId) return false
    return if (item.mediaType == MediaType.TV) item.season == season && item.episode == episode else true
}

/**
 * Connects the ExoPlayer to the active watch party. The host publishes its position and
 * advances the queue when an item ends; guests follow the latest host sync.
 */
@Composable
fun WatchPartyPlayerBridge(
    exoPlayer: ExoPlayer,
    isPlaying: Boolean,
    mediaType: MediaType,
    mediaId: Int,
    seasonNumber: Int?,
    episodeNumber: Int?,
) {
    val context = LocalContext.current
    val session = remember(context) {
        EntryPointAccessors.fromApplication(context.applicationContext, WatchPartyEntryPoint::class.java).watchPartySession()
    }
    val room by session.room.collectAsStateWithLifecycle()
    val matches = partyItemMatches(room?.currentItem, mediaType, mediaId, seasonNumber, episodeNumber)
    val active = room != null && (room?.status == PartyStatus.PLAYING || room?.status == PartyStatus.PAUSED)

    // Host: publish playback and local progress; advance queue at the end of the item.
    LaunchedEffect(active, matches, room?.currentItem?.key, room?.status) {
        if (!active || !matches) return@LaunchedEffect
        var lastEndedKey: String? = null
        while (isActive) {
            val current = session.room.value ?: break
            val item = current.currentItem ?: break
            val stillMatches = partyItemMatches(item, mediaType, mediaId, seasonNumber, episodeNumber)
            if (stillMatches && current.status != PartyStatus.LOBBY && current.status != PartyStatus.ENDED) {
                val duration = exoPlayer.duration.takeIf { it > 0L } ?: 0L
                val position = exoPlayer.currentPosition.coerceAtLeast(0L)
                session.savePositionMs(item.key, position, duration)
                if (session.isHostNow) {
                    session.publishHostPlayback(position, exoPlayer.isPlaying, duration)
                    if (exoPlayer.playbackState == Player.STATE_ENDED && lastEndedKey != item.key) {
                        lastEndedKey = item.key
                        session.hostAdvance(duration)
                        break
                    }
                }
            }
            delay(2_000L)
        }
    }

    // Guest: mirror the host's authoritative position and play state.
    LaunchedEffect(room?.currentIndex, room?.positionUpdatedAt, room?.status, matches, isPlaying) {
        val current = room ?: return@LaunchedEffect
        if (session.isHostNow || !matches) return@LaunchedEffect
        if (current.status == PartyStatus.ENDED) {
            if (exoPlayer.isPlaying) exoPlayer.pause()
            return@LaunchedEffect
        }
        if (current.status != PartyStatus.PLAYING && current.status != PartyStatus.PAUSED) return@LaunchedEffect
        val playing = current.status == PartyStatus.PLAYING && current.isPlaying
        val elapsed = if (playing) {
            (System.currentTimeMillis() - current.positionUpdatedAt).coerceIn(0L, 15 * 60_000L)
        } else 0L
        val target = (current.positionMs + elapsed).coerceAtLeast(0L)
        if (abs(exoPlayer.currentPosition - target) > 2_500L) {
            runCatching { exoPlayer.seekTo(target) }
        }
        if (exoPlayer.playWhenReady != playing) {
            exoPlayer.playWhenReady = playing
        }
    }
}
