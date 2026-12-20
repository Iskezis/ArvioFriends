package com.arflix.tv.ui.screens.social

import com.arflix.tv.data.model.MediaType
import java.io.Serializable

/** How a room plays its queue: one title, or a marathon playlist. */
enum class PartyKind { SOLO, MARATHON }

/** What a member may do inside a room. The host is the room creator. */
enum class PartyRole { HOST, DIRECTOR, SPECTATOR }

enum class PartyStatus { LOBBY, PLAYING, PAUSED, ENDED }

/** One movie or episode in a room queue. [key] is stable and also keys saved progress. */
data class PartyQueueItem(
    val key: String,
    val mediaType: MediaType,
    val mediaId: Int,
    val title: String,
    val subtitle: String = "",
    val poster: String? = null,
    val year: Int = 0,
    val season: Int? = null,
    val episode: Int? = null,
    val addedBy: String = "",
) : Serializable

data class PartyMember(
    val id: String,
    val name: String,
    val role: PartyRole = PartyRole.SPECTATOR,
    val joinedAt: Long = 0L,
)

/** Host-owned room snapshot. Guests only ever copy what the host broadcasts. */
data class PartyRoomState(
    val code: String = "",
    val kind: PartyKind = PartyKind.SOLO,
    val capacity: Int = 2,
    val hostId: String = "",
    val members: List<PartyMember> = emptyList(),
    val queue: List<PartyQueueItem> = emptyList(),
    val status: PartyStatus = PartyStatus.LOBBY,
    val currentIndex: Int = 0,
    val positionMs: Long = 0L,
    val isPlaying: Boolean = false,
    val positionUpdatedAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    val currentItem: PartyQueueItem?
        get() = queue.getOrNull(currentIndex)

    val isFull: Boolean
        get() = members.size >= capacity
}

data class PartyPlaybackRequest(
    val nonce: Long,
    val item: PartyQueueItem,
    val positionMs: Long,
)

enum class PartyConnection { IDLE, CONNECTING, CONNECTED, RECONNECTING, ERROR }
