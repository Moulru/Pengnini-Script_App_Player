package com.pengnini.app.ui.comic

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.ViewDay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.SubcomposeAsyncImage
import com.pengnini.app.KeyBus
import com.pengnini.app.R
import com.pengnini.app.ui.player.findActivity
import kotlinx.coroutines.launch

private val Accent = com.pengnini.app.ui.theme.Tone.accent

/**
 * 만화 뷰어. 로컬·온라인 공용.
 * - 넘기기: 쪽(왼→오) / 쪽(오→왼, 일본 만화) / 세로 스크롤(웹툰) — 상단 버튼 하나로 고른다.
 * - 화면 왼쪽·오른쪽 1/3 탭 = 넘기기, 가운데 탭 = 메뉴. 두 번 탭 = 확대, 두 손가락 = 확대·이동.
 * - 볼륨 키로 넘기기(설정).
 * 떠 있는 미니 플레이어는 앱 최상단에 그려지므로 영상을 틀어 둔 채 읽을 수 있다.
 */
@Composable
fun ReaderScreen(onBack: () -> Unit, vm: ReaderViewModel = viewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    val volumeKeys by vm.volumeKeys.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current

    BackHandler(onBack = onBack)

    // 몰입 모드: 시스템 바 숨김 + 화면 켜짐 유지
    DisposableEffect(Unit) {
        val activity = context.findActivity()
        activity?.let { com.pengnini.app.ui.common.ScreenModes.enterImmersive(it.window, view) }
        com.pengnini.app.ui.common.ScreenModes.keepScreenOn(view)
        onDispose {
            activity?.let { com.pengnini.app.ui.common.ScreenModes.exitImmersive(it.window, view) }
            com.pengnini.app.ui.common.ScreenModes.releaseScreenOn(view)
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when {
            ui.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
            ui.error != null || ui.pages.isEmpty() -> Column(
                Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.reader_load_failed), color = Color.White)
                Row {
                    TextButton(onClick = { vm.load() }) { Text(stringResource(R.string.action_retry)) }
                    TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) }
                }
            }
            else -> ReaderContent(
                title = ui.title,
                pages = ui.pages,
                start = ui.startPage,
                mode = mode,
                volumeKeys = volumeKeys,
                onPage = vm::onPage,
                onMode = vm::setMode,
                onBack = onBack,
                refresh = if (vm.isOnline) vm::refreshRules else null,
            )
        }
    }
}

@Composable
private fun ReaderContent(
    title: String,
    pages: List<ReaderPage>,
    start: Int,
    mode: String,
    volumeKeys: Boolean,
    onPage: (Int) -> Unit,
    onMode: (String) -> Unit,
    onBack: () -> Unit,
    refresh: (suspend () -> Unit)?,
) {
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    val vertical = mode == "vertical"
    val rtl = mode == "rtl"
    val pager = rememberPagerState(initialPage = start) { pages.size }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = start)

    // 모드를 바꿔도 보던 쪽을 유지한다.
    var current by remember { mutableStateOf(start) }
    LaunchedEffect(vertical) {
        if (vertical) list.scrollToItem(current) else pager.scrollToPage(current)
    }
    LaunchedEffect(vertical) {
        // 세로 보기는 마지막 쪽이 화면 맨 위까지 올라오지 못할 수 있다 → 끝까지 내렸으면 마지막 쪽으로 본다.
        val flow = if (vertical) snapshotFlow {
            val scrolled = list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0
            if (scrolled && !list.canScrollForward && list.layoutInfo.visibleItemsInfo.isNotEmpty()) {
                pages.lastIndex
            } else {
                list.firstVisibleItemIndex
            }
        } else snapshotFlow { pager.currentPage }
        flow.collect {
            current = it
            onPage(it)
        }
    }

    fun go(delta: Int) {
        val target = (current + delta).coerceIn(0, pages.lastIndex)
        scope.launch {
            if (vertical) {
                // 세로 스크롤은 한 화면의 80%만큼 이동(쪽 단위로 뛰면 긴 웹툰 쪽에서 건너뛴다).
                val h = list.layoutInfo.viewportSize.height
                list.scrollBy(delta * h * 0.8f)
            } else {
                pager.scrollToPage(target)
            }
        }
    }

    val goRef by rememberUpdatedState(::go)
    DisposableEffect(volumeKeys) {
        if (volumeKeys) {
            KeyBus.handler = { code ->
                goRef(if (code == KeyEvent.KEYCODE_VOLUME_DOWN) 1 else -1)
                true
            }
        }
        onDispose { KeyBus.handler = null }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val widthPx = constraints.maxWidth.toFloat()
        val onTap: (Offset) -> Unit = { pos ->
            val third = widthPx / 3f
            when {
                vertical -> menu = !menu
                pos.x < third -> go(if (rtl) 1 else -1)
                pos.x > widthPx - third -> go(if (rtl) -1 else 1)
                else -> menu = !menu
            }
        }
        if (vertical) {
            LazyColumn(
                state = list,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) { detectTapGestures(onTap = { menu = !menu }) },
            ) {
                itemsIndexed(pages, key = { i, _ -> i }) { _, p ->
                    PageImage(p, fillWidth = true, refresh = refresh)
                }
            }
        } else {
            HorizontalPager(
                state = pager,
                reverseLayout = rtl,
                beyondViewportPageCount = 1,
                modifier = Modifier.fillMaxSize(),
                key = { it },
            ) { i ->
                ZoomablePage(onTap = onTap) { PageImage(pages[i], fillWidth = false, refresh = refresh) }
            }
        }

        AnimatedVisibility(menu, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.8f), Color.Transparent)))
                    .padding(start = 4.dp, end = 8.dp, top = 20.dp, bottom = 24.dp),
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, tint = Color.White)
                }
                Text(
                    title,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                ModeButton(mode, onMode)
            }
        }
        AnimatedVisibility(menu, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
                    .padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 20.dp),
            ) {
                var drag by remember { mutableFloatStateOf(-1f) }
                Text(
                    "${(if (drag >= 0) drag.toInt() else current) + 1} / ${pages.size}",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                if (pages.size > 1) {
                    Slider(
                        value = if (drag >= 0) drag else current.toFloat(),
                        onValueChange = { drag = it },
                        onValueChangeFinished = {
                            val t = drag.toInt()
                            drag = -1f
                            scope.launch { if (vertical) list.scrollToItem(t) else pager.scrollToPage(t) }
                        },
                        valueRange = 0f..pages.lastIndex.toFloat(),
                        colors = SliderDefaults.colors(inactiveTrackColor = com.pengnini.app.ui.theme.Tone.s3, thumbColor = Accent, activeTrackColor = Accent),
                        modifier = Modifier.graphicsLayer { scaleX = if (rtl) -1f else 1f },
                    )
                }
            }
        }
    }
}

