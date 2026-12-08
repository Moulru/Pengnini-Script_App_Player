package com.pengnini.app.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.composed
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import android.os.SystemClock
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import com.pengnini.app.ui.common.bounceClick
import com.pengnini.app.ui.common.glassEdge
import com.pengnini.app.ui.common.isWide
import android.content.Context
import android.media.AudioManager
import android.view.LayoutInflater
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.ClosedCaptionDisabled
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Loop
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.pengnini.app.Container
import com.pengnini.app.R
import com.pengnini.app.data.handy.HandySyncState
import com.pengnini.app.data.handy.ScriptHeatmap
import com.pengnini.app.playback.MediaKind
import com.pengnini.app.playback.PlayItem
import com.pengnini.app.playback.PlaybackController
import com.pengnini.app.playback.TranscriptLine
import com.pengnini.app.playback.TranscriptParser
import com.pengnini.app.ui.common.formatDuration
import com.pengnini.app.ui.common.formatResolution
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch

private val SpeedOptions = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
private const val MIN_ZOOM = 0.5f
private const val MAX_ZOOM = 4.0f
private val Accent = com.pengnini.app.ui.theme.Tone.accent

private fun formatSpeed(s: Float): String =
    // 소수 둘째 자리가 0이면 1자리(1.5×), 아니면 2자리(0.75×)로 표시
    if ((s * 100).roundToInt() % 10 == 0) "%.1f×".format(s) else "%.2f×".format(s)

