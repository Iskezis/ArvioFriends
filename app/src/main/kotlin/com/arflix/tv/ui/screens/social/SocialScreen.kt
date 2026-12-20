package com.arflix.tv.ui.screens.social

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Login
import androidx.compose.material.icons.outlined.People
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.arflix.tv.R
import com.arflix.tv.data.model.MediaItem
import com.arflix.tv.data.model.MediaType
import com.arflix.tv.data.model.Profile
import com.arflix.tv.ui.components.AppTopBar
import com.arflix.tv.ui.components.AppTopBarContentTopInset
import com.arflix.tv.ui.components.ReconcileTopBarFocus
import com.arflix.tv.ui.components.SidebarItem
import com.arflix.tv.ui.components.SocialNavigation
import com.arflix.tv.ui.components.topBarFocusedItem
import com.arflix.tv.ui.components.topBarMaxIndex
import com.arflix.tv.ui.components.topBarSelectedIndex
import com.arflix.tv.ui.focus.mirrorHorizontalForRtl
import com.arflix.tv.util.LocalDeviceType

private val Accent = Color(0xFFE50914)
private val CardBg = Color(0xFF171717)
private val CardBorder = Color(0xFF2A2A2A)

@Composable
fun SocialScreen(
    currentProfile: Profile? = null,
    onNavigateToHome: () -> Unit = {},
    onNavigateToSearch: () -> Unit = {},
    onNavigateToWatchlist: () -> Unit = {},
    onNavigateToTv: () -> Unit = {},
    onNavigateToSettings: () -> Unit = {},
    onSwitchProfile: () -> Unit = {},
    onBack: () -> Unit = {},
    viewModel: SocialViewModel = hiltViewModel(),
) {
    val touch = LocalDeviceType.current.isTouchDevice()
    val context = LocalContext.current
    val hasProfile = currentProfile != null
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val state by viewModel.ui.collectAsStateWithLifecycle()
    val room by viewModel.session.room.collectAsStateWithLifecycle()
    val connection by viewModel.session.connection.collectAsStateWithLifecycle()
    val sessionError by viewModel.session.error.collectAsStateWithLifecycle()

    LaunchedEffect(currentProfile?.name) {
        currentProfile?.name?.let { viewModel.setProfileName(it) }
    }

    var topFocused by remember { mutableStateOf(false) }
    var topIndex by remember { mutableIntStateOf(topBarSelectedIndex(SidebarItem.SOCIAL, hasProfile).coerceAtLeast(0)) }
    ReconcileTopBarFocus(topIndex, hasProfile) { topIndex = it }
    val topFocus = remember { FocusRequester() }

    BackHandler {
        if (!touch && !topFocused && state.step == SocialStep.HUB && state.query.isBlank()) {
            runCatching { topFocus.requestFocus() }
        } else {
            when (state.step) {
                SocialStep.HUB -> onBack()
                SocialStep.ROOM -> viewModel.leaveRoom()
                SocialStep.PICKER -> viewModel.closePicker()
                SocialStep.JOIN, SocialStep.CREATE -> {
                    viewModel.dismissError()
                    viewModel.goHub()
                }
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black).testTag("social_screen")) {
        if (!touch) {
            Box(
                Modifier.fillMaxWidth().height(AppTopBarContentTopInset)
                    .focusRequester(topFocus)
                    .onFocusChanged { topFocused = it.isFocused }
                    .onKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) false else when (event.key.mirrorHorizontalForRtl(isRtl)) {
                            Key.DirectionLeft -> { topIndex = (topIndex - 1).coerceAtLeast(0); true }
                            Key.DirectionRight -> { topIndex = (topIndex + 1).coerceAtMost(topBarMaxIndex(hasProfile)); true }
                            Key.Enter, Key.DirectionCenter, Key.NumPadEnter -> {
                                when (topBarFocusedItem(topIndex, hasProfile)) {
                                    SidebarItem.HOME -> onNavigateToHome()
                                    SidebarItem.SEARCH -> onNavigateToSearch()
                                    SidebarItem.WATCHLIST -> onNavigateToWatchlist()
                                    SidebarItem.TV -> onNavigateToTv()
                                    SidebarItem.NEWS -> com.arflix.tv.ui.components.NewsNavigation.open()
                                    SidebarItem.MUSIC -> com.arflix.tv.ui.components.MusicNavigation.open()
                                    SidebarItem.SOCIAL -> SocialNavigation.open()
                                    SidebarItem.SETTINGS -> onNavigateToSettings()
                                    null -> onSwitchProfile()
                                }
                                true
                            }
                            else -> false
                        }
                    }.focusable()
            ) {
                AppTopBar(SidebarItem.SOCIAL, topFocused, topIndex, profile = currentProfile)
            }
        }

        Column(
            modifier = Modifier.fillMaxSize()
                .then(
                    if (touch) Modifier.statusBarsPadding()
                    else Modifier.padding(top = AppTopBarContentTopInset)
                )
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            if (state.step != SocialStep.HUB) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(onClick = {
                        when (state.step) {
                            SocialStep.PICKER -> viewModel.closePicker()
                            SocialStep.ROOM -> viewModel.leaveRoom()
                            else -> { viewModel.dismissError(); viewModel.goHub() }
                        }
                    }) {
                        Icon(Icons.Outlined.ArrowBack, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Voltar", color = Color.White)
                    }
                }
            }

            when (state.step) {
                SocialStep.HUB -> SocialHub(
                    error = sessionError ?: state.localError,
                    onCreate = viewModel::openCreate,
                    onJoin = viewModel::openJoin,
                )
                SocialStep.JOIN -> JoinRoomPane(
                    code = state.joinCode,
                    error = sessionError ?: state.localError,
                    onCodeChange = viewModel::updateJoinCode,
                    onJoin = viewModel::joinRoom,
                )
                SocialStep.CREATE -> CreateRoomPane(
                    state = state,
                    onKind = viewModel::setKind,
                    onCapacity = viewModel::setCapacity,
                    onAddContent = { viewModel.openPicker(false) },
                    onRemove = viewModel::removeFromQueue,
                    onCreate = viewModel::createRoom,
                )
                SocialStep.PICKER -> ContentPickerPane(
                    state = state,
                    onQueryChange = viewModel::onQueryChange,
                    onSelect = viewModel::selectResult,
                    onSeason = viewModel::selectSeason,
                    onEpisode = viewModel::addEpisode,
                    onBackToResults = viewModel::clearSelectedShow,
                    onDone = viewModel::closePicker,
                )
                SocialStep.ROOM -> RoomPane(
                    state = state,
                    room = room,
                    connection = connection,
                    error = sessionError ?: state.localError,
                    isHost = viewModel.session.isHostNow,
                    myId = viewModel.session.myId,
                    onCopyCode = { room?.code?.let { copyToClipboard(context, it) } },
                    onStart = viewModel::startParty,
                    onEnterPlayback = viewModel::requestPlayback,
                    onAddContent = { viewModel.openPicker(true) },
                    onRemoveItem = viewModel::removeQueueItemInRoom,
                    onAssignRole = viewModel::assignRole,
                    onLeave = viewModel::leaveRoom,
                    onTogglePlaying = { playing -> viewModel.session.hostSetPlaying(playing) },
                )
            }
        }
    }
}

