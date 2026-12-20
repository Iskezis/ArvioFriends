package com.arflix.tv.ui.screens.social

import android.content.Context
import android.util.Log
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
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A watch-party room ("Jam") transported over MQTT on the public HiveMQ broker.
 * The host owns the room snapshot and publishes it as a retained message, so a guest gets
 * the current state the moment they subscribe. Events (join, roles, queue edits, sync)
 * travel on a second topic. MQTT over WebSocket needs no account or database.
 */
@Singleton
class WatchPartySession @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    companion object {
        private const val TAG = "WatchParty"
        private const val BROKER_URL = "wss://broker.hivemq.com:8884/mqtt"
        private const val PING_INTERVAL_MS = 25_000L
        private const val RECONNECT_DELAY_MS = 2_500L
        private const val JOIN_TIMEOUT_MS = 9_000L
        private const val HOST_HEARTBEAT_MS = 15_000L
        private const val TOPIC_PREFIX = "arvio/party"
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
    private var stateTopic: String = ""
    private var eventsTopic: String = ""
    private var socket: WebSocket? = null
    private var mqttConnected = false
    private var joined = false
    private var connecting = false
    private var manualClose = false
    private var transportFailures = 0
    private var heartbeatJob: Job? = null
    private var mqttPingJob: Job? = null
    private var reconnectJob: Job? = null
    private var joinTimeoutJob: Job? = null
    private var packetId = 1
    private var nonceCounter = 0L
    private var lastRequestedKey: String? = null
    private val incomingBuffer = ByteArrayOutputStream()
    private val bufferLock = Any()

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
        configureTopics(code)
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
        configureTopics(code)
        connect()
        return true
    }

    fun leaveRoom() {
        val current = _room.value
        if (mqttConnected) {
            if (isHost) {
                sendEvent("ended", JSONObject())
                publishStateRaw(ByteArray(0), retain = true)
            } else if (current != null) {
                sendEvent("leave", JSONObject().put("memberId", memberId))
            }
        }
        manualClose = true
        closeSocket()
        clearLocalRoomState()
        _connection.value = PartyConnection.IDLE
    }

    fun clearError() {
        _error.value = null
    }

    private fun configureTopics(roomCode: String) {
        stateTopic = "$TOPIC_PREFIX/$roomCode/state"
        eventsTopic = "$TOPIC_PREFIX/$roomCode/events"
    }

    private fun resetState() {
        manualClose = true
        closeSocket()
        clearLocalRoomState()
        _error.value = null
        _connection.value = PartyConnection.IDLE
        transportFailures = 0
        isHost = false
        joined = false
        connecting = false
    }

    private fun clearLocalRoomState() {
        _room.value = null
        _playbackRequest.value = null
        lastRequestedKey = null
        partyPlaybackActive = false
        code = ""
        stateTopic = ""
        eventsTopic = ""
        transportFailures = 0
    }

    private fun generateCode(): String = buildString {
        repeat(6) { append(ALPHABET.random()) }
    }

    // ---- MQTT over WebSocket transport ----------------------------------------------------

    private fun connect() {
        if (connecting) return
        manualClose = false
        connecting = true
        mqttConnected = false
        joined = false
        _connection.value = PartyConnection.CONNECTING
        val request = Request.Builder()
            .url(BROKER_URL)
            .header("Sec-WebSocket-Protocol", "mqtt")
            .build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                scope.launch { sendMqttConnect(webSocket) }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                scope.launch { onMqttBytes(bytes.toByteArray()) }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                // MQTT runs on binary WebSocket frames.
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                runCatching { webSocket.close(1000, null) }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                scope.launch { onSocketClosed() }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.w(TAG, "Broker connection failed: ${t.message}")
                scope.launch { onSocketClosed() }
            }
        })
    }

    private fun onSocketClosed() {
        if (manualClose) return
        connecting = false
        mqttConnected = false
        joined = false
        heartbeatJob?.cancel()
        mqttPingJob?.cancel()
        joinTimeoutJob?.cancel()
        if (code.isBlank()) {
            _connection.value = PartyConnection.IDLE
            return
        }
        transportFailures++
        if (!isHost && _room.value == null && transportFailures >= 4) {
            _error.value = "Sem conexão com o servidor da sala. Verifique a internet e tente de novo."
            _connection.value = PartyConnection.ERROR
            manualClose = true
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
        heartbeatJob?.cancel(); heartbeatJob = null
        mqttPingJob?.cancel(); mqttPingJob = null
        reconnectJob?.cancel(); reconnectJob = null
        joinTimeoutJob?.cancel(); joinTimeoutJob = null
        mqttConnected = false
        joined = false
        connecting = false
        val ws = socket
        socket = null
        if (ws != null) {
            runCatching { ws.send(byteArrayOf(0xE0.toByte(), 0x00).toByteString()) }
            runCatching { ws.close(1000, "bye") }
            runCatching { ws.cancel() }
        }
        synchronized(bufferLock) { incomingBuffer.reset() }
    }

    private fun sendMqttConnect(ws: WebSocket) {
        val flags = 0x02 // clean session
        val body = ByteArrayOutputStream().apply {
            write(mqttString("MQTT"))
            write(4) // MQTT 3.1.1
            write(flags)
            write(0); write(60) // keepalive 60s
            write(mqttString("arvio_" + memberId.replace("-", "").take(20)))
        }.toByteArray()
        ws.send(mqttPacket(0x10, body).toByteString())
    }

    private fun sendMqttSubscribe(ws: WebSocket) {
        val topics = if (isHost) listOf(eventsTopic) else listOf(stateTopic, eventsTopic)
        val id = packetId++
        val body = ByteArrayOutputStream().apply {
            write((id shr 8) and 0xFF)
            write(id and 0xFF)
            topics.forEach { topic ->
                write(mqttString(topic))
                write(0) // subscriber requested QoS 0
            }
        }.toByteArray()
        ws.send(mqttPacket(0x82, body).toByteString())
        startMqttPing(ws)
    }

    private fun startMqttPing(ws: WebSocket) {
        mqttPingJob?.cancel()
        mqttPingJob = scope.launch {
            while (isActive) {
                delay(PING_INTERVAL_MS)
                runCatching { ws.send(byteArrayOf(0xC0.toByte(), 0).toByteString()) }
            }
        }
    }

    private fun startHostHeartbeat() {
        heartbeatJob?.cancel()
        if (!isHost) return
        heartbeatJob = scope.launch {
            while (isActive) {
                delay(HOST_HEARTBEAT_MS)
                val current = _room.value ?: continue
                _room.value = current.copy(updatedAt = System.currentTimeMillis())
                publishRoomState()
            }
        }
    }

    private suspend fun onMqttBytes(bytes: ByteArray) {
        synchronized(bufferLock) {
            incomingBuffer.write(bytes)
            val all = incomingBuffer.toByteArray()
            var offset = 0
            while (offset < all.size) {
                val header = all[offset].toInt() and 0xFF
                var multiplier = 1
                var length = 0
                var idx = offset + 1
                var complete = true
                while (true) {
                    if (idx >= all.size) { complete = false; break }
                    val b = all[idx++].toInt() and 0xFF
                    length += (b and 0x7F) * multiplier
                    if (b and 0x80 == 0) break
                    multiplier *= 128
                    if (multiplier > 128 * 128 * 128) { complete = false; break }
                }
                if (!complete) break
                if (idx + length > all.size) break
                handleMqttPacket(header, all.copyOfRange(idx, idx + length))
                offset = idx + length
            }
            incomingBuffer.reset()
            if (offset < all.size) incomingBuffer.write(all, offset, all.size - offset)
        }
    }

    private fun handleMqttPacket(header: Int, body: ByteArray) {
        when (header and 0xF0) {
            0x20 -> { // CONNACK
                val ok = body.size >= 2 && (body[1].toInt() and 0xFF) == 0
                val ws = socket
                if (!ok || ws == null) {
                    _error.value = "O servidor recusou a conexão."
                    _connection.value = PartyConnection.ERROR
                    manualClose = true
                    closeSocket()
                    return
                }
                mqttConnected = true
                sendMqttSubscribe(ws)
            }
            0x30 -> handleIncomingPublish(header, body)
            0x90 -> { // SUBACK
                joined = true
                connecting = false
                transportFailures = 0
                _connection.value = PartyConnection.CONNECTED
                if (isHost) {
                    publishRoomState()
                    startHostHeartbeat()
                } else {
                    sendHello()
                    startJoinTimeout()
                }
            }
            0xD0 -> Unit // PINGRESP
        }
    }

    private fun handleIncomingPublish(header: Int, body: ByteArray) {
        if (body.size < 2) return
        val topicLen = ((body[0].toInt() and 0xFF) shl 8) or (body[1].toInt() and 0xFF)
        if (2 + topicLen > body.size) return
        val topic = String(body, 2, topicLen, Charsets.UTF_8)
        var pos = 2 + topicLen
        val qos = (header shr 1) and 0x03
        if (qos > 0) {
            if (pos + 2 > body.size) return
            pos += 2 // packet identifier (we subscribe QoS 0, but accept it anyway)
        }
        val payload = body.copyOfRange(pos, body.size)
        when (topic) {
            stateTopic -> handleIncomingState(payload)
            eventsTopic -> handleIncomingEvent(payload)
        }
    }

    private fun publish(topic: String, payload: ByteArray, retain: Boolean) {
        val ws = socket ?: return
        if (topic.isBlank()) return
        val body = ByteArrayOutputStream().apply {
            write(mqttString(topic))
            write(payload)
        }.toByteArray()
        val first = if (retain) 0x31 else 0x30
        runCatching { ws.send(mqttPacket(first, body).toByteString()) }
            .onFailure { Log.w(TAG, "publish failed: ${it.message}") }
    }

    private fun publishRoomState() {
        val current = _room.value ?: return
        if (!isHost) return
        publish(stateTopic, gson.toJson(current).toByteArray(Charsets.UTF_8), retain = true)
    }

    private fun publishStateRaw(payload: ByteArray, retain: Boolean) {
        if (stateTopic.isBlank()) return
        publish(stateTopic, payload, retain)
    }

    private fun sendEvent(event: String, data: JSONObject) {
        val envelope = JSONObject().apply {
            put("event", event)
            put("data", data)
            put("from", memberId)
        }
        publish(eventsTopic, envelope.toString().toByteArray(Charsets.UTF_8), retain = false)
    }

    private fun handleIncomingState(payload: ByteArray) {
        if (isHost) return
        if (payload.isEmpty()) {
            if (_room.value != null) finishHostEnded("O anfitrião encerrou a sala.")
            return
        }
        val parsed = runCatching {
            gson.fromJson(String(payload, Charsets.UTF_8), PartyRoomState::class.java)
        }.getOrNull() ?: return
        if (parsed.code != code) return
        val isMember = parsed.members.any { it.id == memberId }
        val wasMember = _room.value?.members?.any { it.id == memberId } == true
        if (!isMember) {
            if (wasMember) {
                finishHostEnded("Você saiu da sala.")
            }
            // Otherwise this may be the host's retained state from before accepting our hello.
            return
        }
        joinTimeoutJob?.cancel()
        val normalized = if (parsed.status == PartyStatus.PLAYING || parsed.status == PartyStatus.PAUSED) {
            parsed.copy(positionUpdatedAt = System.currentTimeMillis())
        } else parsed
        _room.value = normalized
        _error.value = null
        partyPlaybackActive = normalized.status == PartyStatus.PLAYING || normalized.status == PartyStatus.PAUSED
        maybeRequestPlayback(normalized, force = false)
    }

    private fun handleIncomingEvent(payload: ByteArray) {
        val envelope = runCatching { JSONObject(String(payload, Charsets.UTF_8)) }.getOrNull() ?: return
        val from = envelope.optString("from")
        if (from == memberId) return
        val event = envelope.optString("event")
        val data = envelope.optJSONObject("data") ?: JSONObject()
        if (isHost) handleHostEvent(event, data) else handleGuestEvent(event, data)
    }

    private fun rejectJoin(memberIdToReject: String, reason: String) {
        sendEvent("rejected", JSONObject().apply {
            put("to", memberIdToReject)
            put("reason", reason)
        })
    }

    private fun handleHostEvent(event: String, data: JSONObject) {
        val current = _room.value ?: return
        when (event) {
            "hello", "join" -> hostAcceptMember(current, data)
            "leave" -> {
                val id = data.optString("memberId")
                val updated = current.copy(members = current.members.filterNot { it.id == id }, updatedAt = System.currentTimeMillis())
                _room.value = updated
                publishRoomState()
            }
            "request_state" -> {
                publishRoomState()
                if (updatedPlaying(current)) broadcastPlay(current)
            }
            "add_item" -> {
                val sender = memberOf(current, data.optString("memberId"))
                if (!canEditQueue(current, sender)) return
                if (current.kind == PartyKind.SOLO && current.queue.isNotEmpty()) return
                val item = parseItem(data.optJSONObject("item") ?: return) ?: return
                val updated = current.copy(
                    queue = current.queue + item.copy(addedBy = sender?.name.orEmpty()),
                    updatedAt = System.currentTimeMillis(),
                )
                _room.value = updated
                publishRoomState()
            }
            "remove_item" -> {
                val sender = memberOf(current, data.optString("memberId"))
                if (!canEditQueue(current, sender) || current.status != PartyStatus.LOBBY) return
                val key = data.optString("key")
                val updated = current.copy(queue = current.queue.filterNot { it.key == key }, updatedAt = System.currentTimeMillis())
                _room.value = updated
                publishRoomState()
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
                    updatedAt = System.currentTimeMillis(),
                )
                _room.value = updated
                publishRoomState()
            }
        }
    }

    private fun hostAcceptMember(current: PartyRoomState, data: JSONObject) {
        val id = data.optString("id")
        if (id.isBlank()) return
        val existing = current.members.firstOrNull { it.id == id }
        if (existing == null) {
            if (current.status != PartyStatus.LOBBY) {
                rejectJoin(id, "A sala já foi iniciada.")
                return
            }
            if (current.members.size >= current.capacity) {
                rejectJoin(id, "A sala está cheia.")
                return
            }
        }
        val name = data.optString("name").ifBlank { "Convidado" }
        val members = if (existing != null) {
            current.members.map { if (it.id == id) it.copy(name = name) else it }
        } else {
            current.members + PartyMember(id, name, PartyRole.SPECTATOR, System.currentTimeMillis())
        }
        val updated = current.copy(members = members, updatedAt = System.currentTimeMillis())
        _room.value = updated
        publishRoomState()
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
            positionUpdatedAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
        )
        _room.value = updated
        partyPlaybackActive = true
        publishRoomState()
        broadcastPlay(updated)
        emitPlaybackRequest(updated, force = true)
    }

    /** Host-only: called by the player bridge when the current item reaches the end. */
    fun hostAdvance(durationMs: Long = 0L) {
        if (!isHost) return
        val current = _room.value ?: return
        if (current.status == PartyStatus.ENDED) return
        val nextIndex = current.currentIndex + 1
        if (nextIndex >= current.queue.size) {
            val ended = current.copy(
                status = PartyStatus.ENDED,
                isPlaying = false,
                positionMs = 0L,
                positionUpdatedAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis(),
            )
            _room.value = ended
            partyPlaybackActive = false
            publishRoomState()
            sendEvent("sync", JSONObject().apply {
                put("index", ended.currentIndex)
                put("positionMs", 0L)
                put("playing", false)
                put("at", System.currentTimeMillis())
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
            positionUpdatedAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
        )
        _room.value = updated
        partyPlaybackActive = true
        lastRequestedKey = null
        publishRoomState()
        broadcastPlay(updated)
        emitPlaybackRequest(updated, force = true)
    }

    private fun broadcastPlay(room: PartyRoomState) {
        sendEvent("play", JSONObject().apply {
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
            val updated = current.copy(queue = current.queue + item.copy(addedBy = displayName), updatedAt = System.currentTimeMillis())
            _room.value = updated
            publishRoomState()
        } else {
            sendEvent("add_item", JSONObject().apply {
                put("memberId", memberId)
                put("item", JSONObject(gson.toJson(item)))
            })
        }
    }

    fun removeQueueItem(key: String) {
        val current = _room.value ?: return
        if (current.status != PartyStatus.LOBBY) return
        if (isHost) {
            val updated = current.copy(queue = current.queue.filterNot { it.key == key }, updatedAt = System.currentTimeMillis())
            _room.value = updated
            publishRoomState()
        } else {
            sendEvent("remove_item", JSONObject().apply {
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
            updatedAt = System.currentTimeMillis(),
        )
        _room.value = updated
        publishRoomState()
    }

    /** Host-only periodic playback state publication. */
    fun publishHostPlayback(positionMs: Long, playing: Boolean, durationMs: Long) {
        if (!isHost) return
        val current = _room.value ?: return
        if (current.status != PartyStatus.PLAYING && current.status != PartyStatus.PAUSED) return
        val item = current.currentItem ?: return
        savePositionMs(item.key, positionMs, durationMs)
        val now = System.currentTimeMillis()
        val updated = current.copy(
            positionMs = positionMs,
            isPlaying = playing,
            positionUpdatedAt = now,
            updatedAt = now,
        )
        _room.value = updated
        sendEvent("sync", JSONObject().apply {
            put("index", current.currentIndex)
            put("positionMs", positionMs)
            put("playing", playing)
            put("at", now)
            put("ended", false)
        })
    }

    /** Host-only pause/resume from the room screen. */
    fun hostSetPlaying(playing: Boolean) {
        if (!isHost) return
        val current = _room.value ?: return
        if (!updatedPlaying(current)) return
        val now = System.currentTimeMillis()
        val updated = current.copy(
            status = if (playing) PartyStatus.PLAYING else PartyStatus.PAUSED,
            isPlaying = playing,
            positionUpdatedAt = now,
            updatedAt = now,
        )
        _room.value = updated
        publishRoomState()
        sendEvent("sync", JSONObject().apply {
            put("index", current.currentIndex)
            put("positionMs", current.positionMs)
            put("playing", playing)
            put("at", now)
            put("ended", false)
        })
    }

    // ---- Guest side -----------------------------------------------------------------------

    private fun sendHello() {
        val hello = JSONObject().apply {
            put("id", memberId)
            put("name", displayName)
        }
        scope.launch {
            sendEvent("hello", hello)
            var attempts = 1
            while (attempts < 6 && joined && !isHost && _room.value == null && isActive) {
                delay(1_500L)
                sendEvent("hello", hello)
                attempts++
            }
        }
    }

    private fun startJoinTimeout() {
        if (isHost) return
        joinTimeoutJob?.cancel()
        joinTimeoutJob = scope.launch {
            delay(JOIN_TIMEOUT_MS)
            if (!isHost && _room.value == null) {
                _error.value = "Sala não encontrada, cheia ou já encerrada."
                _connection.value = PartyConnection.ERROR
                manualClose = true
                closeSocket()
            }
        }
    }

    private fun finishHostEnded(message: String) {
        _room.value = null
        partyPlaybackActive = false
        _connection.value = PartyConnection.IDLE
        _error.value = message
        _playbackRequest.value = null
        lastRequestedKey = null
        manualClose = true
        closeSocket()
    }

    private fun handleGuestEvent(event: String, data: JSONObject) {
        when (event) {
            "play" -> {
                val current = _room.value ?: return
                val status = runCatching { PartyStatus.valueOf(data.optString("status")) }.getOrDefault(PartyStatus.PLAYING)
                val updated = current.copy(
                    status = status,
                    currentIndex = data.optInt("index", current.currentIndex),
                    positionMs = data.optLong("positionMs", 0L),
                    positionUpdatedAt = System.currentTimeMillis(),
                    isPlaying = data.optBoolean("playing", true),
                    updatedAt = System.currentTimeMillis(),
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
                val playing = data.optBoolean("playing", current.isPlaying)
                val updated = current.copy(
                    currentIndex = index,
                    positionMs = position,
                    positionUpdatedAt = System.currentTimeMillis(),
                    isPlaying = !ended && playing,
                    status = when {
                        ended -> PartyStatus.ENDED
                        current.status == PartyStatus.PLAYING || current.status == PartyStatus.PAUSED ->
                            if (playing) PartyStatus.PLAYING else PartyStatus.PAUSED
                        else -> current.status
                    },
                    updatedAt = System.currentTimeMillis(),
                )
                _room.value = updated
                partyPlaybackActive = !ended
                val item = updated.currentItem
                if (item != null) savePositionMs(item.key, position)
            }
            "rejected" -> {
                if (data.optString("to") == memberId) {
                    val reason = data.optString("reason").ifBlank { "Não foi possível entrar na sala." }
                    finishHostEnded(reason)
                }
            }
            "ended" -> finishHostEnded("O anfitrião encerrou a sala.")
        }
    }

    fun requestPlayback() {
        val current = _room.value ?: return
        if (!updatedPlaying(current)) return
        emitPlaybackRequest(current, force = true)
        if (!isHost && joined) sendEvent("request_state", JSONObject())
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

    // ---- MQTT packet helpers --------------------------------------------------------------

    private fun mqttString(value: String): ByteArray {
        val bytes = value.toByteArray(Charsets.UTF_8)
        return ByteArray(bytes.size + 2).also {
            it[0] = ((bytes.size shr 8) and 0xFF).toByte()
            it[1] = (bytes.size and 0xFF).toByte()
            System.arraycopy(bytes, 0, it, 2, bytes.size)
        }
    }

    private fun mqttPacket(firstByte: Int, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(firstByte)
        var remaining = body.size
        do {
            var encoded = remaining % 128
            remaining /= 128
            if (remaining > 0) encoded = encoded or 0x80
            out.write(encoded)
        } while (remaining > 0)
        out.write(body)
        return out.toByteArray()
    }

    private fun parseItem(json: JSONObject): PartyQueueItem? = runCatching {
        gson.fromJson(json.toString(), PartyQueueItem::class.java)
    }.getOrNull()
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WatchPartyEntryPoint {
    fun watchPartySession(): WatchPartySession
}
