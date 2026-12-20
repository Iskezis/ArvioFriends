package com.arflix.tv.ui.screens.social

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.arflix.tv.data.model.Episode
import com.arflix.tv.data.model.MediaItem
import com.arflix.tv.data.model.MediaType
import com.arflix.tv.data.repository.MediaRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class SocialStep { HUB, JOIN, CREATE, PICKER, ROOM }

data class SocialUiState(
    val step: SocialStep = SocialStep.HUB,
    val kind: PartyKind = PartyKind.SOLO,
    val capacity: Int = 2,
    val joinCode: String = "",
    val query: String = "",
    val results: List<MediaItem> = emptyList(),
    val searching: Boolean = false,
    val loadingContent: Boolean = false,
    val pickerForRoom: Boolean = false,
    val selectedShow: MediaItem? = null,
    val seasons: List<Int> = emptyList(),
    val selectedSeason: Int? = null,
    val episodes: List<Episode> = emptyList(),
    val queue: List<PartyQueueItem> = emptyList(),
    val profileName: String = "Convidado",
    val localError: String? = null,
)

@HiltViewModel
class SocialViewModel @Inject constructor(
    private val mediaRepository: MediaRepository,
    val session: WatchPartySession,
) : ViewModel() {

    private val _ui = MutableStateFlow(SocialUiState())
    val ui: StateFlow<SocialUiState> = _ui.asStateFlow()

    private var searchJob: Job? = null

    fun setProfileName(name: String) {
        if (name.isNotBlank() && name != _ui.value.profileName) {
            _ui.value = _ui.value.copy(profileName = name)
        }
    }

    fun goHub() {
        _ui.value = _ui.value.copy(step = SocialStep.HUB, query = "", results = emptyList(), localError = null)
    }

    fun dismissError() {
        _ui.value = _ui.value.copy(localError = null)
        session.clearError()
    }

    // ---- Navigation inside the social flow ------------------------------------------------

    fun openJoin() {
        session.clearError()
        _ui.value = _ui.value.copy(step = SocialStep.JOIN, localError = null)
    }

    fun openCreate() {
        session.clearError()
        _ui.value = _ui.value.copy(
            step = SocialStep.CREATE,
            kind = PartyKind.SOLO,
            capacity = 2,
            queue = emptyList(),
            localError = null,
        )
    }

    fun setKind(kind: PartyKind) {
        _ui.value = _ui.value.copy(kind = kind)
    }

    fun setCapacity(capacity: Int) {
        _ui.value = _ui.value.copy(capacity = capacity.coerceIn(2, 5))
    }

    fun updateJoinCode(value: String) {
        val filtered = value.uppercase().filter { it.isLetterOrDigit() }.take(6)
        _ui.value = _ui.value.copy(joinCode = filtered, localError = null)
    }

    fun joinRoom() {
        val state = _ui.value
        if (!WatchPartySession.isValidCode(state.joinCode)) {
            _ui.value = state.copy(localError = "Digite o código de 6 caracteres da sala.")
            return
        }
        session.clearError()
        if (session.joinRoom(state.joinCode, state.profileName)) {
            _ui.value = state.copy(step = SocialStep.ROOM, localError = null)
        }
    }

    fun openPicker(forRoom: Boolean) {
        _ui.value = _ui.value.copy(
            step = SocialStep.PICKER,
            pickerForRoom = forRoom,
            query = "",
            results = emptyList(),
            searching = false,
            selectedShow = null,
            seasons = emptyList(),
            selectedSeason = null,
            episodes = emptyList(),
            localError = null,
        )
    }

    fun closePicker() {
        _ui.value = _ui.value.copy(
            step = if (_ui.value.pickerForRoom) SocialStep.ROOM else SocialStep.CREATE,
            selectedShow = null,
            episodes = emptyList(),
            query = "",
            results = emptyList(),
        )
    }

    fun onQueryChange(query: String) {
        _ui.value = _ui.value.copy(query = query)
        searchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            _ui.value = _ui.value.copy(results = emptyList(), searching = false)
            return
        }
        _ui.value = _ui.value.copy(searching = true)
        searchJob = viewModelScope.launch {
            delay(350)
            runCatching { mediaRepository.search(trimmed) }
                .onSuccess { items ->
                    if (_ui.value.query.trim() == trimmed) {
                        _ui.value = _ui.value.copy(
                            results = items.filter { it.mediaType == MediaType.MOVIE || it.mediaType == MediaType.TV },
                            searching = false,
                        )
                    }
                }
                .onFailure {
                    _ui.value = _ui.value.copy(searching = false, localError = "Não foi possível buscar os títulos.")
                }
        }
    }

    fun selectResult(item: MediaItem) {
        if (item.mediaType == MediaType.MOVIE) {
            addMovie(item)
            return
        }
        _ui.value = _ui.value.copy(
            selectedShow = item,
            seasons = emptyList(),
            selectedSeason = null,
            episodes = emptyList(),
            loadingContent = true,
        )
        viewModelScope.launch {
            val seasons = runCatching { mediaRepository.getTvSeasonNumbers(item.id) }
                .getOrDefault(emptyList())
                .ifEmpty { listOf(1) }
            _ui.value = _ui.value.copy(seasons = seasons, selectedSeason = seasons.first())
            loadEpisodes(item, seasons.first())
        }
    }

    fun selectSeason(season: Int) {
        val show = _ui.value.selectedShow ?: return
        _ui.value = _ui.value.copy(selectedSeason = season)
        viewModelScope.launch { loadEpisodes(show, season) }
    }

    private suspend fun loadEpisodes(show: MediaItem, season: Int) {
        _ui.value = _ui.value.copy(loadingContent = true, episodes = emptyList())
        val episodes = runCatching { mediaRepository.getSeasonEpisodes(show.id, season) }
            .getOrDefault(emptyList())
            .sortedBy { it.episodeNumber }
        _ui.value = _ui.value.copy(episodes = episodes, loadingContent = false)
    }

    fun clearSelectedShow() {
        _ui.value = _ui.value.copy(selectedShow = null, seasons = emptyList(), selectedSeason = null, episodes = emptyList())
    }

    private fun addMovie(item: MediaItem) {
        val queueItem = PartyQueueItem(
            key = "movie:${item.id}",
            mediaType = MediaType.MOVIE,
            mediaId = item.id,
            title = item.title,
            subtitle = item.year,
            poster = item.image.ifBlank { null },
            year = item.year.toIntOrNull() ?: 0,
            addedBy = _ui.value.profileName,
        )
        addQueueItem(queueItem)
    }

    fun addEpisode(episode: Episode) {
        val show = _ui.value.selectedShow ?: return
        val season = episode.identity.displaySeason
        val number = episode.identity.displayEpisode
        val queueItem = PartyQueueItem(
            key = "tv:${show.id}:s${season}e${number}",
            mediaType = MediaType.TV,
            mediaId = show.id,
            title = show.title,
            subtitle = "T${season} • E${number}" + episode.name.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty(),
            poster = episode.stillPath ?: show.image.ifBlank { null },
            year = show.year.toIntOrNull() ?: 0,
            season = season,
            episode = number,
            addedBy = _ui.value.profileName,
        )
        addQueueItem(queueItem)
    }

    private fun addQueueItem(item: PartyQueueItem) {
        val state = _ui.value
        when {
            state.pickerForRoom -> {
                session.addQueueItem(item)
                _ui.value = state.copy(step = SocialStep.ROOM, selectedShow = null, episodes = emptyList())
            }
            state.kind == PartyKind.SOLO -> {
                _ui.value = state.copy(
                    queue = listOf(item),
                    step = SocialStep.CREATE,
                    selectedShow = null,
                    episodes = emptyList(),
                )
            }
            else -> {
                if (state.queue.none { it.key == item.key }) {
                    _ui.value = state.copy(queue = state.queue + item)
                }
            }
        }
    }

    fun removeFromQueue(key: String) {
        _ui.value = _ui.value.copy(queue = _ui.value.queue.filterNot { it.key == key })
    }

    fun removeQueueItemInRoom(key: String) {
        session.removeQueueItem(key)
    }

    fun addQueueItemInRoom(item: PartyQueueItem) {
        session.addQueueItem(item)
    }

    fun createRoom() {
        val state = _ui.value
        if (state.queue.isEmpty()) {
            _ui.value = state.copy(localError = "Escolha um filme ou episódio para a sala.")
            return
        }
        if (state.kind == PartyKind.SOLO && state.queue.size > 1) {
            _ui.value = state.copy(queue = state.queue.take(1))
            return
        }
        session.createRoom(state.kind, state.capacity, state.queue, state.profileName)
        _ui.value = state.copy(step = SocialStep.ROOM, localError = null)
    }

    fun assignRole(memberId: String, role: PartyRole) {
        session.setMemberRole(memberId, role)
    }

    fun startParty() {
        session.startParty()
    }

    fun requestPlayback() {
        session.requestPlayback()
    }

    fun leaveRoom() {
        session.leaveRoom()
        _ui.value = _ui.value.copy(step = SocialStep.HUB, queue = emptyList(), localError = null)
    }

    fun currentRole(): PartyRole? {
        val room = session.room.value ?: return null
        return room.members.firstOrNull { it.id == session.myId }?.role
    }
}