@Composable
private fun SocialHub(error: String?, onCreate: () -> Unit, onJoin: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Outlined.People, contentDescription = null, tint = Color.White, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(12.dp))
        Text("Social", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(
            "Assista junto com seus amigos, cada um na sua tela.",
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 15.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        SocialBigButton("Criar sala", "Monte uma sessão e convide seus amigos", Icons.Outlined.Add, onCreate)
        Spacer(Modifier.height(14.dp))
        SocialBigButton("Entrar em sala", "Use o código de 6 caracteres que seu amigo enviou", Icons.Outlined.Login, onJoin)
        if (!error.isNullOrBlank()) {
            Spacer(Modifier.height(18.dp))
            ErrorText(error)
        }
    }
}

@Composable
private fun SocialBigButton(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .background(CardBg, RoundedCornerShape(16.dp))
            .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Accent, modifier = Modifier.size(32.dp))
        Spacer(Modifier.width(16.dp))
        Column {
            Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp)
        }
    }
}

@Composable
private fun JoinRoomPane(code: String, error: String?, onCodeChange: (String) -> Unit, onJoin: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Entrar em uma sala", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text("Digite o código de 6 caracteres compartilhado pelo anfitrião.", color = Color.White.copy(alpha = 0.7f), fontSize = 14.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(
            value = code,
            onValueChange = onCodeChange,
            singleLine = true,
            label = { Text("Código da sala") },
            textStyle = androidx.compose.ui.text.TextStyle(
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 6.sp,
                textAlign = TextAlign.Center,
            ),
            colors = darkFieldColors(),
            modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth(),
        )
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = onJoin,
            enabled = code.length == 6,
            colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.White),
            modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth().height(52.dp),
        ) { Text("Entrar", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
        if (!error.isNullOrBlank()) {
            Spacer(Modifier.height(16.dp))
            ErrorText(error)
        }
    }
}