/**
 * 전체 화면 플레이어. 재생 자체는 [PlaybackController]가 하고 여기는 보여주기·조작만 한다.
 * 그래서 이 화면을 닫아도(미니로 내려도) 재생과 기기 동기화가 이어진다.
 * 영상이면 영상 면, 음성이면 표지 + 대사(있을 때)를 그린다. 조작 막대는 같다.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun FullPlayer(controller: PlaybackController = Container.playback) {
    val context = LocalContext.current
    val view = LocalView.current
    val item by controller.current.collectAsStateWithLifecycle()
    val player by controller.player.collectAsStateWithLifecycle()
    val loading by controller.loading.collectAsStateWithLifecycle()
    val error by controller.error.collectAsStateWithLifecycle()
    val prefs = Container.prefs
    val loop by controller.loop.collectAsStateWithLifecycle()
    val keepOn by prefs.keepScreenOn.collectAsStateWithLifecycle(true)
    val aspect by prefs.playbackAspect.collectAsStateWithLifecycle("fit")
    val subtitleAuto by prefs.subtitleAuto.collectAsStateWithLifecycle(true)
    val subtitleSize by prefs.subtitleSize.collectAsStateWithLifecycle("medium")
    val seekSec by prefs.gestureSeekSec.collectAsStateWithLifecycle(10)
    val gBrightness by prefs.gestureBrightness.collectAsStateWithLifecycle(true)
    val gVolume by prefs.gestureVolume.collectAsStateWithLifecycle(true)
    val gZoom by prefs.gestureZoom.collectAsStateWithLifecycle(true)
    val miniOnBack by prefs.miniOnBack.collectAsStateWithLifecycle(true)
    val syncState by controller.sync.state.collectAsStateWithLifecycle()
    val syncOffsetMs by controller.sync.syncOffsetMs.collectAsStateWithLifecycle()
    val strokeMin by controller.sync.strokeMin.collectAsStateWithLifecycle()
    val strokeMax by controller.sync.strokeMax.collectAsStateWithLifecycle()
    val heatmap by controller.heatmap.collectAsStateWithLifecycle()
    val speed by controller.speed.collectAsStateWithLifecycle()
    val isPlaying by controller.isPlaying.collectAsStateWithLifecycle()
    val playIntent by controller.playIntent.collectAsStateWithLifecycle()
    val abA by controller.abA.collectAsStateWithLifecycle()
    val abB by controller.abB.collectAsStateWithLifecycle()
    val subtitleOn by controller.subtitleOn.collectAsStateWithLifecycle()
    val transcript by controller.transcript.collectAsStateWithLifecycle()
    val sleep by controller.sleep.collectAsStateWithLifecycle()
    val index by controller.index.collectAsStateWithLifecycle()
    val items by controller.items.collectAsStateWithLifecycle()
    // 이전/다음 가능 여부가 바뀌는 시점(영상 교체·트랙 이동)에 다시 그리도록 구독만 해 둔다.
    controller.prevUri.collectAsStateWithLifecycle().value
    controller.nextUri.collectAsStateWithLifecycle().value

    BackHandler { controller.onBackFromFull() }

    // 화면 방향: 설정 방향으로 시작하고, 회전 버튼은 플레이어에 있는 동안만 가로↔세로를 바꾼다(마지막 선택은 기억).
    val orientation = com.pengnini.app.ui.common.rememberScreenOrientation("player")

    DisposableEffect(Unit) {
        val activity = context.findActivity()
        activity?.let { com.pengnini.app.ui.common.ScreenModes.enterImmersive(it.window, view) }
        onDispose {
            activity?.let { com.pengnini.app.ui.common.ScreenModes.exitImmersive(it.window, view) }
            // 플레이어를 떠나면 창 밝기 오버라이드 해제 → 다른 화면은 기기 밝기를 따른다.
            activity?.window?.let { w ->
                val lp = w.attributes
                lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                w.attributes = lp
            }
        }
    }

    if (error == "load") {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.player_load_failed), color = Color.White)
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = { controller.close() }) { Text(stringResource(R.string.action_back)) }
            }
        }
        return
    }
    val v = item
    val exo = player
    if (v == null || exo == null || loading) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Color.White)
        }
        return
    }
    val isAudio = v.kind == MediaKind.AUDIO
    val picture = v.hasPicture

    // VR: 영상마다 고른 방식(없으면 이름으로 짐작). 끄면 평소 화면.
    var vrMode by remember(v.uri) { mutableStateOf(if (picture) VrModes.get(context, v) else VrMode.OFF) }
    var vrGyro by remember { mutableStateOf(VrModes.gyro(context)) }
    // 화면 하나에 카메라 하나 — 목록에서 다음 곡으로 넘어가면 정면으로만 되돌린다.
    val vrCamera = remember { VrCamera() }
    LaunchedEffect(v.uri) { vrCamera.recenter() }
    var vrMenuOpen by remember { mutableStateOf(false) }
    val vr = picture && vrMode != VrMode.OFF
    // 작은 창 안에서는 영상만 보인다(조작은 창의 버튼으로).
    val inPip by Pip.active
    val pipAvailable = remember { Pip.supported(context) }

    var scriptPopupOpen by remember { mutableStateOf(false) }
    var speedMenuOpen by remember { mutableStateOf(false) }
    var sleepMenuOpen by remember { mutableStateOf(false) }

    var zoomScale by remember(v.uri) { mutableStateOf(1f) }
    var zoomVersion by remember { mutableStateOf(0) }
    var zoomIndicatorVisible by remember { mutableStateOf(false) }
    LaunchedEffect(zoomVersion) {
        if (zoomVersion > 0) {
            zoomIndicatorVisible = true
            delay(900)
            zoomIndicatorVisible = false
        }
    }

    if (picture) KeepScreenOnEffect(enabled = keepOn)

    var controlsVisible by remember { mutableStateOf(true) }
    // 조작 막대가 막 나타난 직후·사라지는 중에 닿은 손가락은 버튼을 누르지 않게 한다(두 번 탭·연타가 '다음'을 누르는 문제).
    var controlsShownAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(controlsVisible) { if (controlsVisible) controlsShownAt = SystemClock.uptimeMillis() }
    val controlsGuard: () -> Boolean = { !controlsVisible || SystemClock.uptimeMillis() - controlsShownAt < GUARD_MS }
    var positionMs by remember { mutableLongStateOf(exo.currentPosition) }
    var seekingPositionMs by remember { mutableStateOf<Long?>(null) }
    var volumeTouching by remember { mutableStateOf(false) }
    val sliding = seekingPositionMs != null || volumeTouching

    // 음성은 표지·대사를 보는 화면이라 조작 막대를 숨기지 않는다.
    LaunchedEffect(controlsVisible, isPlaying, scriptPopupOpen, speedMenuOpen, sleepMenuOpen, vrMenuOpen, picture, sliding) {
        if (picture && controlsVisible && isPlaying && !sliding && !scriptPopupOpen && !speedMenuOpen && !sleepMenuOpen && !vrMenuOpen) {
            delay(3000)
            controlsVisible = false
        }
    }

    // 화면 없는 트랙으로 넘어가면 숨긴 조작 막대를 다시 부를 방법이 없다.
    LaunchedEffect(picture) { if (!picture) controlsVisible = true }

    LaunchedEffect(exo, controlsVisible, picture) {
        // 시크바·대사가 보일 때만 촘촘히 갱신한다.
        val intervalMs = if (controlsVisible || !picture) 100L else 500L
        while (true) {
            if (seekingPositionMs == null) positionMs = exo.currentPosition
            delay(intervalMs)
        }
    }

    val analysis by controller.sync.analysis.collectAsStateWithLifecycle()
    val subtitleFraction = subtitleScale(subtitleSize)
    val hasSubtitle = v.subtitleUri != null && subtitleAuto

    CompositionLocalProvider(LocalControlsGuard provides controlsGuard) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (!picture) com.pengnini.app.ui.theme.Tone.bg else Color.Black)
            // 플레이어는 아래 화면(목록) 위에 겹쳐 있다 — 어떤 화면 방식이든 터치가 뒤로 새지 않게 여기서 멈춘다.
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    while (awaitPointerEvent().changes.any { it.pressed }) Unit
                }
            },
    ) {
        if (!picture) {
            AudioStage(
                item = v,
                trackLabel = "${index + 1} / ${items.size}",
                transcript = transcript,
                positionMs = positionMs,
                onSeek = { controller.seekTo(it) },
                modifier = Modifier.fillMaxSize(),
            )
        } else if (vr) {
            VrVideo(
                player = exo,
                mode = vrMode,
                camera = vrCamera,
                gyro = vrGyro,
                onTap = { controlsVisible = !controlsVisible },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            val ratio = fixedRatio(aspect)
            // 비율을 고정하는 모드는 화면 가운데에 그 비율의 칸을 만들어 채운다.
            AndroidView(
                factory = { ctx ->
                    val pv = LayoutInflater.from(ctx).inflate(R.layout.player_view, null, false) as PlayerView
                    pv.useController = false
                    pv.setShowSubtitleButton(false)
                    pv
                },
                update = {
                    it.player = exo
                    it.resizeMode = aspectToResize(aspect)
                    it.subtitleView?.setFractionalTextSize(subtitleFraction)
                },
                onRelease = { it.player = null },
                modifier = Modifier
                    .align(Alignment.Center)
                    .then(if (ratio != null) Modifier.aspectRatio(ratio) else Modifier.fillMaxSize())
                    .graphicsLayer {
                        scaleX = zoomScale
                        scaleY = zoomScale
                    },
            )
            GestureOverlay(
                seekSec = seekSec,
                enableBrightness = gBrightness,
                enableVolume = gVolume,
                enableZoom = gZoom,
                onToggleControls = { controlsVisible = !controlsVisible },
                onSeekRelative = { delta ->
                    controller.seekBy(delta)
                    positionMs = exo.currentPosition
                    controlsVisible = true
                },
                onZoom = { delta ->
                    zoomScale = (zoomScale * delta).coerceIn(MIN_ZOOM, MAX_ZOOM)
                    zoomVersion++
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (error != null) {
            Column(
                Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.player_error), color = Color.White)
                // 왜 안 되는지: 알기 쉬운 말 + 원래 오류 이름(문의·원인 찾기용).
                val why = when {
                    error!!.contains("EXCEEDS_CAPABILITIES") || error!!.contains("DECODER_INIT") ||
                        error!!.contains("DECODER_QUERY") -> R.string.player_error_decoder
                    error!!.contains("FORMAT_UNSUPPORTED") || error!!.contains("CONTAINER_UNSUPPORTED") -> R.string.player_error_format
                    error!!.contains("MALFORMED") || error!!.contains("DECODING_FAILED") -> R.string.player_error_broken
                    error!!.contains("FILE_NOT_FOUND") || error!!.contains("NO_PERMISSION") -> R.string.player_error_file
                    else -> null
                }
                if (why != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(why), color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp))
                }
                // 영상 코덱·해상도(어떤 형식이라 안 되는지 바로 보이게).
                val fmt = remember(error, exo) {
                    exo?.currentTracks?.groups?.firstOrNull { it.type == androidx.media3.common.C.TRACK_TYPE_VIDEO }
                        ?.takeIf { it.length > 0 }?.getTrackFormat(0)
                }
                val fmtText = fmt?.let { f ->
                    listOfNotNull(
                        f.sampleMimeType?.removePrefix("video/")?.uppercase(),
                        f.codecs,
                        if (f.width > 0 && f.height > 0) "${f.width}×${f.height}" else null,
                        f.frameRate.takeIf { it > 0 }?.let { "${it.toInt()}fps" },
                    ).joinToString(" · ")
                }
                Text(
                    listOfNotNull(error!!.removePrefix("ERROR_CODE_"), fmtText?.takeIf { it.isNotEmpty() }).joinToString("\n"),
                    color = Color.White.copy(alpha = 0.5f),
                    fontSize = 11.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { controller.retry() }) { Text(stringResource(R.string.action_retry)) }
            }
        }

        if (zoomIndicatorVisible) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    Text("${(zoomScale * 100).toInt()}%", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        AnimatedVisibility(
            visible = controlsVisible && !inPip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
        ) {
            TopBar(
                title = v.title,
                // 트랙이 자동으로 넘어가면 길이를 아직 DB에 못 채웠을 수 있어 플레이어 값으로 보완한다.
                video = if (v.durationMs > 0) v else v.copy(durationMs = exo.duration.coerceAtLeast(0L)),
                backIcon = if (miniOnBack) Icons.Outlined.KeyboardArrowDown else Icons.AutoMirrored.Outlined.ArrowBack,
                extra = {
                    if (picture && pipAvailable) {
                        GlassButton(Icons.Outlined.PictureInPictureAlt, stringResource(R.string.player_pip), {
                            context.findActivity()?.let { Pip.enter(it) }
                        })
                    }
                    if (picture) {
                        Box {
                            GlassButton(Icons.Outlined.ViewInAr, stringResource(R.string.player_vr), { vrMenuOpen = true }, active = vr)
                            VrMenu(
                                expanded = vrMenuOpen,
                                mode = vrMode,
                                gyro = vrGyro,
                                onMode = {
                                    vrMode = it
                                    VrModes.set(context, v, it)
                                    vrMenuOpen = false
                                },
                                onGyro = {
                                    vrGyro = it
                                    VrModes.setGyro(context, it)
                                },
                                onRecenter = {
                                    vrCamera.recenter()
                                    vrMenuOpen = false
                                },
                                onDismiss = { vrMenuOpen = false },
                            )
                        }
                    }
                    if (isAudio) {
                        Box {
                            GlassButton(
                                Icons.Outlined.Bedtime,
                                stringResource(R.string.player_sleep),
                                { sleepMenuOpen = true },
                                active = sleep != null,
                            )
                            SleepMenu(
                                expanded = sleepMenuOpen,
                                active = sleep != null,
                                onSelect = {
                                    controller.setSleep(it)
                                    sleepMenuOpen = false
                                },
                                onDismiss = { sleepMenuOpen = false },
                            )
                        }
                    }
                },
                syncState = syncState,
                onRetrySync = { controller.sync.retry() },
                scriptIconVisible = v.scriptUri != null || syncState !is HandySyncState.Idle,
                scriptPopupOpen = scriptPopupOpen,
                onScriptClick = { scriptPopupOpen = !scriptPopupOpen; controlsVisible = true },
                onScriptDismiss = { scriptPopupOpen = false },
                offsetMs = syncOffsetMs,
                strokeMin = strokeMin,
                strokeMax = strokeMax,
                onOffsetChange = { controller.sync.setOffset(it) },
                onStrokeRangeChange = { lo, hi -> controller.sync.setStrokeRange(lo, hi) },
                showRotate = picture,
                onRotateClick = {
                    orientation.toggle()
                    controlsVisible = true
                },
                onBack = { controller.onBackFromFull() },
            )
        }

        // 조작 막대가 숨어 있을 때도 분석이 어디까지 됐는지 맨 아래에 가늘게 남긴다.
        AnimatedVisibility(
            visible = !controlsVisible && !inPip && analysis != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
        ) {
            AnalysisBar(analysis)
        }

        AnimatedVisibility(
            visible = controlsVisible && !inPip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
        ) {
            BottomBar(
                analysis = analysis,
                speedButton = {
                    SpeedButton(
                        speed = speed,
                        open = speedMenuOpen,
                        onToggle = { speedMenuOpen = !speedMenuOpen; controlsVisible = true },
                        onDismiss = { speedMenuOpen = false },
                        onSelect = { controller.setSpeed(it); speedMenuOpen = false },
                    )
                },
                positionMs = seekingPositionMs ?: positionMs,
                durationMs = v.durationMs.takeIf { it > 0 } ?: exo.duration.coerceAtLeast(0L),
                heatmap = heatmap,
                isPlaying = playIntent,
                onVolumeTouch = { volumeTouching = it },
                loopEnabled = loop,
                hasSubtitle = hasSubtitle,
                subtitleEnabled = subtitleOn,
                hasPrev = controller.hasPrev,
                hasNext = controller.hasNext,
                onPlayPause = {
                    controller.togglePlay()
                    controlsVisible = true
                },
                onPrev = { controller.prev() },
                onNext = { controller.next() },
                onLoopToggle = {
                    controller.setLoop(!loop)
                    controlsVisible = true
                },
                loopAMs = abA,
                loopBMs = abB,
                onAbToggle = {
                    controller.toggleAb()
                    controlsVisible = true
                },
                onSubtitleToggle = {
                    controller.toggleSubtitle()
                    controlsVisible = true
                },
                onSeekChange = { seekingPositionMs = it.toLong() },
                onSeekEnd = {
                    seekingPositionMs?.let { controller.seekTo(it) }
                    seekingPositionMs = null
                    controlsVisible = true
                },
            )
        }
    }
    }
}

private const val GUARD_MS = 350L

/** 지금 버튼 누름을 막아야 하는지(조작 막대가 막 나타났거나 사라지는 중). */
private val LocalControlsGuard = staticCompositionLocalOf<() -> Boolean> { { false } }