@Composable
private fun ModeButton(mode: String, onMode: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Outlined.ViewDay, contentDescription = stringResource(R.string.reader_mode), tint = Color.White)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            listOf(
                "ltr" to R.string.reader_mode_ltr,
                "rtl" to R.string.reader_mode_rtl,
                "vertical" to R.string.reader_mode_vertical,
            ).forEach { (key, label) ->
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(label),
                            color = if (key == mode) Accent else Color.Unspecified,
                            fontWeight = if (key == mode) FontWeight.Bold else FontWeight.Normal,
                        )
                    },
                    onClick = {
                        onMode(key)
                        open = false
                    },
                )
            }
        }
    }
}

/** @param refresh 온라인 쪽이면 실패 후 다시 받기 전에 할 일. 한 번은 자동으로, 그다음은 버튼으로 다시 받는다. */
@Composable
private fun PageImage(page: ReaderPage, fillWidth: Boolean, refresh: (suspend () -> Unit)?) {
    val scope = rememberCoroutineScope()
    var attempt by remember { mutableIntStateOf(0) }
    // 세로 모드는 너비에 맞춰 원래 비율대로, 쪽 모드는 화면 안에 맞춘다.
    val mod = if (fillWidth) {
        page.ratio?.let { Modifier.fillMaxWidth().aspectRatio(it) } ?: Modifier.fillMaxWidth().heightIn(min = 120.dp)
    } else {
        Modifier.fillMaxSize()
    }
    key(attempt) {
        SubcomposeAsyncImage(
            model = page.model,
            contentDescription = null,
            contentScale = if (fillWidth) ContentScale.FillWidth else ContentScale.Fit,
            modifier = mod,
            loading = {
                Box(Modifier.fillMaxWidth().heightIn(min = 320.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color.White.copy(alpha = 0.5f), modifier = Modifier.width(28.dp))
                }
            },
            error = {
                val auto = refresh != null && attempt == 0
                if (auto) {
                    LaunchedEffect(Unit) {
                        refresh?.invoke()
                        attempt = 1
                    }
                }
                Box(Modifier.fillMaxWidth().heightIn(min = 320.dp), contentAlignment = Alignment.Center) {
                    if (auto) {
                        CircularProgressIndicator(color = Color.White.copy(alpha = 0.5f), modifier = Modifier.width(28.dp))
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Outlined.BrokenImage, null, tint = Color.White.copy(alpha = 0.5f))
                            if (refresh != null) {
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            refresh()
                                            attempt++
                                        }
                                    },
                                ) { Text(stringResource(R.string.action_retry)) }
                            }
                        }
                    }
                }
            },
        )
    }
}

/**
 * 쪽 모드 확대. 한 손가락 끌기는 확대돼 있을 때만 가로챈다 — 평소엔 그대로 페이저가 넘긴다.
 * 두 번 탭 = 2.5배 ↔ 원래, 두 손가락 = 자유 확대.
 */
@Composable
private fun ZoomablePage(onTap: (Offset) -> Unit, content: @Composable () -> Unit) {
    // 모드·화면 폭이 바뀌어도 최신 판정을 쓰게(pointerInput(Unit)은 처음 람다를 붙잡는다).
    val tap by rememberUpdatedState(onTap)
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { tap(it) },
                    onDoubleTap = { pos ->
                        if (scale > 1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.5f
                            // 누른 곳이 그 자리에 남도록 확대 중심을 옮긴다.
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            offset = Offset((cx - pos.x) * 1.5f, (cy - pos.y) * 1.5f)
                        }
                    },
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        if (fingers >= 2 || scale > 1f) {
                            val newScale = (scale * event.calculateZoom()).coerceIn(1f, 5f)
                            val maxX = size.width * (newScale - 1f) / 2f
                            val maxY = size.height * (newScale - 1f) / 2f
                            val pan = event.calculatePan()
                            scale = newScale
                            offset = if (newScale <= 1f) {
                                Offset.Zero
                            } else {
                                Offset(
                                    (offset.x + pan.x).coerceIn(-maxX, maxX),
                                    (offset.y + pan.y).coerceIn(-maxY, maxY),
                                )
                            }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}
