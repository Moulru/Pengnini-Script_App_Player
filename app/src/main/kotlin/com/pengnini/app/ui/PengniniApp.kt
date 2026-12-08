package com.pengnini.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.pengnini.app.ui.common.HandyStatusDot
import com.pengnini.app.ui.common.bounceClick
import com.pengnini.app.ui.common.glassEdge
import com.pengnini.app.ui.common.usesRail
import com.pengnini.app.ui.theme.Tone
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavController
import androidx.navigation.NavDestination
import androidx.navigation.NavOptionsBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.pengnini.app.R
import com.pengnini.app.ui.folder.FolderScreen
import com.pengnini.app.ui.folder.FolderVideosScreen
import com.pengnini.app.ui.library.LibraryScreen
import com.pengnini.app.ui.lock.LockScreen
import com.pengnini.app.ui.player.FullPlayer
import com.pengnini.app.ui.player.MiniPlayerHost
import com.pengnini.app.ui.comic.ComicScreen
import com.pengnini.app.ui.comic.ReaderScreen
import com.pengnini.app.ui.voice.VoiceScreen
import com.pengnini.app.ui.voice.VoiceWorkScreen
import com.pengnini.app.AppLock
import com.pengnini.app.Container
import com.pengnini.app.playback.Presentation
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first
import com.pengnini.app.ui.settings.SettingsCategoryScreen
import com.pengnini.app.ui.settings.SettingsScreen
import com.pengnini.app.ui.splash.SplashScreen

object Routes {
    const val SPLASH = "splash"
    const val LOCK = "lock"
    const val LIBRARY = "library"
    const val COMICS = "comics"
    const val READER = "reader/{src}/{key}"
    const val VOICE = "voice"
    const val VOICE_WORK = "voice/{uri}"
    const val FOLDERS = "folders"
    const val FOLDER_VIDEOS = "folders/{bucketKey}"
    const val SETTINGS = "settings"
    const val SETTINGS_CATEGORY = "settings/{cat}"
    fun settingsCategory(cat: String) = "settings/$cat"
    fun folderVideos(bucketKey: String) = "folders/${android.net.Uri.encode(bucketKey)}"
    fun reader(src: String, key: String) = "reader/$src/${android.net.Uri.encode(android.net.Uri.encode(key))}"
    fun voiceWork(uri: String) = "voice/${android.net.Uri.encode(android.net.Uri.encode(uri))}"
}

/** 하단 탭이 보이는 목적지. 플레이어·잠금·스플래시는 전체화면이라 제외. */
private val BAR_ROUTES = setOf(
    Routes.LIBRARY,
    Routes.COMICS,
    Routes.VOICE,
    Routes.VOICE_WORK,
    Routes.FOLDERS,
    Routes.FOLDER_VIDEOS,
    Routes.SETTINGS,
    Routes.SETTINGS_CATEGORY,
)

/** 탭 사이 이동은 계층 이동이 아니므로 slide 대신 fade. */
private val TAB_ROOTS = setOf(Routes.LIBRARY, Routes.COMICS, Routes.VOICE, Routes.FOLDERS, Routes.SETTINGS)

private const val SLIDE_DURATION_MS = 280
private const val FADE_DURATION_MS = 220

private enum class Tab(val route: String, val icon: ImageVector, val labelRes: Int) {
    VIDEO(Routes.LIBRARY, Icons.Outlined.VideoLibrary, R.string.nav_video),
    COMIC(Routes.COMICS, Icons.AutoMirrored.Outlined.MenuBook, R.string.nav_comic),
    VOICE(Routes.VOICE, Icons.Outlined.Headphones, R.string.nav_voice),
    FOLDERS(Routes.FOLDERS, Icons.Outlined.Folder, R.string.nav_folders),
    SETTINGS(Routes.SETTINGS, Icons.Outlined.Settings, R.string.nav_settings),
}

