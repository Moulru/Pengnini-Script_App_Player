package com.pengnini.app.ui.player

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.Spring
import com.pengnini.app.ui.common.isWide
import com.pengnini.app.ui.common.glassEdge
import com.pengnini.app.ui.common.bounceClick
import android.view.LayoutInflater
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.pengnini.app.Container
import com.pengnini.app.R
import com.pengnini.app.data.handy.HandySyncState
import com.pengnini.app.playback.PlaybackController
import com.pengnini.app.playback.Presentation
import com.pengnini.app.ui.theme.Radius
import com.pengnini.app.ui.theme.TextSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val VIDEO_W_PHONE = 224.dp
private val VIDEO_W_TABLET = 300.dp
private val AUDIO_W = 300.dp
private val DOCK_SIZE = 40.dp
private val EDGE = 8.dp

/**
 * 앱 안에서 떠 있는 작은 플레이어. 영상을 틀어 둔 채 만화를 보거나 목록을 고를 수 있다.
 * - 끌어서 옮기고, 놓으면 가까운 좌/우 가장자리에 붙는다.
 * - ▾ 를 누르면 구석의 아주 작은 '올리기' 버튼만 남는다(DOCKED). 그 버튼을 누르면 다시 미니로.
 * - 영상 면을 누르면 전체 화면.
 *
 * @param bottomInset 하단 탭바 등 가리면 안 되는 아래쪽 높이.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun MiniPlayerHost(
    bottomInset: androidx.compose.ui.unit.Dp,
    controller: PlaybackController = Container.playback,
) {
    val presentation by controller.presentation.collectAsStateWithLifecycle()
    if (presentation != Presentation.MINI && presentation != Presentation.DOCKED) return
    val item by controller.current.collectAsStateWithLifecycle()
    val player by controller.player.collectAsStateWithLifecycle()
    val isPlaying by controller.playIntent.collectAsStateWithLifecycle()
    val syncState by controller.sync.state.collectAsStateWithLifecycle()
    val analysis by controller.sync.analysis.collectAsStateWithLifecycle()
    val v = item ?: return
    val exo = player ?: return
    val isVideo = v.hasPicture
    val videoW = if (isWide()) VIDEO_W_TABLET else VIDEO_W_PHONE

    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    BoxWithConstraints(Modifier.fillMaxSize().padding(bottom = bottomInset).windowInsetsPadding(com.pengnini.app.ui.common.SideSafeInsets)) {
        val maxW = with(density) { maxWidth.toPx() }
        val maxH = with(density) { maxHeight.toPx() }
        val edge = with(density) { EDGE.toPx() }
        val docked = presentation == Presentation.DOCKED
        val cardW = with(density) { (if (docked) DOCK_SIZE else if (isVideo) videoW else AUDIO_W).toPx() }
        // 높이는 측정 전이라 대략값으로 세로 범위를 제한한다(영상 16:9 + 조작줄).
        val cardH = with(density) { (if (docked) DOCK_SIZE else if (isVideo) videoW * 9 / 16 + 48.dp else 64.dp).toPx() }

        // 위치는 화면 비율로 기억해 회전해도 같은 쪽 구석에 있게 한다.
        var xFrac by remember { mutableFloatStateOf(1f) }
        var yPx by remember { mutableFloatStateOf(Float.NaN) }
        if (yPx.isNaN()) yPx = maxH - cardH - edge
        val y = yPx.coerceIn(edge, (maxH - cardH - edge).coerceAtLeast(edge))
        val x = edge + (maxW - cardW - edge * 2) * xFrac

        val drag = Modifier.pointerInput(docked, isVideo, maxW, maxH) {
            detectDragGestures(
                onDragEnd = {
                    scope.launch {
                        androidx.compose.animation.core.animate(xFrac, if (xFrac < 0.5f) 0f else 1f, animationSpec = spring()) { v, _ ->
                            xFrac = v
                        }
                    }
                },
            ) { change, amount ->
                change.consume()
                val span = (maxW - cardW - edge * 2).coerceAtLeast(1f)
                xFrac = (xFrac + amount.x / span).coerceIn(0f, 1f)
                yPx = (yPx + amount.y).coerceIn(edge, (maxH - cardH - edge).coerceAtLeast(edge))
            }
        }

        // 나타날 때 아래에서 살짝 튀어 오른다.
        val pop = remember(docked) { Animatable(0f) }
        LaunchedEffect(docked) { pop.animateTo(1f, spring(0.62f, Spring.StiffnessMediumLow)) }
        Box(
            Modifier
                .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                .graphicsLayer {
                    scaleX = 0.86f + 0.14f * pop.value
                    scaleY = scaleX
                    translationY = (1f - pop.value) * 40.dp.toPx()
                    alpha = pop.value.coerceIn(0f, 1f)
                }
                .then(drag),
        ) {
            if (docked) {
                // 아주 작은 올리기 버튼. 재생 중이면 테두리 색으로 알려 준다.
                Surface(
                    shape = CircleShape,
                    color = com.pengnini.app.ui.theme.Tone.s2,
                    shadowElevation = 6.dp,
                    modifier = Modifier.bounceClick(scale = 0.88f) { controller.minimize() }.size(DOCK_SIZE).glassEdge(CircleShape),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Outlined.KeyboardArrowUp,
                            contentDescription = stringResource(R.string.mini_restore),
                            tint = if (isPlaying) MaterialTheme.colorScheme.primary else Color.White,
                        )
                    }
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(Radius.panel),
                    color = Color(0xFF201C2A),
                    shadowElevation = 8.dp,
                    modifier = Modifier.width(if (isVideo) videoW else AUDIO_W).glassEdge(RoundedCornerShape(Radius.panel)),
                ) {
                    Column {
                        if (isVideo) {
                            DisposableEffect(Unit) { onDispose { Pip.miniRect.value = null } }
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(16f / 9f)
                                    .background(Color.Black)
                                    .onGloballyPositioned {
                                        val b = it.boundsInWindow()
                                        Pip.miniRect.value = android.graphics.Rect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt())
                                    }
                                    .clickable { controller.expand() },
                            ) {
                                AndroidView(
                                    factory = { ctx ->
                                        (LayoutInflater.from(ctx).inflate(R.layout.player_view, null, false) as PlayerView).apply {
                                            useController = false
                                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                            subtitleView?.visibility = android.view.View.GONE
                                        }
                                    },
                                    update = { it.player = exo },
                                    onRelease = { it.player = null },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                        MiniProgress(controller)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(if (isVideo) 44.dp else 60.dp)
                                .padding(horizontal = 4.dp),
                        ) {
                            if (!isVideo) {
                                Box(
                                    Modifier
                                        .padding(start = 4.dp)
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(Radius.small))
                                        .background(Color.White.copy(alpha = 0.06f))
                                        .clickable { controller.expand() },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Outlined.Headphones, null, tint = Color.White.copy(alpha = 0.4f))
                                    v.cover?.let {
                                        AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    }
                                }
                            }
                            Column(
                                Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clickable { controller.expand() }
                                    .padding(horizontal = 8.dp),
                                verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                            ) {
                                Text(
                                    v.title,
                                    color = Color.White,
                                    fontSize = TextSize.cardTitle,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val sub = analysis?.let { stringResource(R.string.player_analyzing, (it * 100).toInt()) }
                                    ?: v.collection ?: syncLabel(syncState)
                                if (sub != null) {
                                    Text(
                                        sub,
                                        color = Color.White.copy(alpha = 0.6f),
                                        fontSize = TextSize.caption,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            MiniButton(
                                icon = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                label = null,
                                onClick = { controller.togglePlay() },
                            )
                            MiniButton(Icons.Outlined.KeyboardArrowDown, stringResource(R.string.mini_dock)) { controller.dock() }
                            MiniButton(Icons.Outlined.Close, stringResource(R.string.mini_close)) { controller.close() }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String?, onClick: () -> Unit) {
    Box(
        Modifier
            .bounceClick(scale = 0.8f, onClick = onClick)
            .size(40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(22.dp))
    }
}

/** 얇은 진행 막대. 미니가 보일 때만 0.5초 간격으로 갱신. */
@Composable
private fun MiniProgress(controller: PlaybackController) {
    val player by controller.player.collectAsStateWithLifecycle()
    var frac by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(player) {
        val p = player ?: return@LaunchedEffect
        while (true) {
            val d = p.duration
            frac = if (d > 0) (p.currentPosition.toFloat() / d).coerceIn(0f, 1f) else 0f
            delay(500)
        }
    }
    Box(Modifier.fillMaxWidth().height(2.dp).background(Color.White.copy(alpha = 0.12f))) {
        Box(Modifier.fillMaxWidth(frac).height(2.dp).background(Color.White))
    }
}

@Composable
private fun syncLabel(state: HandySyncState): String? = when (state) {
    HandySyncState.Ready -> "Handy ●"
    HandySyncState.Uploading, HandySyncState.Preparing -> stringResource(R.string.mini_sync_preparing)
    is HandySyncState.Error -> stringResource(R.string.mini_sync_error)
    HandySyncState.Idle -> null
}