/**
 * 플레이어 버튼의 오작동 막기.
 * - 조작 막대가 막 나타났거나 사라지는 중에 닿은 손가락은 무시한다.
 * - [cancelOnDrag]면 끌다가 뗀 손가락도 누름으로 치지 않는다 — VR에서 둘러보려고 끈 손가락이
 *   '다음' 버튼 위에서 시작해도 영상이 넘어가지 않게.
 */
private fun Modifier.tapGuard(cancelOnDrag: Boolean = true): Modifier = composed {
    val guard by rememberUpdatedState(LocalControlsGuard.current)
    pointerInput(cancelOnDrag) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var blocked = guard()
            if (blocked) down.consume()
            val slop = viewConfiguration.touchSlop
            while (true) {
                val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                if (!blocked && cancelOnDrag && (c.position - down.position).getDistance() > slop) blocked = true
                if (blocked) c.consume()
                if (!c.pressed) break
            }
        }
    }
}

/** 잠자기 타이머 메뉴. 음성은 듣다 잠드는 경우가 많아 필수. */
@Composable
private fun VrMenu(
    expanded: Boolean,
    mode: VrMode,
    gyro: Boolean,
    onMode: (VrMode) -> Unit,
    onGyro: (Boolean) -> Unit,
    onRecenter: () -> Unit,
    onDismiss: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        VrMode.entries.forEach { m ->
            DropdownMenuItem(
                text = { Text(stringResource(m.label), fontWeight = if (m == mode) FontWeight.Bold else FontWeight.Normal) },
                leadingIcon = { if (m == mode) Icon(Icons.Outlined.Check, null) },
                onClick = { onMode(m) },
            )
        }
        if (mode != VrMode.OFF) {
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(R.string.vr_gyro)) },
                trailingIcon = { Switch(checked = gyro, onCheckedChange = null) },
                onClick = { onGyro(!gyro) },
            )
            DropdownMenuItem(text = { Text(stringResource(R.string.vr_recenter)) }, onClick = onRecenter)
        }
    }
}

