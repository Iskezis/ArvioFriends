package com.arflix.tv.ui.screens.social

import android.content.Context
import android.util.Log
import com.arflix.tv.data.model.MediaType
import com.arflix.tv.util.Constants
import com.google.gson.Gson
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A watch-party room transported over a public Supabase Realtime broadcast channel.
 * The host owns the room snapshot; guests only mirror it. No database table is needed.
 */
@Singleton
class WatchPartySession @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    companion object {
        private const val TAG = "WatchParty"
        private const val HEARTBEAT_MS = 25_000L
        private const val RECONNECT_DELAY_MS = 3_000L
        private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        /** True while a party player is the source of truth; disables the app's own auto-next. */
        @Volatile var partyPlaybackActive: Boolean = false
        fun isValidCode(code: String): Boolean =
            code.length == 6 && code.all { it in 'A'..'Z' || it in '0'..'9' }
    }

    private val gson = Gson()
    private val progressPrefs = context.getSharedPreferences("watch_party_progress", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    private val _room = MutableStateFlow<PartyRoomState?>(null)
    val room: StateFlow<PartyRoomState?> = _room.asStateFlow()
    private val _connection = MutableStateFlow(PartyConnection.IDLE)
    val connection: StateFlow<PartyConnection> = _connection.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    private val _playbackRequest = MutableStateFlow<PartyPlaybackRequest?>(null)
    val playbackRequest: StateFlow<PartyPlaybackRequest?> = _playbackRequest.asStateFlow()

    private val memberId: String = UUID.randomUUID().toString()
    private var displayName: String = "Convidado"
    private var isHost = false
    private var code: String = ""
    private var topic: String = ""
    private var socket: WebSocket? = null
    private var joined = false
    private var manualClose = false
    private var connecting = false
    private var heartbeatJob: Job? = null
    private var reconnectJob: Job? = null
    private var refCounter = 0
    private var nonceCounter = 0L
    private var lastRequestedKey: String? = null

    val isHostNow: Boolean get() = isHost
    val myId: String get() = memberId

    // ---- Progress reservation -------------------------------------------------------------

    fun savedPositionMs(itemKey: String): Long =
        progressPrefs.getLong("pos:$itemKey", 0L).coerceAtLeast(0L)

    fun savePositionMs(itemKey: String, positionMs: Long, durationMs: Long = 0L) {
        if (itemKey.isBlank()) return
        val save = if (durationMs > 0L && positionMs >= durationMs - 5_000L) 0L else positionMs.coerceAtLeast(0L)
        progressPrefs.edit().putLong("pos:$itemKey", save).apply()
    }

    // ---- Lifecycle ------------------------------------------------------------------------

    fun createRoom(kind: PartyKind, capacity: Int, queue: List<PartyQueueItem>, name: String) {
        resetState()
        displayName = name.ifBlank { "Convidado" }
        isHost = true
        code = generateCode()
        topic = "realtime:arvio_party_$code"
        val now = System.currentTimeMillis()
        _room.value = PartyRoomState(
            code = code,
            kind = kind,
            capacity = capacity.coerceIn(2, 5),
            hostId = memberId,
            members = listOf(PartyMember(memberId, displayName, PartyRole.HOST, now)),
            queue = queue,
            status = PartyStatus.LOBBY,
            updatedAt = now,
        )
        connect()
    }

    fun joinRoom(rawCode: String, name: String): Boolean {
        val normalized = rawCode.uppercase().filter { it.isLetterOrDigit() }
        if (!isValidCode(normalized)) {
            _error.value = "Código inválido. Use 6 letras ou números."
            return false
        }
        resetState()
        displayName = name.ifBlank { "Convidado" }
        isHost = false
        code = normalized
        topic = "realtime:arvio_party_$code"
        connect()
        return true
    }

    fun leaveRoom() {
        val current = _room.value
        if (current != null && _connection.value == PartyConnection.CONNECTED) {
            if (isHost) {
                broadcast("ended", JSONObject())
            } else {
                broadcast("leave", JSONObject().put("memberId", memberId))
            }
        }
        manualClose = true
        closeSocket()
        _room.value = null
        _connection.value = PartyConnection.IDLE
        _playbackRequest.value = null
        lastRequestedKey = null
        partyPlaybackActive = false
        isHost = false
        code = ""
        topic = ""
    }

    fun clearError() {
        _error.value = null
    }

    private fun resetState() {
        manualClose = true
        closeSocket()
        _error.value = null
        _room.value = null
        _playbackRequest.value = null
        _connection.value = PartyConnection.IDLE
        lastRequestedKey = null
        isHost = false
        joined = false
        connecting = false
    }

    private fun generateCode(): String = buildString {
        repeat(6) { append(ALPHABET.random()) }
    }

    // ---- Realtime -------------------------------------------------------------------------

    private fun connect() {
        if (connecting) return
        manualClose = false
        connecting = true
        joined = false
        _connection.value = if (_room.value == null) PartyConnection.CONNECTING else PartyConnection.CONNECTING
        val base = Constants.SUPABASE_URL.replace("https://", "wss://").replace("http://", "ws://")
        val url = "$base/realtime/v1/websocket?apikey=${Constants.SUPABASE_ANON_KEY}&vsn=1.0.0"
        val request = Request.Builder().url(url).build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                scope.launch {
                    joinChannel(webSocket)
                    if (isHost) broadcastState()
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                scope.launch { handleMessage(text) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.w(TAG, "WebSocket failure: ${t.message}")
                scope.launch { onSocketClosed() }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                scope.launch { onSocketClosed() }
            }
        })
    }

    private fun joinChannel(ws: WebSocket) {
        val payload = JSONObject().apply {
            put("config", JSONObject().apply {
                put("broadcast", JSONObject().put("self", false))
                put("presence", JSONObject().put("key", memberId))
            })
            put("access_token", Constants.SUPABASE_ANON_KEY)
        }
        val msg = JSONObject().apply {
            put("topic", topic)
            put("event", "phx_join")
            put("payload", payload)
            put("ref", nextRef())
        }
        ws.send(msg.toString())
        startHeartbeat(ws)
    }

    private fun startHeartbeat(ws: WebSocket) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive) {
                delay(HEARTBEAT_MS)
                runCatching {
                    ws.send(JSONObject().apply {
                        put("topic", "phoenix")
                        put("event", "heartbeat")
                        put("payload", JSONObject())
                        put("ref", nextRef())
                    }.toString())
                }
            }
        }
    }

    private fun onSocketClosed() {
        if (manualClose) return
        connecting = false
        joined = false
        heartbeatJob?.cancel()
        if (_room.value == null && !isHost) {
            if (_connection.value == PartyConnection.CONNECTING) {
                _error.value = "Não foi possível conectar à sala."
                _connection.value = PartyConnection.ERROR
            }
            return
        }
        _connection.value = PartyConnection.RECONNECTING
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(RECONNECT_DELAY_MS)
            if (!manualClose) connect()
        }
    }

    private fun closeSocket() {
        heartbeatJob?.cancel()
        heartbeatJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        runCatching { socket?.close(1000, "bye") }
        runCatching { socket?.cancel() }
        socket = null
        joined = false
        connecting = false
    }

    private fun nextRef(): String = (++refCounter).toString()

    private fun broadcast(event: String, data: JSONObject) {
        if (!joined) return
        val msg = JSONObject().apply {
            put("topic", topic)
            put("event", "broadcast")
            put("payload", JSONObject().apply {
                put("type", "broadcast")
                put("event", event)
                put("payload", data)
            })
            put("ref", nextRef())
        }
        runCatching { socket?.send(msg.toString()) }.onFailure { Log.w(TAG, "send failed: ${it.message}") }
    }

    private fun broadcastState() {
        val current = _room.value ?: return
        broadcast("state", JSONObject().put("room", gson.toJson(current)))
    }

    private suspend fun handleMessage(text: String) {
        try {
            val msg = JSONObject(text)
            val event = msg.optString("event")
            val msgTopic = msg.optString("topic")
            if (msgTopic != topic && event != "phx_error" && event != "phx_close") return
            when (event) {
                "phx_reply" -> {
                    val status = msg.optJSONObject("payload")?.optString("status")
                    if (status == "ok" && !joined) {
                        joined = true
                        connecting = false
                        _connection.value = PartyConnection.CONNECTED
                        if (isHost) {
                            broadcastState()
                        } else {
                            sendHello()
                        }
                    }
                }
                "phx_error", "phx_close" -> onSocketClosed()
                "broadcast" -> {
                    val payload = msg.optJSONObject("payload") ?: return
                    val customEvent = payload.optString("event")
                    val data = when (val raw = payload.opt("payload")) {
                        is JSONObject -> raw
                        is String -> runCatching { JSONObject(raw) }.getOrNull()
                        else -> null
                    } ?: JSONObject()
                    handlePartyEvent(customEvent, data)
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w(TAG, "Bad realtime message: ${e.message}")
        }
    }

    private fun sendHello() {
        val hello = JSONObject().apply {
            put("id", memberId)
            put("name", displayName)
        }
        scope.launch {
            var attempts = 0
            while (attempts < 6 && joined && !isHost && _room.value == null && isActive) {
                broadcast("hello", hello)
                attempts++
                delay(1_500L)
            }
        }
    }

    private fun handlePartyEvent(event: String, data: JSONObject) {
        if (isHost) handleHostEvent(event, data) else handleGuestEvent(event, data)
    }

    // ---- Host side ------------------------------------------------------------------------

    private fun handleHostEvent(event: String, data: JSONObject) {
        val current = _room.value ?: return
        when (event) {
            "hello", "join" -> hostAcceptMember(current, data)
            "leave" -> {
                val id = data.optString("memberId")
                val updated = current.copy(members = current.members.filterNot { it.id == id })
                _room.value = updated
                broadcastState()
            }
            "request_state" -> {
                broadcastState()
                if (updatedPlaying(current)) broadcastPlay(current)
            }
            "add_item" -> {
                val sender = memberOf(current, data.optString("memberId"))
                if (!canEditQueue(current, sender)) return
                val item = parseItem(data.optJSONObject("item") ?: return) ?: return
                val updated = current.copy(
                    queue = current.queue + item.copy(addedBy = sender?.name.orEmpty()),
                    updatedAt = now(),
                )
                _room.value = updated
                broadcastState()
            }
            "remove_item" -> {
                val sender = memberOf(current, data.optString("memberId"))
                if (!canEditQueue(current, sender) || current.status != PartyStatus.LOBBY) return
                val key = data.optString("key")
                val updated = current.copy(queue = current.queue.filterNot { it.key == key }, updatedAt = now())
                _room.value = updated
                broadcastState()
            }
            "set_role" -> {
                if (current.status != PartyStatus.LOBBY) return
                val targetId = data.optString("memberId")
                val roleName = data.optString("role")
                if (targetId == current.hostId) return
                val role = runCatching { PartyRole.valueOf(roleName) }.getOrNull() ?: return
                if (role == PartyRole.HOST) return
                val updated = current.copy(
                    members = current.members.map { if (it.id == targetId) it.copy(role = role) else it },
                    updatedAt = now(),
                )
                _room.value = updated
                broadcastState()
            }
        }
    }

    private fun hostAcceptMember(current: PartyRoomState, data: JSONObject) {
        val id = data.optString("id")
        if (id.isBlank()) return
        val existing = current.members.firstOrNull { it.id == id }
        if (existing == null && (current.status != PartyStatus.LOBBY || current.members.size >= current.capacity)) {
            broadcastState()
            return
        }
        val name = data.optString("name").ifBlank { "Convidado" }
        val members = if (existing != null) {
            current.members.map { if (it.id == id) it.copy(name = name) else it }
        } else {
            current.members + PartyMember(
                id = id,
                name = name,
                role = PartyRole.SPECTATOR,
                joinedAt = now(),
            )
        }
        val updated = current.copy(members = members, updatedAt = now())
        _room.value = updated
        broadcastState()
    }

    private fun updatedPlaying(room: PartyRoomState): Boolean =
        room.status == PartyStatus.PLAYING || room.status == PartyStatus.PAUSED

    private fun memberOf(room: PartyRoomState, id: String): PartyMember? = room.members.firstOrNull { it.id == id }

    private fun canEditQueue(room: PartyRoomState, member: PartyMember?): Boolean {
        if (member == null) return false
        return member.id == room.hostId || (room.kind == PartyKind.MARATHON && member.role == PartyRole.DIRECTOR)
    }

    fun startParty() {
        if (!isHost) return
        val current = _room.value ?: return
        if (current.status != PartyStatus.LOBBY) return
        if (!current.isFull) {
            _error.value = "A sala precisa estar cheia para iniciar."
            return
        }
        val first = current.queue.firstOrNull() ?: return
        val start = savedPositionMs(first.key)
        val updated = current.copy(
            status = PartyStatus.PLAYING,
            currentIndex = 0,
            positionMs = start,
            isPlaying = true,
            positionUpdatedAt = now(),
            updatedAt = now(),
        )
        _room.value = updated
        partyPlaybackActive = true
        broadcastState()
        broadcastPlay(updated)
        emitPlaybackRequest(updated, force = true)
    }

    /** Host-only: called by the player bridge when the current item reaches the end. */
    fun hostAdvance(durationMs: Long = 0L) {
        if (!isHost) return
        val current = _room.value ?: return
        if (current.status == PartyStatus.ENDED) return
        val finished = current.currentItem ?: return
        val nextIndex = current.currentIndex + 1
        if (nextIndex >= current.queue.size) {
            val ended = current.copy(
                status = PartyStatus.ENDED,
                isPlaying = false,
                positionMs = 0L,
                positionUpdatedAt = now(),
                updatedAt = now(),
            )
            _room.value = ended
            partyPlaybackActive = false
            broadcastState()
            broadcast("sync", JSONObject().apply {
                put("index", ended.currentIndex)
                put("positionMs", 0L)
                put("playing", false)
                put("at", now())
                put("ended", true)
            })
            return
        }
        val next = current.queue[nextIndex]
        val start = savedPositionMs(next.key)
        val updated = current.copy(
            status = PartyStatus.PLAYING,
            currentIndex = nextIndex,
            positionMs = start,
            isPlaying = true,
            positionUpdatedAt = now(),
            updatedAt = now(),
        )
        _room.value = updated
        partyPlaybackActive = true
        lastRequestedKey = null
        broadcastState()
        broadcastPlay(updated)
        emitPlaybackRequest(updated, force = true)
    }

    private fun broadcastPlay(room: PartyRoomState) {
        broadcast("play", JSONObject().apply {
            put("index", room.currentIndex)
            put("positionMs", room.positionMs)
            put("at", room.positionUpdatedAt)
            put("playing", room.isPlaying)
            put("status", room.status.name)
        })
    }

    fun addQueueItem(item: PartyQueueItem) {
        val current = _room.value ?: return
        if (current.kind == PartyKind.SOLO && current.queue.isNotEmpty()) return
        if (isHost) {
            if (current.status != PartyStatus.LOBBY) return
            val updated = current.copy(queue = current.queue + item.copy(addedBy = displayName), updatedAt = now())
            _room.value = updated
            broadcastState()
        } else {
            broadcast("add_item", JSONObject().apply {
                put("memberId", memberId)
                put("item", itemToJson(item))
            })
        }
    }

    fun removeQueueItem(key: String) {
        val current = _room.value ?: return
        if (current.status != PartyStatus.LOBBY) return
        if (isHost) {
            val updated = current.copy(queue = current.queue.filterNot { it.key == key }, updatedAt = now())
            _room.value = updated
            broadcastState()
        } else {
            broadcast("remove_item", JSONObject().apply {
                put("memberId", memberId)
                put("key", key)
            })
        }
    }

    fun setMemberRole(targetId: String, role: PartyRole) {
        val current = _room.value ?: return
        if (!isHost || current.status != PartyStatus.LOBBY || targetId == current.hostId) return
        if (role == PartyRole.HOST) return
        val updated = current.copy(
            members = current.members.map { if (it.id == targetId) it.copy(role = role) else it },
            updatedAt = now(),
        )
        _room.value = updated
        broadcastState()
    }

    /** Host-only periodic playback state publication. */
    fun publishHostPlayback(positionMs: Long, playing: Boolean, durationMs: Long) {
        if (!isHost) return
        val current = _room.value ?: return
        if (current.status != PartyStatus.PLAYING && current.status != PartyStatus.PAUSED) return
        val item = current.currentItem ?: return
        savePositionMs(item.key, positionMs, durationMs)
        val nowMs = now()
        val updated = current.copy(
            positionMs = positionMs,
            isPlaying = playing,
            positionUpdatedAt = nowMs,
            updatedAt = nowMs,
        )
        _room.value = updated
        broadcast("sync", JSONObject().apply {
            put("index", current.currentIndex)
            put("positionMs", positionMs)
            put("playing", playing)
            put("at", nowMs)
            put("ended", false)
        })
    }

    /** Host-only pause/resume from the room screen. */
    fun hostSetPlaying(playing: Boolean) {
        if (!isHost) return
        val current = _room.value ?: return
        if (!updatedPlaying(current)) return
        val updated = current.copy(
            status = if (playing) PartyStatus.PLAYING else PartyStatus.PAUSED,
            isPlaying = playing,
            positionUpdatedAt = now(),
            updatedAt = now(),
        )
        _room.value = updated
        broadcastState()
        broadcast("sync", JSONObject().apply {
            put("index", current.currentIndex)
            put("positionMs", current.positionMs)
            put("playing", playing)
            put("at", now())
            put("ended", false)
        })
    }

    // ---- Guest side -----------------------------------------------------------------------

    private fun handleGuestEvent(event: String, data: JSONObject) {
        when (event) {
            "state" -> {
                val roomJson = data.optString("room")
                val parsed = runCatching { gson.fromJson(roomJson, PartyRoomState::class.java) }.getOrNull() ?: return
                if (parsed.members.none { it.id == memberId }) {
                    _room.value = null
                    _error.value = if (parsed.members.size >= parsed.capacity) {
                        "A sala está cheia."
                    } else {
                        "Não foi possível entrar nesta sala."
                    }
                    manualClose = true
                    closeSocket()
                    _connection.value = PartyConnection.IDLE
                    return
                }
                _room.value = parsed
                partyPlaybackActive = parsed.status == PartyStatus.PLAYING || parsed.status == PartyStatus.PAUSED
                _error.value = null
                maybeRequestPlayback(parsed, force = false)
            }
            "play" -> {
                val current = _room.value ?: return
                val status = runCatching { PartyStatus.valueOf(data.optString("status")) }.getOrDefault(PartyStatus.PLAYING)
                val updated = current.copy(
                    status = status,
                    currentIndex = data.optInt("index", current.currentIndex),
                    positionMs = data.optLong("positionMs", 0L),
                    positionUpdatedAt = now(),
                    isPlaying = data.optBoolean("playing", true),
                    updatedAt = now(),
                )
                _room.value = updated
                partyPlaybackActive = true
                maybeRequestPlayback(updated, force = false)
            }
            "sync" -> {
                val current = _room.value ?: return
                val ended = data.optBoolean("ended", false)
                val index = data.optInt("index", current.currentIndex)
                val position = data.optLong("positionMs", current.positionMs)
                val updated = current.copy(
                    currentIndex = index,
                    positionMs = position,
                    positionUpdatedAt = now(),
                    isPlaying = !ended && data.optBoolean("playing", current.isPlaying),
                    status = if (ended) PartyStatus.ENDED else current.status,
                    updatedAt = now(),
                )
                _room.value = updated
                partyPlaybackActive = !ended
                val item = updated.currentItem
                if (item != null) savePositionMs(item.key, position)
            }
            "ended" -> {
                _room.value = null
                partyPlaybackActive = false
                _connection.value = PartyConnection.IDLE
                _error.value = "O anfitrião encerrou a sala."
                _playbackRequest.value = null
                lastRequestedKey = null
                manualClose = true
                closeSocket()
            }
        }
    }

    fun requestPlayback() {
        val current = _room.value ?: return
        if (!updatedPlaying(current)) return
        emitPlaybackRequest(current, force = true)
        if (!isHost && joined) broadcast("request_state", JSONObject())
    }

    private fun maybeRequestPlayback(room: PartyRoomState, force: Boolean) {
        if (room.status != PartyStatus.PLAYING && room.status != PartyStatus.PAUSED) return
        val item = room.currentItem ?: return
        if (!force && lastRequestedKey == item.key) return
        emitPlaybackRequest(room, force)
    }

    private fun emitPlaybackRequest(room: PartyRoomState, force: Boolean) {
        val item = room.currentItem ?: return
        if (!force && lastRequestedKey == item.key) return
        lastRequestedKey = item.key
        _playbackRequest.value = PartyPlaybackRequest(
            nonce = ++nonceCounter,
            item = item,
            positionMs = room.positionMs,
        )
    }

    fun consumePlaybackRequest(nonce: Long) {
        if (_playbackRequest.value?.nonce == nonce) _playbackRequest.value = null
    }

    // ---- JSON helpers ---------------------------------------------------------------------

    private fun itemToJson(item: PartyQueueItem): JSONObject = JSONObject(gson.toJson(item))

    private fun parseItem(json: JSONObject): PartyQueueItem? = runCatching {
        gson.fromJson(json.toString(), PartyQueueItem::class.java)
    }.getOrNull()

    private fun now(): Long = System.currentTimeMillis()
}


@EntryPoint
@InstallIn(SingletonComponent::class)
interface WatchPartyEntryPoint {
    fun watchPartySession(): WatchPartySession
}