// 빠른 더블 탭으로 인한 중복 navigate / popBackStack 방지.
// 전환 중에는 currentBackStackEntry의 lifecycle이 STARTED/CREATED 상태라 RESUMED일 때만 통과.
private fun NavController.safeNavigate(
    route: String,
    builder: NavOptionsBuilder.() -> Unit = {},
) {
    val state = currentBackStackEntry?.lifecycle?.currentState
    if (state == null || state == Lifecycle.State.RESUMED) {
        navigate(route, builder)
    }
}

private fun NavController.safePop() {
    val state = currentBackStackEntry?.lifecycle?.currentState
    if (state == null || state == Lifecycle.State.RESUMED) {
        popBackStack()
    }
}

/**
 * 탭 전환. 탭 스택을 쌓지 않고, 각 탭이 보던 위치는 저장·복원한다.
 * 이미 그 탭이면 아무 것도 하지 않는다(같은 화면 재생성 방지).
 */
private fun NavController.navigateTab(route: String) {
    val dest = currentDestination
    if (dest?.isIn(route) == true) {
        // 같은 탭을 다시 누르면 그 탭의 첫 화면으로 되돌아간다.
        if (dest.route != route) popBackStack(route, inclusive = false)
        return
    }
    safeNavigate(route) {
        // 탭은 서로 쌓이지 않게 홈까지 정리하고, 각 탭이 보던 위치는 저장·복원한다.
        popUpTo(Routes.LIBRARY) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/** 현재 목적지가 해당 탭(또는 그 탭의 하위 화면)인지. */
private fun NavDestination.isIn(tabRoute: String): Boolean = when (tabRoute) {
    Routes.FOLDERS -> route == Routes.FOLDERS || route == Routes.FOLDER_VIDEOS
    Routes.SETTINGS -> route == Routes.SETTINGS || route == Routes.SETTINGS_CATEGORY
    Routes.VOICE -> route == Routes.VOICE || route == Routes.VOICE_WORK
    else -> route == tabRoute
}

@Composable
fun PengniniApp() {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    val barVisible = currentRoute in BAR_ROUTES
    val playback = Container.playback
    val presentation by playback.presentation.collectAsStateWithLifecycle()

    // 로비(첫 탭 화면)에 들어오면 한 번, 설정에 따라 기기를 미리 연결해 둔다.
    var lobbyReached by remember { mutableStateOf(false) }
    LaunchedEffect(barVisible) {
        if (barVisible && !lobbyReached) {
            lobbyReached = true
            if (Container.prefs.handyAutoConnect.first()) Container.handyLink.connect()
            else Container.handyLink.refreshKeyState()
        }
    }

    val rail = com.pengnini.app.ui.common.usesSideNav()
    // 휴대폰 가로(높이가 낮음)는 폭이 좁은 사이드바.
    val railWidth = if (usesRail()) RAIL_WIDTH else RAIL_WIDTH_COMPACT
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomBar = barVisible && !rail
    val tabIndex = Tab.entries.indexOfFirst { backStackEntry?.destination?.isIn(it.route) == true }.coerceAtLeast(0)

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.linearGradient(listOf(Tone.bgTop, Tone.bg, Tone.bg))),
    ) {
        // 가로·세로로 바뀌어도 화면(NavHost)은 같은 자리에 두고 여백만 바꾼다 — 보던 위치가 유지되게.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = if (barVisible && rail) railWidth else 0.dp,
                    bottom = if (bottomBar) BAR_HEIGHT + navBottom else 0.dp,
                )
                // 가로일 때 옆 내비게이션 바·노치 자리를 비운다(만화 뷰어는 검은 화면을 끝까지 쓰고 메뉴만 따로 비킨다).
                .then(if (currentRoute != Routes.READER) Modifier.windowInsetsPadding(com.pengnini.app.ui.common.SideSafeInsets) else Modifier)
                // 밀려 들어오고 나가는 화면이 사이드바·하단바 위로 비치지 않게 안쪽에서 자른다.
                .clipToBounds()
                // 하단바가 내비게이션 바 자리를 이미 덮으므로 각 화면이 여백을 또 잡지 않게 한다.
                .then(if (bottomBar) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier),
        ) {
            NavHost(
                navController = navController,
                startDestination = Routes.SPLASH,
                modifier = Modifier.fillMaxSize(),
                // 일반 화면 간 전환은 slide, Player·탭 이동은 fade
                enterTransition = {
                    if (isFadeTransition(initialState.destination.route, targetState.destination.route)) {
                        fadeIn(tween(FADE_DURATION_MS)) + slideInVertically(tween(FADE_DURATION_MS)) { it / 70 }
                    } else {
                        slideIntoContainer(
                            towards = AnimatedContentTransitionScope.SlideDirection.Left,
                            animationSpec = tween(SLIDE_DURATION_MS),
                        )
                    }
                },
                exitTransition = {
                    if (isFadeTransition(initialState.destination.route, targetState.destination.route)) {
                        fadeOut(tween(fadeOutMs(initialState.destination.route, targetState.destination.route)))
                    } else {
                        slideOutOfContainer(
                            towards = AnimatedContentTransitionScope.SlideDirection.Left,
                            animationSpec = tween(SLIDE_DURATION_MS),
                        )
                    }
                },
                popEnterTransition = {
                    if (isFadeTransition(initialState.destination.route, targetState.destination.route)) {
                        fadeIn(tween(FADE_DURATION_MS)) + slideInVertically(tween(FADE_DURATION_MS)) { it / 70 }
                    } else {
                        slideIntoContainer(
                            towards = AnimatedContentTransitionScope.SlideDirection.Right,
                            animationSpec = tween(SLIDE_DURATION_MS),
                        )
                    }
                },
                popExitTransition = {
                    if (isFadeTransition(initialState.destination.route, targetState.destination.route)) {
                        fadeOut(tween(fadeOutMs(initialState.destination.route, targetState.destination.route)))
                    } else {
                        slideOutOfContainer(
                            towards = AnimatedContentTransitionScope.SlideDirection.Right,
                            animationSpec = tween(SLIDE_DURATION_MS),
                        )
                    }
                },
            ) {
                composable(Routes.SPLASH) {
                    SplashScreen(
                        libraryRoute = Routes.LIBRARY,
                        lockRoute = Routes.LOCK,
                        onNavigate = { route ->
                            navController.safeNavigate(route) {
                                popUpTo(Routes.SPLASH) { inclusive = true }
                            }
                        },
                    )
                }
                composable(Routes.LOCK) {
                    if (AppLock.passed) {
                        LaunchedEffect(Unit) {
                            // 한 번뿐인 이동이라 생명주기 검사로 버려지면 잠금 화면에 갇힌다 → 바로 이동.
                            navController.navigate(Routes.LIBRARY) {
                                popUpTo(Routes.LOCK) { inclusive = true }
                            }
                        }
                    } else {
                        LockScreen(onUnlocked = { AppLock.passed = true })
                    }
                }
                composable(Routes.LIBRARY) {
                    LibraryScreen(onOpenPlayer = { uri -> playback.playVideo(uri) })
                }
                composable(Routes.COMICS) {
                    ComicScreen(
                        onOpenLocal = { uri -> navController.safeNavigate(Routes.reader("local", uri)) },
                        onOpenOnline = { id -> navController.safeNavigate(Routes.reader("hitomi", id.toString())) },
                    )
                }
                composable(
                    route = Routes.READER,
                    arguments = listOf(
                        navArgument("src") { type = NavType.StringType },
                        navArgument("key") { type = NavType.StringType },
                    ),
                ) {
                    ReaderScreen(onBack = { navController.safePop() })
                }
                composable(Routes.VOICE) {
                    VoiceScreen(onOpenWork = { uri -> navController.safeNavigate(Routes.voiceWork(uri)) })
                }
                composable(
                    route = Routes.VOICE_WORK,
                    arguments = listOf(navArgument("uri") { type = NavType.StringType }),
                ) { entry ->
                    VoiceWorkScreen(
                        workUri = android.net.Uri.decode(entry.arguments?.getString("uri").orEmpty()),
                        onBack = { navController.safePop() },
                    )
                }
                composable(Routes.FOLDERS) {
                    FolderScreen(
                        onOpenBucket = { key -> navController.safeNavigate(Routes.folderVideos(key)) },
                    )
                }
                composable(
                    route = Routes.FOLDER_VIDEOS,
                    arguments = listOf(navArgument("bucketKey") { type = NavType.StringType }),
                ) {
                    FolderVideosScreen(
                        onBack = { navController.safePop() },
                        onOpenPlayer = { uri -> playback.playVideo(uri) },
                    )
                }
                composable(Routes.SETTINGS) {
                    SettingsScreen(
                        showBack = false,
                        onOpenCategory = { cat -> navController.safeNavigate(Routes.settingsCategory(cat)) },
                    )
                }
                composable(
                    route = Routes.SETTINGS_CATEGORY,
                    arguments = listOf(navArgument("cat") { type = NavType.StringType }),
                ) { entry ->
                    val cat = entry.arguments?.getString("cat") ?: ""
                    SettingsCategoryScreen(
                        category = cat,
                        onBack = { navController.safePop() },
                    )
                }
            }

        }

        if (barVisible) {
            if (rail) {
                SideRail(tabIndex, railWidth, { navController.navigateTab(it.route) }, Modifier.align(Alignment.CenterStart))
            } else {
                BottomTabs(tabIndex, navBottom, { navController.navigateTab(it.route) }, Modifier.align(Alignment.BottomCenter))
            }
        }
        // 앱 전역 재생기 표시. 내비게이션 위에 겹쳐 그려서 어느 화면에서든 미니 플레이어가 보인다.
        // 스플래시·잠금 화면 위에는 그리지 않는다(잠금 우회 방지).
        val gated = currentRoute == null || currentRoute == Routes.SPLASH || currentRoute == Routes.LOCK
        if (!gated) {
            MiniPlayerHost(bottomInset = if (bottomBar) navBottom + BAR_HEIGHT else navBottom)
            // 앱 안 웹 화면(온라인 영상 찾기·로그인). 하단 메뉴까지 덮는 맨 위 층.
            com.pengnini.app.ui.online.BrowserHost()
            if (presentation == Presentation.FULL) FullPlayer()
        }
    }
}