@Composable
private fun SleepMenu(expanded: Boolean, active: Boolean, onSelect: (Int) -> Unit, onDismiss: () -> Unit) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        listOf(15, 30, 45, 60, 90).forEach { m ->
            DropdownMenuItem(text = { Text(stringResource(R.string.player_sleep_minutes, m)) }, onClick = { onSelect(m) })
        }
        DropdownMenuItem(text = { Text(stringResource(R.string.player_sleep_track_end)) }, onClick = { onSelect(-1) })
        if (active) {
            DropdownMenuItem(text = { Text(stringResource(R.string.player_sleep_off)) }, onClick = { onSelect(0) })
        }
    }
}

/**
 * 음성 재생 화면 본문: 표지 + 제목 + 대사.
 * 대사가 있으면 현재 줄을 강조하고 자동으로 따라 스크롤한다. 줄을 누르면 그 시점으로 이동.
 */
@Composable
private fun AudioStage(
    item: PlayItem,
    trackLabel: String,
    transcript: List<TranscriptLine>,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasTranscript = transcript.isNotEmpty()
    val current = if (hasTranscript) TranscriptParser.indexAt(transcript, positionMs) else -1
    val listState = rememberLazyListState()
    LaunchedEffect(current) {
        if (current >= 0) listState.animateScrollToItem((current - 2).coerceAtLeast(0))
    }
    Column(
        modifier = modifier.padding(top = 96.dp, bottom = 150.dp, start = 24.dp, end = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .then(if (hasTranscript) Modifier.size(140.dp) else Modifier.widthIn(max = 300.dp).fillMaxWidth())
                .aspectRatio(1f)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White.copy(alpha = 0.06f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Headphones, null, tint = Color.White.copy(alpha = 0.3f), modifier = Modifier.size(48.dp))
            if (item.cover != null) {
                AsyncImage(
                    model = item.cover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            item.title,
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(trackLabel, color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
        if (hasTranscript) {
            Spacer(Modifier.height(12.dp))
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                itemsIndexed(transcript) { i, line ->
                    val on = i == current
                    Text(
                        line.text,
                        color = if (on) Color.White else Color.White.copy(alpha = 0.45f),
                        fontSize = if (on) 17.sp else 15.sp,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onSeek(line.startMs) }
                            .padding(vertical = 6.dp, horizontal = 8.dp),
                    )
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
private fun aspectToResize(aspect: String): Int = when (aspect) {
    "fill" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    "stretch" -> AspectRatioFrameLayout.RESIZE_MODE_FILL
    "16:9", "4:3" -> AspectRatioFrameLayout.RESIZE_MODE_FILL
    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
}

private fun fixedRatio(aspect: String): Float? = when (aspect) {
    "16:9" -> 16f / 9f
    "4:3" -> 4f / 3f
    else -> null
}

private fun subtitleScale(size: String): Float = when (size) {
    "small" -> 0.04f
    "large" -> 0.075f
    else -> 0.0533f
}

@Composable
private fun KeepScreenOnEffect(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(enabled) {
        if (enabled) com.pengnini.app.ui.common.ScreenModes.keepScreenOn(view)
        onDispose { if (enabled) com.pengnini.app.ui.common.ScreenModes.releaseScreenOn(view) }
    }
}

@Composable
private fun TopBar(
    title: String,
    video: PlayItem,
    backIcon: ImageVector,
    extra: @Composable () -> Unit,
    syncState: HandySyncState,
    onRetrySync: () -> Unit,
    scriptIconVisible: Boolean,
    scriptPopupOpen: Boolean,
    onScriptClick: () -> Unit,
    onScriptDismiss: () -> Unit,
    offsetMs: Int,
    strokeMin: Int,
    strokeMax: Int,
    onOffsetChange: (Int) -> Unit,
    onStrokeRangeChange: (Int, Int) -> Unit,
    showRotate: Boolean,
    onRotateClick: () -> Unit,
    onBack: () -> Unit,
) {
    val buttons: @Composable () -> Unit = {
        extra()
        if (scriptIconVisible) {
            Box {
                GlassButton(Icons.Outlined.Tune, stringResource(R.string.player_quickslot), onScriptClick, active = scriptPopupOpen)
                if (scriptPopupOpen) {
                    ScriptQuickslotPopup(
                        offsetMs = offsetMs,
                        strokeMin = strokeMin,
                        strokeMax = strokeMax,
                        onOffsetChange = onOffsetChange,
                        onStrokeRangeChange = onStrokeRangeChange,
                        onDismiss = onScriptDismiss,
                    )
                }
            }
        }
        if (showRotate) {
            GlassButton(Icons.Outlined.ScreenRotation, stringResource(R.string.player_rotate), onRotateClick)
        }
    }
    val badge: @Composable () -> Unit = {
        if (video.scriptUri != null || syncState !is HandySyncState.Idle) {
            SyncStateBadge(syncState, onRetry = onRetrySync)
        }
    }
    // 화면 가장자리의 카메라 구멍(노치)에 버튼이 가리지 않게 그만큼 비켜 둔다.
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent),
                ),
            )
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 32.dp),
    ) {
        // 좁은 화면(세로)에서는 버튼을 제목 아래 줄로 내린다 — 한 줄에 다 넣으면 끝 버튼이 밀려 잘려 눌리지 않았다.
        val narrow = maxWidth < 560.dp
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassButton(backIcon, stringResource(R.string.action_back), onBack)
                Column(modifier = Modifier.weight(1f).padding(start = 4.dp, end = 4.dp)) {
                    Text(
                        title,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 17.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            formatDuration(video.durationMs),
                            color = Color.White.copy(alpha = 0.75f),
                            fontSize = 12.sp,
                        )
                        formatResolution(video.width, video.height)?.let {
                            Spacer(Modifier.width(8.dp))
                            Text(it, color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp)
                        }
                        video.collection?.let {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                it,
                                color = Color.White.copy(alpha = 0.75f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                        if (video.scriptUri != null) {
                            Spacer(Modifier.width(8.dp))
                            Icon(Icons.Outlined.Bolt, null, tint = com.pengnini.app.ui.theme.Tone.accent, modifier = Modifier.size(14.dp))
                        }
                    }
                }
                if (!narrow) buttons()
                badge()
            }
            if (narrow) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                ) { buttons() }
            }
        }
    }
}

