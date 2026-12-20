package com.arflix.tv.ui.screens.social

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.People
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.arflix.tv.R
import com.arflix.tv.data.model.Profile
import com.arflix.tv.ui.components.AppTopBar
import com.arflix.tv.ui.components.AppTopBarContentTopInset
import com.arflix.tv.ui.components.ReconcileTopBarFocus
import com.arflix.tv.ui.components.SidebarItem
import com.arflix.tv.ui.components.SocialNavigation
import com.arflix.tv.ui.components.topBarFocusedItem
import com.arflix.tv.ui.components.topBarMaxIndex
import com.arflix.tv.ui.components.topBarSelectedIndex
import com.arflix.tv.util.LocalDeviceType
import com.arflix.tv.ui.focus.mirrorHorizontalForRtl
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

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
) {
    val touch = LocalDeviceType.current.isTouchDevice()
    val hasProfile = currentProfile != null
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    var topFocused by remember { mutableStateOf(false) }
    var topIndex by remember { mutableIntStateOf(topBarSelectedIndex(SidebarItem.SOCIAL, hasProfile).coerceAtLeast(0)) }
    ReconcileTopBarFocus(topIndex, hasProfile) { topIndex = it }
    val topFocus = remember { FocusRequester() }

    BackHandler {
        if (!touch && !topFocused) runCatching { topFocus.requestFocus() } else onBack()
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
                .then(if (touch) Modifier.statusBarsPadding() else Modifier.padding(top = AppTopBarContentTopInset))
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.People,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.35f),
                modifier = Modifier.size(64.dp),
            )
            androidx.compose.foundation.layout.Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.nav_social),
                color = Color.White,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
            )
            androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.social_coming_soon),
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}