private val RAIL_WIDTH = 92.dp
private val RAIL_WIDTH_COMPACT = 80.dp
private val BAR_HEIGHT = 78.dp

/** 가로 태블릿 왼쪽 메뉴. 선택 상자가 아이콘과 글자를 함께 덮고 위아래로 미끄러진다. */
@Composable
private fun SideRail(selected: Int, width: Dp, onSelect: (Tab) -> Unit, modifier: Modifier) {
    val pos by animateFloatAsState(selected.toFloat(), spring(0.72f, Spring.StiffnessMediumLow), label = "rail")
    Row(modifier.windowInsetsPadding(com.pengnini.app.ui.common.SideSafeInsets.only(WindowInsetsSides.Start)).fillMaxHeight().width(width)) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().statusBarsPadding().navigationBarsPadding().padding(vertical = 10.dp)) {
            // 휴대폰 가로는 높이가 낮아 탭 칸을 줄이고 앱 이름을 뺀다 — 그대로 두면 아래 탭이 화면 밖으로 밀렸다.
            val n = Tab.entries.size
            val dot = 24.dp
            val title = maxHeight >= 72.dp * n + dot + 44.dp
            val item = if (title) 72.dp else ((maxHeight - dot) / n).coerceIn(44.dp, 72.dp)
            val compact = item < 60.dp
            val boxW = minOf(72.dp, width - 14.dp)
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxSize()) {
                if (title) {
                    Text("Pengnini", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = Tone.text, letterSpacing = (-0.5).sp)
                    Spacer(Modifier.height(18.dp))
                }
                Box {
                    TabBox(Modifier.offset(x = (width - 1.dp - boxW) / 2, y = item * pos + 3.dp).size(boxW, item - 6.dp))
                    Column {
                        Tab.entries.forEachIndexed { i, tab ->
                            TabItem(tab, i == selected, Modifier.size(width - 1.dp, item), compact = compact) { onSelect(tab) }
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                HandyStatusDot()
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(Tone.line))
    }
}

/** 세로 화면·휴대폰 하단바. */
@Composable
private fun BottomTabs(selected: Int, inset: Dp, onSelect: (Tab) -> Unit, modifier: Modifier) {
    val pos by animateFloatAsState(selected.toFloat(), spring(0.72f, Spring.StiffnessMediumLow), label = "bar")
    Column(modifier.fillMaxWidth().background(Tone.bg)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Tone.line))
        BoxWithConstraints(
            Modifier.fillMaxWidth().windowInsetsPadding(com.pengnini.app.ui.common.SideSafeInsets).height(BAR_HEIGHT - 1.dp),
            contentAlignment = Alignment.Center,
        ) {
            val item = minOf(maxWidth / Tab.entries.size, 116.dp)
            Box(Modifier.width(item * Tab.entries.size)) {
                TabBox(Modifier.offset(x = item * pos + (item - 72.dp) / 2, y = 3.dp))
                Row {
                    Tab.entries.forEachIndexed { i, tab ->
                        TabItem(tab, i == selected, Modifier.size(item, 72.dp)) { onSelect(tab) }
                    }
                }
            }
            // 휴대폰은 자리가 없어 상단 칩으로 보여준다.
            if (maxWidth >= 600.dp) HandyStatusDot(Modifier.align(Alignment.CenterEnd).padding(end = 14.dp))
        }
        Spacer(Modifier.height(inset))
    }
}