@Composable
private fun ScriptQuickslotPopup(
    offsetMs: Int,
    strokeMin: Int,
    strokeMax: Int,
    onOffsetChange: (Int) -> Unit,
    onStrokeRangeChange: (Int, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    // 드래그 중에는 로컬 상태만 갱신(디바이스 명령 전송 안 함).
    // 팝업이 사라질 때(바깥 탭·뒤로·아이콘 재탭 등 모든 경로) onDispose에서 변경분만 1회 커밋
    // → 기기 동기화 폭주 방지.
    var localOffset by remember { mutableStateOf(offsetMs) }
    var localRange by remember { mutableStateOf(strokeMin.toFloat()..strokeMax.toFloat()) }
    val initialOffset = remember { offsetMs }
    val initialMin = remember { strokeMin }
    val initialMax = remember { strokeMax }
    val commitOffset by rememberUpdatedState(onOffsetChange)
    val commitRange by rememberUpdatedState(onStrokeRangeChange)
    DisposableEffect(Unit) {
        onDispose {
            if (localOffset != initialOffset) commitOffset(localOffset)
            val lo = localRange.start.toInt()
            val hi = localRange.endInclusive.toInt()
            if (lo != initialMin || hi != initialMax) commitRange(lo, hi)
        }
    }

    Popup(
        alignment = Alignment.TopEnd,
        offset = IntOffset(0, with(LocalDensity.current) { 58.dp.roundToPx() }),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        val shown = remember { MutableTransitionState(false).apply { targetState = true } }
        AnimatedVisibility(
            visibleState = shown,
            enter = fadeIn() + slideInHorizontally(spring(0.7f, Spring.StiffnessMediumLow)) { it / 3 },
        ) {
        Surface(
            color = com.pengnini.app.ui.theme.Tone.s1,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.glassEdge(RoundedCornerShape(20.dp)),
        ) {
            Column(
                modifier = Modifier
                    .width(300.dp)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    stringResource(R.string.player_script_offset),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "${if (localOffset > 0) "+" else ""}$localOffset ms",
                    color = com.pengnini.app.ui.theme.Tone.accent,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                Slider(
                    value = localOffset.toFloat(),
                    onValueChange = { localOffset = it.toInt() },
                    valueRange = -200f..200f,
                    colors = SliderDefaults.colors(
                        inactiveTrackColor = com.pengnini.app.ui.theme.Tone.s3, activeTrackColor = com.pengnini.app.ui.theme.Tone.accent,
                        thumbColor = com.pengnini.app.ui.theme.Tone.accent,
                    ),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.settings_stroke_range),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "${localRange.start.toInt()} ~ ${localRange.endInclusive.toInt()}",
                    color = com.pengnini.app.ui.theme.Tone.accent,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                RangeSlider(
                    value = localRange,
                    onValueChange = { localRange = it },
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(
                        inactiveTrackColor = com.pengnini.app.ui.theme.Tone.s3, activeTrackColor = com.pengnini.app.ui.theme.Tone.accent,
                        thumbColor = com.pengnini.app.ui.theme.Tone.accent,
                    ),
                )
            }
        }
        }
    }
}

/**
 * 스크립트가 격한 구간을 시크바 아래에 막대로 그린다.
 * 강도가 높을수록 막대가 높고 보라색에 가까워진다(낮으면 낮고 흰색).
 */
@Composable
private fun ScriptHeatmapBar(
    heatmap: ScriptHeatmap,
    durationMs: Long,
    modifier: Modifier = Modifier,
) {
    val low = Color.White
    val high = com.pengnini.app.ui.theme.Tone.accent
    Canvas(modifier = modifier.height(22.dp)) {
        val totalMs = durationMs.coerceAtLeast(1L).toFloat()
        val bucketMs = heatmap.endMs.toFloat() / heatmap.buckets.size
        heatmap.buckets.forEachIndexed { index, value ->
            if (value <= 0.02f) return@forEachIndexed
            val startX = (index * bucketMs / totalMs) * size.width
            if (startX >= size.width) return@forEachIndexed
            val endX = (((index + 1) * bucketMs) / totalMs) * size.width
            val barHeight = size.height * (0.12f + 0.88f * value)
            drawRect(
                color = lerp(low, high, value).copy(alpha = 0.35f + 0.55f * value),
                topLeft = Offset(startX, size.height - barHeight),
                size = Size((endX - startX).coerceAtLeast(1f), barHeight),
            )
        }
    }
}

/** 음성 분석 진행 막대. 끝나서 사라지는 동안에는 마지막 값을 유지한다. */
@Composable
private fun AnalysisBar(progress: Float?) {
    val fraction by animateFloatAsState(progress ?: 1f, tween(250), label = "analysis")
    Box(Modifier.fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.16f))) {
        Box(Modifier.fillMaxWidth(fraction).height(3.dp).background(com.pengnini.app.ui.theme.Tone.accent))
    }
}