@Composable
private fun CreateRoomPane(
    state: SocialUiState,
    onKind: (PartyKind) -> Unit,
    onCapacity: (Int) -> Unit,
    onAddContent: () -> Unit,
    onRemove: (String) -> Unit,
    onCreate: () -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Text("Criar sala", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(18.dp))
            SectionLabel("Tipo de sala")
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ChoiceCard(
                    title = "Único",
                    description = "Um filme ou episódio só",
                    selected = state.kind == PartyKind.SOLO,
                    onClick = { onKind(PartyKind.SOLO) },
                    modifier = Modifier.weight(1f),
                )
                ChoiceCard(
                    title = "Maratona",
                    description = "Fila de filmes e episódios",
                    selected = state.kind == PartyKind.MARATHON,
                    onClick = { onKind(PartyKind.MARATHON) },
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(20.dp))
            SectionLabel("Tamanho da sala")
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                (2..5).forEach { size ->
                    val selected = state.capacity == size
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .background(if (selected) Accent else CardBg, RoundedCornerShape(12.dp))
                            .border(1.dp, if (selected) Accent else CardBorder, RoundedCornerShape(12.dp))
                            .clickable { onCapacity(size) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("$size", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text("A sala só começa quando todos entrarem.", color = Color.White.copy(alpha = 0.55f), fontSize = 12.sp)
            Spacer(Modifier.height(22.dp))
            SectionLabel(if (state.kind == PartyKind.SOLO) "Conteúdo" else "Fila da maratona")
            Spacer(Modifier.height(8.dp))
            if (state.kind == PartyKind.MARATHON && state.queue.isNotEmpty()) {
                state.queue.forEachIndexed { index, item ->
                    QueueRow(index = index + 1, item = item, isCurrent = false, onRemove = { onRemove(item.key) })
                    Spacer(Modifier.height(8.dp))
                }
                Spacer(Modifier.height(6.dp))
            } else if (state.queue.isNotEmpty()) {
                val item = state.queue.first()
                QueueRow(index = 1, item = item, isCurrent = false, onRemove = { onRemove(item.key) })
                Spacer(Modifier.height(10.dp))
            }
            OutlinedButton(
                onClick = onAddContent,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    when {
                        state.kind == PartyKind.SOLO && state.queue.isNotEmpty() -> "Trocar conteúdo"
                        state.kind == PartyKind.SOLO -> "Escolher filme ou episódio"
                        state.queue.isEmpty() -> "Adicionar à fila"
                        else -> "Adicionar mais à fila"
                    },
                    color = Color.White,
                )
            }
            if (!state.localError.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                ErrorText(state.localError)
            }
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = onCreate,
                enabled = state.queue.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.White),
                modifier = Modifier.fillMaxWidth().height(54.dp),
            ) {
                Text("Criar sala e gerar código", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(40.dp))
        }
    }
}