@Composable
private fun TabBox(modifier: Modifier) {
    val shape = RoundedCornerShape(16.dp)
    Box(modifier.sizeIn(minWidth = 72.dp, minHeight = 66.dp).background(Tone.selected, shape).glassEdge(shape))
}

@Composable
private fun TabItem(tab: Tab, selected: Boolean, modifier: Modifier, compact: Boolean = false, onClick: () -> Unit) {
    val color by animateColorAsState(if (selected) Tone.text else Tone.text2.copy(alpha = 0.8f), label = "tab")
    Column(
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .bounceClick(scale = 0.9f, onClick = onClick)
            .semantics(mergeDescendants = true) { this.selected = selected; role = Role.Tab },
    ) {
        Icon(tab.icon, null, tint = color, modifier = Modifier.size(if (compact) 21.dp else 23.dp))
        Spacer(Modifier.height(if (compact) 2.dp else 7.dp))
        Text(stringResource(tab.labelRes), color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** 만화 뷰어로 드나들 때는 화면 폭이 바뀌므로, 나가는 화면을 바로 지워 밀린 채 겹쳐 보이지 않게 한다. */
private fun fadeOutMs(from: String?, to: String?): Int =
    if (from == Routes.READER || to == Routes.READER) 0 else FADE_DURATION_MS

/**
 * 탭 사이 이동은 slide가 어색해서 fade로 처리한다.
 * 만화 뷰어는 사이드바·하단바가 사라지는 전체 화면이라 밀기 대신 fade로 바꿔치기한다.
 */
private fun isFadeTransition(from: String?, to: String?): Boolean =
    (from in TAB_ROOTS && to in TAB_ROOTS) || from == Routes.READER || to == Routes.READER