@Composable
private fun BottomBar(
    analysis: Float?,
    speedButton: @Composable () -> Unit,
    positionMs: Long,
    durationMs: Long,
    heatmap: ScriptHeatmap?,
    isPlaying: Boolean,
    onVolumeTouch: (Boolean) -> Unit,
    loopEnabled: Boolean,
    loopAMs: Long?,
    loopBMs: Long?,
    onAbToggle: () -> Unit,
    hasSubtitle: Boolean,
    subtitleEnabled: Boolean,
    hasPrev: Boolean,
    hasNext: Boolean,
    onPlayPause: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onLoopToggle: () -> Unit,
    onSubtitleToggle: () -> Unit,
    onSeekChange: (Float) -> Unit,
    onSeekEnd: () -> Unit,
) {
    val context = LocalContext.current
    val audio = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val maxVol = remember { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var volume by remember {
        mutableStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol)
    }
    var savedVolume by remember { mutableStateOf(if (volume > 0f) volume else 0.5f) }
    val isMuted = volume <= 0.001f

    LaunchedEffect(Unit) {
        while (true) {
            delay(500)
            val sys = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol
            if (kotlin.math.abs(sys - volume) > 0.001f) volume = sys
        }
    }

    fun setVol(v: Float) {
        val clamped = v.coerceIn(0f, 1f)
        volume = clamped
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (clamped * maxVol).toInt(), 0)
    }
    fun toggleMute() {
        if (isMuted) {
            setVol(savedVolume.coerceAtLeast(0.05f))
        } else {
            savedVolume = volume
            setVol(0f)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f)),
                ),
            )
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(start = 24.dp, end = 24.dp, top = 40.dp, bottom = 20.dp),
    ) {
        val safeDur = durationMs.coerceAtLeast(1L).toFloat()
        if (heatmap != null && durationMs > 0) {
            ScriptHeatmapBar(heatmap = heatmap, durationMs = durationMs, modifier = Modifier.fillMaxWidth())
        }
        ThinSeek(
            fraction = positionMs / safeDur,
            onSeek = { onSeekChange(it * safeDur) },
            onEnd = onSeekEnd,
            marks = listOfNotNull(loopAMs, loopBMs).map { it / safeDur },
            label = stringResource(R.string.player_position),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth()) {
            Text(formatDuration(positionMs), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            // 총 길이보다 "얼마 남았나"가 재생 중에 훨씬 자주 궁금한 값이다.
            Text(
                "-" + formatDuration((durationMs - positionMs).coerceAtLeast(0L)),
                color = Color.White.copy(alpha = 0.75f),
                fontSize = 13.sp,
            )
        }
        AnimatedVisibility(visible = analysis != null) {
            var percent by remember { mutableStateOf(0) }
            if (analysis != null) percent = (analysis * 100).toInt()
            Column(Modifier.padding(top = 10.dp, bottom = 4.dp)) {
                Text(
                    stringResource(R.string.player_analyzing, percent),
                    color = com.pengnini.app.ui.theme.Tone.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(6.dp))
                AnalysisBar(analysis)
            }
        }

        val transport: @Composable () -> Unit = {
            PlainButton(Icons.Outlined.SkipPrevious, stringResource(R.string.player_prev), onPrev, enabled = hasPrev, size = 30.dp)
            // 유일하게 꽉 채운 요소 — 재생/일시정지는 눈으로 찾을 필요가 없어야 한다.
            Box(
                modifier = Modifier
                    .tapGuard()
                    .bounceClick(scale = 0.88f, onClick = onPlayPause)
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(Color.White, Color(0xFFDED8EC)))),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = isPlaying,
                    transitionSpec = { (fadeIn(tween(140)) + scaleIn(initialScale = 0.6f)) togetherWith (fadeOut(tween(100)) + scaleOut(targetScale = 0.6f)) },
                    label = "playPause",
                ) { playing ->
                    Icon(
                        if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        contentDescription = if (playing) stringResource(R.string.player_pause) else stringResource(R.string.action_play),
                        tint = com.pengnini.app.ui.theme.Tone.ink,
                        modifier = Modifier.size(36.dp),
                    )
                }
            }
            PlainButton(Icons.Outlined.SkipNext, stringResource(R.string.player_next), onNext, enabled = hasNext, size = 30.dp)
        }
        val mute: @Composable () -> Unit = {
            PlainButton(
                if (isMuted) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,
                if (isMuted) stringResource(R.string.player_unmute) else stringResource(R.string.player_mute),
                { toggleMute() },
            )
        }
        val tools: @Composable () -> Unit = {
            // A-B 구간반복: 1탭=A, 2탭=B(반복 시작), 3탭=해제
            Box(
                Modifier.tapGuard().bounceClick(scale = 0.88f, onClick = onAbToggle).size(width = 56.dp, height = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (loopAMs != null && loopBMs == null) "A-" else "A-B",
                    color = if (loopAMs != null) com.pengnini.app.ui.theme.Tone.accent else Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                )
            }
            if (hasSubtitle) {
                PlainButton(
                    if (subtitleEnabled) Icons.Outlined.ClosedCaption else Icons.Outlined.ClosedCaptionDisabled,
                    if (subtitleEnabled) stringResource(R.string.player_subtitle_off) else stringResource(R.string.player_subtitle_on),
                    onSubtitleToggle,
                    tint = if (subtitleEnabled) com.pengnini.app.ui.theme.Tone.accent else Color.White,
                )
            }
            PlainButton(
                Icons.Outlined.Loop,
                if (loopEnabled) stringResource(R.string.player_loop_off) else stringResource(R.string.player_loop_on),
                onLoopToggle,
                tint = if (loopEnabled) com.pengnini.app.ui.theme.Tone.accent else Color.White,
            )
        }
        if (isWide()) {
            // 태블릿: 왼쪽 소리·배속 / 가운데 재생 / 오른쪽 반복·자막을 한 줄에.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    mute()
                    ThinSeek(volume, { onVolumeTouch(true); setVol(it) }, { onVolumeTouch(false) }, label = stringResource(R.string.player_volume), modifier = Modifier.width(92.dp))
                    Spacer(Modifier.width(10.dp))
                    speedButton()
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) { transport() }
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) { tools() }
            }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally),
            ) { transport() }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                mute()
                speedButton()
                tools()
            }
        }
    }
}