@Composable
private fun ContentPickerPane(
    state: SocialUiState,
    onQueryChange: (String) -> Unit,
    onSelect: (MediaItem) -> Unit,
    onSeason: (Int) -> Unit,
    onEpisode: (com.arflix.tv.data.model.Episode) -> Unit,
    onBackToResults: () -> Unit,
    onDone: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    state.selectedShow != null -> state.selectedShow.title
                    state.pickerForRoom -> "Adicionar à fila"
                    else -> "Escolher conteúdo"
                },
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "Fila: ${state.queue.size}",
                color = Color.White.copy(alpha = 0.65f),
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 10.dp),
            )
            OutlinedButton(onClick = onDone) { Text("Concluir", color = Color.White) }
        }
        Spacer(Modifier.height(8.dp))

        if (state.selectedShow == null) {
            OutlinedTextField(
                value = state.query,
                onValueChange = onQueryChange,
                singleLine = true,
                placeholder = { Text("Buscar filmes ou séries…") },
                colors = darkFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            when {
                state.searching -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Accent)
                }
                state.results.isEmpty() -> Box(Modifier.fillMaxSize().padding(top = 30.dp), contentAlignment = Alignment.TopCenter) {
                    Text(
                        if (state.query.trim().length < 2) "Digite pelo menos 2 letras para buscar." else "Nenhum resultado encontrado.",
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 14.sp,
                    )
                }
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(state.results, key = { "${it.mediaType}_${it.id}" }) { item ->
                        ContentRow(
                            title = item.title,
                            subtitle = listOfNotNull(
                                if (item.mediaType == MediaType.TV) "Série" else "Filme",
                                item.year.takeIf { it.isNotBlank() },
                            ).joinToString(" • "),
                            onClick = { onSelect(item) },
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(onClick = onBackToResults) { Text("Resultados", color = Color.White) }
                state.seasons.forEach { season ->
                    val selected = state.selectedSeason == season
                    Box(
                        modifier = Modifier
                            .background(if (selected) Accent else CardBg, RoundedCornerShape(10.dp))
                            .border(1.dp, if (selected) Accent else CardBorder, RoundedCornerShape(10.dp))
                            .clickable { onSeason(season) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Text("Temporada $season", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            if (state.loadingContent) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Accent) }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(state.episodes, key = { "${it.seasonNumber}_${it.episodeNumber}_${it.id}" }) { episode ->
                        ContentRow(
                            title = "E${episode.episodeNumber} • ${episode.name}",
                            subtitle = listOfNotNull(
                                "T${episode.identity.displaySeason}",
                                episode.runtime.takeIf { it > 0 }?.let { "${it} min" },
                                if (state.queue.any { it.key == "tv:${state.selectedShow.id}:s${episode.identity.displaySeason}e${episode.identity.displayEpisode}" }) "Na fila" else null,
                            ).joinToString(" • "),
                            onClick = { onEpisode(episode) },
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun RoomPane(
    state: SocialUiState,
    room: PartyRoomState?,
    connection: PartyConnection,
    error: String?,
    isHost: Boolean,
    myId: String,
    onCopyCode: () -> Unit,
    onStart: () -> Unit,
    onEnterPlayback: () -> Unit,
    onAddContent: () -> Unit,
    onRemoveItem: (String) -> Unit,
    onAssignRole: (String, PartyRole) -> Unit,
    onLeave: () -> Unit,
    onTogglePlaying: (Boolean) -> Unit,
) {
    if (room == null) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            when (connection) {
                PartyConnection.CONNECTING, PartyConnection.RECONNECTING -> {
                    CircularProgressIndicator(color = Accent)
                    Spacer(Modifier.height(14.dp))
                    Text(if (connection == PartyConnection.CONNECTING) "Conectando à sala…" else "Reconectando…", color = Color.White, fontSize = 16.sp)
                }
                else -> {
                    if (!error.isNullOrBlank()) {
                        ErrorText(error)
                        Spacer(Modifier.height(16.dp))
                    }
                    Button(
                        onClick = onLeave,
                        colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.White),
                    ) { Text("Voltar ao Social") }
                }
            }
        }
        return
    }

    val me = room.members.firstOrNull { it.id == myId }
    val canEditQueue = room.kind == PartyKind.MARATHON &&
        (isHost || me?.role == PartyRole.DIRECTOR)

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (room.kind == PartyKind.SOLO) "Sala Única" else "Sala Maratona",
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        when (room.status) {
                            PartyStatus.LOBBY -> if (isHost) "Aguardando todos entrarem para liberar o play" else "Aguardando o anfitrião iniciar"
                            PartyStatus.PLAYING -> "Assistindo juntos"
                            PartyStatus.PAUSED -> "Pausado"
                            PartyStatus.ENDED -> "Sessão encerrada — o progresso foi salvo"
                        },
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 13.sp,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("Código da sala", color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            room.code,
                            color = Accent,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 4.sp,
                            modifier = Modifier.clickable(onClick = onCopyCode),
                        )
                        Spacer(Modifier.width(10.dp))
                        OutlinedButton(onClick = onCopyCode) { Text("Copiar", color = Color.White) }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Membros ${room.members.size}/${room.capacity}",
                color = Color.White.copy(alpha = 0.75f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(18.dp))
        }

        items(room.members, key = { it.id }) { member ->
            Row(
                modifier = Modifier.fillMaxWidth()
                    .background(CardBg, RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.People, contentDescription = null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        member.name + if (member.id == myId) " (você)" else "",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        when (member.role) {
                            PartyRole.HOST -> "Anfitrião"
                            PartyRole.DIRECTOR -> "Diretor"
                            PartyRole.SPECTATOR -> "Espectador"
                        },
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 12.sp,
                    )
                }
                if (isHost && room.kind == PartyKind.MARATHON && room.status == PartyStatus.LOBBY && member.id != room.hostId) {
                    if (member.role != PartyRole.SPECTATOR) {
                        OutlinedButton(onClick = { onAssignRole(member.id, PartyRole.SPECTATOR) }) {
                            Text("Espectador", color = Color.White, fontSize = 12.sp)
                        }
                    }
                    if (member.role != PartyRole.DIRECTOR) {
                        OutlinedButton(onClick = { onAssignRole(member.id, PartyRole.DIRECTOR) }) {
                            Text("Diretor", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        item {
            Spacer(Modifier.height(10.dp))
            when {
                room.status == PartyStatus.ENDED -> {
                    Text("A sala foi encerrada. Cada pessoa continua de onde parou.", color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp)
                    Spacer(Modifier.height(12.dp))
                }
                room.status != PartyStatus.LOBBY -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = onEnterPlayback,
                            colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.White),
                            modifier = Modifier.weight(1f).height(50.dp),
                        ) { Text("Entrar na reprodução", fontWeight = FontWeight.SemiBold) }
                        if (isHost) {
                            OutlinedButton(
                                onClick = { onTogglePlaying(room.status != PartyStatus.PLAYING) },
                                modifier = Modifier.height(50.dp),
                            ) { Text(if (room.status == PartyStatus.PLAYING) "Pausar" else "Retomar", color = Color.White) }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                isHost -> {
                    Button(
                        onClick = onStart,
                        enabled = room.isFull,
                        colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.White),
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) {
                        Text(
                            if (room.isFull) "Iniciar para todos" else "Faltam ${room.capacity - room.members.size} pessoa(s)",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                }
                else -> {
                    Text("Sala cheia! O anfitrião já pode dar play.", color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp)
                    Spacer(Modifier.height(12.dp))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionLabel(if (room.kind == PartyKind.SOLO) "Conteúdo" else "Fila da maratona")
                Spacer(Modifier.weight(1f))
                if (canEditQueue && room.status == PartyStatus.LOBBY) {
                    OutlinedButton(onClick = onAddContent) {
                        Icon(Icons.Outlined.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Adicionar", color = Color.White)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        items(room.queue.withIndex().toList(), key = { it.value.key }) { indexed ->
            val item = indexed.value
            QueueRow(
                index = indexed.index + 1,
                item = item,
                isCurrent = room.currentIndex == indexed.index && room.status != PartyStatus.LOBBY,
                onRemove = if (canEditQueue && room.status == PartyStatus.LOBBY) ({ onRemoveItem(item.key) }) else null,
            )
            Spacer(Modifier.height(8.dp))
        }

        item {
            if (!error.isNullOrBlank()) {
                ErrorText(error)
                Spacer(Modifier.height(12.dp))
            }
            Spacer(Modifier.height(14.dp))
            OutlinedButton(
                onClick = onLeave,
                modifier = Modifier.fillMaxWidth().height(50.dp),
            ) { Text(if (isHost) "Encerrar sala" else "Sair da sala", color = Color.White) }
            Spacer(Modifier.height(40.dp))
        }
    }
}

@Composable
private fun QueueRow(index: Int, item: PartyQueueItem, isCurrent: Boolean, onRemove: (() -> Unit)?) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .background(if (isCurrent) Accent.copy(alpha = 0.16f) else CardBg, RoundedCornerShape(12.dp))
            .border(1.dp, if (isCurrent) Accent else CardBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$index", color = Accent, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(28.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.title + if (item.subtitle.isNotBlank()) " — ${item.subtitle}" else "",
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                buildString {
                    append(if (item.mediaType == MediaType.MOVIE) "Filme" else "Episódio")
                    if (item.addedBy.isNotBlank()) append(" • adicionado por ${item.addedBy}")
                },
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 11.sp,
            )
        }
        if (isCurrent) {
            Text("Assistindo", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
        }
        if (onRemove != null) {
            OutlinedButton(onClick = onRemove, modifier = Modifier.height(36.dp)) {
                Icon(Icons.Outlined.Delete, contentDescription = "Remover", tint = Color.White, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun ContentRow(title: String, subtitle: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth()
            .background(CardBg, RoundedCornerShape(12.dp))
            .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ChoiceCard(title: String, description: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(if (selected) Accent.copy(alpha = 0.18f) else CardBg, RoundedCornerShape(14.dp))
            .border(1.dp, if (selected) Accent else CardBorder, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
    ) {
        Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(2.dp))
        Text(description, color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp)
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text.uppercase(), color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
}

@Composable
private fun ErrorText(text: String) {
    Text(
        text,
        color = Color(0xFFFF6B6B),
        fontSize = 13.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun darkFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Color.White,
    unfocusedTextColor = Color.White,
    focusedBorderColor = Accent,
    unfocusedBorderColor = CardBorder,
    focusedLabelColor = Accent,
    unfocusedLabelColor = Color.White.copy(alpha = 0.6f),
    cursorColor = Accent,
    focusedPlaceholderColor = Color.White.copy(alpha = 0.5f),
    unfocusedPlaceholderColor = Color.White.copy(alpha = 0.5f),
)

private fun copyToClipboard(context: Context, text: String) {
    runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("room_code", text))
    }
}