@Composable
private fun SpeedButton(speed: Float, open: Boolean, onToggle: () -> Unit, onDismiss: () -> Unit, onSelect: (Float) -> Unit) {
    Box {
        Box(
            Modifier.tapGuard().bounceClick(scale = 0.88f, onClick = onToggle).size(width = 60.dp, height = 48.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                formatSpeed(speed),
                color = if (open || speed != 1f) com.pengnini.app.ui.theme.Tone.accent else Color.White,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = onDismiss) {
            SpeedOptions.forEach { o ->
                DropdownMenuItem(
                    text = {
                        Text(
                            formatSpeed(o),
                            fontWeight = if (o == speed) FontWeight.Bold else FontWeight.Normal,
                            color = if (o == speed) com.pengnini.app.ui.theme.Tone.accent else Color.Unspecified,
                        )
                    },
                    onClick = { onSelect(o) },
                )
            }
        }
    }
}

/** 영상 위에 얹는 유리 버튼. 켜지면 흰색. */
@Composable
private fun GlassButton(icon: ImageVector, label: String?, onClick: () -> Unit, active: Boolean = false) {
    val shape = RoundedCornerShape(15.dp)
    Box(
        Modifier
            .tapGuard()
            .bounceClick(scale = 0.88f, onClick = onClick)
            .size(46.dp)
            .background(if (active) Color.White else Color.White.copy(alpha = 0.13f), shape)
            .glassEdge(shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = if (active) com.pengnini.app.ui.theme.Tone.ink else Color.White, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun PlainButton(
    icon: ImageVector,
    label: String?,
    onClick: () -> Unit,
    enabled: Boolean = true,
    tint: Color = Color.White,
    size: Dp = 24.dp,
) {
    Box(
        Modifier.tapGuard().bounceClick(enabled = enabled, scale = 0.84f, onClick = onClick).size(50.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = if (enabled) tint else Color.White.copy(alpha = 0.3f), modifier = Modifier.size(size))
    }
}

/** 가는 시크바. 손을 대면 두꺼워진다. 누른 자리로 바로 옮긴다. */
@Composable
private fun ThinSeek(
    fraction: Float,
    onSeek: (Float) -> Unit,
    onEnd: () -> Unit,
    modifier: Modifier = Modifier,
    marks: List<Float> = emptyList(),
    label: String,
) {
    var touching by remember { mutableStateOf(false) }
    val thickness by animateDpAsState(if (touching) 10.dp else 4.dp, label = "seek")
    val seek by rememberUpdatedState(onSeek)
    val end by rememberUpdatedState(onEnd)
    Canvas(
        modifier
            .height(30.dp)
            .tapGuard(cancelOnDrag = false)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(fraction.coerceIn(0f, 1f), 0f..1f)
                setProgress { seek(it.coerceIn(0f, 1f)); end(); true }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    touching = true
                    seek((down.position.x / size.width).coerceIn(0f, 1f))
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) break
                            seek((change.position.x / size.width).coerceIn(0f, 1f))
                        }
                    } finally {
                        touching = false
                        end()
                    }
                }
            },
    ) {
        val h = thickness.toPx()
        val top = (size.height - h) / 2
        val radius = CornerRadius(h / 2)
        drawRoundRect(Color.White.copy(alpha = 0.24f), Offset(0f, top), Size(size.width, h), radius)
        val w = size.width * fraction.coerceIn(0f, 1f)
        if (w > 0f) drawRoundRect(Color.White, Offset(0f, top), Size(w.coerceAtLeast(h), h), radius)
        marks.forEach { m ->
            drawRect(
                com.pengnini.app.ui.theme.Tone.accent,
                Offset(size.width * m.coerceIn(0f, 1f) - 1.dp.toPx(), size.height / 2 - 8.dp.toPx()),
                Size(2.dp.toPx(), 16.dp.toPx()),
            )
        }
    }
}

@Composable
private fun SyncStateBadge(state: HandySyncState, onRetry: () -> Unit) {
    val info: Triple<String, Color, Boolean>? = when (state) {
        HandySyncState.Idle -> null
        HandySyncState.Uploading,
        HandySyncState.Preparing,
        -> Triple(stringResource(R.string.player_sync_preparing), com.pengnini.app.ui.theme.Tone.text2, false)
        HandySyncState.Ready -> Triple("Handy ●", com.pengnini.app.ui.theme.Tone.accent, false)
        is HandySyncState.Error -> Triple(stringResource(R.string.player_sync_error), com.pengnini.app.ui.theme.Tone.heart, true)
    }
    if (info == null) return
    val (label, tint, clickable) = info
    Surface(
        color = tint.copy(alpha = 0.22f),
        shape = RoundedCornerShape(999.dp),
        modifier = if (clickable) Modifier.clickable(onClick = onRetry) else Modifier,
    ) {
        Text(
            label,
            color = tint,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
