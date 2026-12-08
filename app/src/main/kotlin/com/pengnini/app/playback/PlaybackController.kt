package com.pengnini.app.playback

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.pengnini.app.data.db.CoverKind
import com.pengnini.app.data.db.VideoEntity
import com.pengnini.app.data.db.displayTitle
import com.pengnini.app.data.handy.HandyRepository
import com.pengnini.app.data.handy.HandySync
import com.pengnini.app.data.handy.ScriptHeatmap
import com.pengnini.app.data.handy.ScriptTools
import com.pengnini.app.data.library.LibraryRepository
import com.pengnini.app.data.media.AudioLevels
import com.pengnini.app.data.media.CoverData
import com.pengnini.app.data.media.ZipUri
import com.pengnini.app.data.media.readBytes
import com.pengnini.app.data.prefs.PrefsStore
import com.pengnini.app.data.smb.SmbManager
import com.pengnini.app.ui.player.PlaybackService
import com.pengnini.app.ui.player.SharpenEffect
import com.pengnini.app.ui.player.SharpenShader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class MediaKind { VIDEO, AUDIO }

/**
 * 재생기 표시 상태.
 * FULL = 전체 화면 플레이어, MINI = 앱 안 작은 창, DOCKED = 구석의 아주 작은 '올리기' 버튼만, NONE = 재생 없음.
 */
enum class Presentation { NONE, FULL, MINI, DOCKED }

/** 재생 항목 하나. 영상 파일이든 음성 트랙이든 같은 모양으로 다룬다. */
data class PlayItem(
    val uri: String,
    val title: String,
    val kind: MediaKind,
    val scriptUri: String?,
    val subtitleUri: String?,
    val transcriptUri: String?,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val startMs: Long,
    /** 음성: 작품 이름. */
    val collection: String?,
    val cover: CoverData?,
    /** 화면이 있는 파일(영상, 또는 음성 폴더로 지정한 곳의 영상 트랙). */
    val hasPicture: Boolean,
)

/** 플레이어 생성 시점에 확정된 보정 설정. */
data class SharpenSetting(val enabled: Boolean, val shader: SharpenShader, val strength: Float)

/** 잠자기 타이머. [endAt]은 elapsedRealtime 기준, [endOfTrack]이면 지금 트랙이 끝날 때 멈춘다. */
data class SleepTimer(val endAt: Long?, val endOfTrack: Boolean)

/**
 * 앱 전역 재생기. ExoPlayer와 기기 동기화를 화면이 아니라 여기서 들고 있어서
 * 전체 화면 ↔ 미니 플레이어 ↔ 숨김을 오가도, 만화 탭으로 넘어가도 재생과 동기화가 이어진다.
 *
 * 플레이어는 재생할 때만 만들고 닫으면 바로 해제한다 — 재생하지 않는 동안 디코더·버퍼 메모리를 쥐지 않는다.
 */
@OptIn(UnstableApi::class)
class PlaybackController(
    private val app: Application,
    private val repo: LibraryRepository,
    private val prefs: PrefsStore,
    handy: HandyRepository,
    private val smb: SmbManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val sync = HandySync(
        scope,
        handy,
        prefs,
        readScript = { uri -> withContext(Dispatchers.IO) { runCatching { readBytes(app, uri) }.getOrNull() } },
        audioLevels = { uri, onProgress ->
            try {
                AudioLevels.get(app, smb, uri, onProgress)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        },
    )

    private val _player = MutableStateFlow<ExoPlayer?>(null)
    val player: StateFlow<ExoPlayer?> = _player

    private val _items = MutableStateFlow<List<PlayItem>>(emptyList())
    val items: StateFlow<List<PlayItem>> = _items
    private val _index = MutableStateFlow(0)
    val index: StateFlow<Int> = _index
    private val _current = MutableStateFlow<PlayItem?>(null)
    val current: StateFlow<PlayItem?> = _current

    private val _presentation = MutableStateFlow(Presentation.NONE)
    val presentation: StateFlow<Presentation> = _presentation

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying

    /** 재생 버튼이 '일시정지'로 보여야 하는지. 버퍼링 중에도 재생하려는 상태면 참. */
    private val _playIntent = MutableStateFlow(false)
    val playIntent: StateFlow<Boolean> = _playIntent

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val _speed = MutableStateFlow(1f)
    val speed: StateFlow<Float> = _speed

    private val _heatmap = MutableStateFlow<ScriptHeatmap?>(null)
    val heatmap: StateFlow<ScriptHeatmap?> = _heatmap
    private val _transcript = MutableStateFlow<List<TranscriptLine>>(emptyList())
    val transcript: StateFlow<List<TranscriptLine>> = _transcript

    /** 영상: 라이브러리 순서의 이전/다음 영상. 음성은 재생목록 안에서 이동한다. */
    private val _prevUri = MutableStateFlow<String?>(null)
    val prevUri: StateFlow<String?> = _prevUri
    private val _nextUri = MutableStateFlow<String?>(null)
    val nextUri: StateFlow<String?> = _nextUri

    private val _abA = MutableStateFlow<Long?>(null)
    val abA: StateFlow<Long?> = _abA
    private val _abB = MutableStateFlow<Long?>(null)
    val abB: StateFlow<Long?> = _abB

    private val _subtitleOn = MutableStateFlow(true)
    val subtitleOn: StateFlow<Boolean> = _subtitleOn

    private val _sleep = MutableStateFlow<SleepTimer?>(null)
    val sleep: StateFlow<SleepTimer?> = _sleep

    /** 음성 작품 URI(재생목록의 주인). 영상이면 null. */
    private var collectionUri: String? = null
    /** 재생목록 각 항목의 작품 전체 트랙 번호(이어듣기 저장용). */
    private var collectionPositions: List<Int> = emptyList()
    private val _collection = MutableStateFlow<String?>(null)
    /** 지금 재생 중인 음성 작품 URI. */
    val collection: StateFlow<String?> = _collection

    val loop: StateFlow<Boolean> = prefs.loopEnabled.stateIn(scope, SharingStarted.Eagerly, false)
    // 화면이 꺼지는 순간 바로 판단해야 해서(기다리면 서비스 시작이 막힌다) 미리 값을 들고 있는다.
    private val videoBackground = prefs.backgroundPlayback.stateIn(scope, SharingStarted.Eagerly, false)
    private val audioBackground = prefs.audioBackground.stateIn(scope, SharingStarted.Eagerly, true)
    @Volatile private var appForeground = true
    private var serviceStopJob: Job? = null

    private fun keepsPlayingInBackground(): Boolean = when (_current.value?.kind) {
        MediaKind.AUDIO -> audioBackground.value
        MediaKind.VIDEO -> videoBackground.value
        null -> false
    }
    private val miniOnBack = prefs.miniOnBack.stateIn(scope, SharingStarted.Eagerly, true)

    private var tickJob: Job? = null
    private var loadJob: Job? = null
    private var mediaInfoSaved = false
    private var subtitleAutoOn = false
    /** 자막 때문에 재생이 실패해 자막을 빼고 다시 시도한 영상. */
    private var subtitleDroppedFor: String? = null
    /** 선명하게 보정을 켠 채 시작했는지(보정 처리 실패 시 한 번 끄고 다시 열려고). */
    private var effectsOn = false

    init {
        sync.onReady = { _player.value?.let { if (it.isPlaying) sync.onPlay(it.currentPosition) } }
        scope.launch {
            loop.collect { applyRepeat() }
        }
        // 재생 중에 백그라운드 재생 설정을 바꾸면 바로 반영한다.
        scope.launch { videoBackground.collect { updateService() } }
        scope.launch { audioBackground.collect { updateService() } }
    }

    val isActive: Boolean get() = _player.value != null

    // ───────────────────────── 시작 ─────────────────────────

    /** 라이브러리 영상 재생. 같은 영상이 이미 재생 중이면 전체 화면으로만 올린다. */
    fun playVideo(uri: String) {
        if (_current.value?.uri == uri && isActive) {
            _player.value?.let { ensurePrepared(it) }
            expand()
            return
        }
        _presentation.value = Presentation.FULL
        load {
            val v = repo.getVideo(uri) ?: return@load null
            val fromStart = prefs.alwaysStartFromBeginning.first()
            val (prev, next) = runCatching { repo.getAdjacentUris(v) }.getOrDefault(null to null)
            _prevUri.value = prev
            _nextUri.value = next
            collectionUri = null
            _collection.value = null
            listOf(videoItem(v, fromStart)) to 0
        }
    }

    /** 음성 작품 재생. [startIndex]가 null이면 마지막으로 듣던 트랙부터. */
    fun playAudio(workUri: String, workTitle: String, cover: CoverData?, startIndex: Int?, expand: Boolean = true) {
        if (expand) _presentation.value = Presentation.FULL
        else if (_presentation.value == Presentation.NONE) _presentation.value = Presentation.MINI
        load {
            val tracks = repo.getAudioTracks(workUri)
            if (tracks.isEmpty()) return@load null
            val fromStart = prefs.alwaysStartFromBeginning.first()
            val lastIdx = repo.progressOf(workUri).toInt()
            val full = (startIndex ?: if (fromStart) 0 else lastIdx).coerceIn(0, tracks.lastIndex)
            // 마지막으로 듣던 트랙이면 그 위치부터(설정 '항상 처음부터'가 꺼져 있을 때만).
            val startPos = if (!fromStart && full == lastIdx) repo.progressOf(tracks[full].uri) else 0L
            // 같은 하위 폴더만 이어 재생한다 — mp3/·wav/ 처럼 같은 트랙이 형식별로 있으면 두 번 듣게 된다.
            val section = tracks[full].section
            val queue = tracks.withIndex().filter { it.value.section == section }
            val idx = queue.indexOfFirst { it.index == full }
            _prevUri.value = null
            _nextUri.value = null
            collectionUri = workUri
            _collection.value = workUri
            collectionPositions = queue.map { it.index }
            queue.map { it.value }.mapIndexed { i, t ->
                PlayItem(
                    uri = t.uri,
                    title = t.title,
                    kind = MediaKind.AUDIO,
                    scriptUri = t.funscriptUri,
                    subtitleUri = t.transcriptUri?.takeIf { t.isVideo && !Uri.decode(it).endsWith(".lrc", ignoreCase = true) },
                    transcriptUri = t.transcriptUri,
                    durationMs = 0L,
                    width = 0,
                    height = 0,
                    startMs = if (i == idx) startPos else 0L,
                    collection = workTitle,
                    cover = cover ?: CoverData(t.uri, CoverKind.AUDIO_EMBED),
                    hasPicture = t.isVideo,
                )
            } to idx
        }
    }

    private fun videoItem(v: VideoEntity, fromStart: Boolean) = PlayItem(
        uri = v.uri,
        title = v.displayTitle,
        kind = MediaKind.VIDEO,
        scriptUri = v.funscriptUri,
        subtitleUri = v.subtitleUri,
        transcriptUri = null,
        durationMs = v.durationMs,
        width = v.width,
        height = v.height,
        startMs = if (fromStart) 0L
        else v.lastPositionMs.takeIf { it > 0 && (v.durationMs <= 0 || it < v.durationMs - 5000) } ?: 0L,
        collection = null,
        cover = null,
        hasPicture = true,
    )

    private fun load(block: suspend () -> Pair<List<PlayItem>, Int>?) {
        loadJob?.cancel()
        savePosition()
        _loading.value = true
        _error.value = null
        loadJob = scope.launch {
            val loaded = try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // 새 로드로 교체·닫기 — 오류가 아니다
            } catch (_: Exception) {
                null
            }
            if (loaded == null) {
                _loading.value = false
                _error.value = "load"
                if (_player.value == null) {
                    // 미니로 시작했으면 그리는 게 없어 조용히 실패한다 → 오류 화면을 보여준다.
                    _presentation.value = Presentation.FULL
                } else {
                    // 다른 게 이미 재생 중이면 그대로 두고 알리기만 한다.
                    _error.value = null
                    android.widget.Toast.makeText(app, com.pengnini.app.R.string.player_load_failed, android.widget.Toast.LENGTH_SHORT).show()
                }
                return@launch
            }
            val (list, idx) = loaded
            val hw = prefs.hwAccel.first()
            val sharpen = SharpenSetting(
                enabled = prefs.labSharpen.first(),
                shader = SharpenShader.fromKey(prefs.labSharpenShader.first()),
                strength = SharpenEffect.strengthOf(prefs.labSharpenStrength.first()),
            )
            val subtitleAuto = prefs.subtitleAuto.first()
            val speed = if (list[idx].kind == MediaKind.VIDEO) prefs.playbackSpeedX10.first() / 10f else _speed.value
            start(list, idx, hw, sharpen.takeIf { it.enabled && list[idx].kind == MediaKind.VIDEO }, subtitleAuto, speed)
            _loading.value = false
        }
    }

    private fun start(
        list: List<PlayItem>,
        idx: Int,
        hwAccel: Boolean,
        sharpen: SharpenSetting?,
        subtitleAuto: Boolean,
        speed: Float,
    ) {
        releasePlayer()
        subtitleAutoOn = subtitleAuto
        subtitleDroppedFor = null
        _abA.value = null
        _abB.value = null
        _subtitleOn.value = true
        _items.value = list
        _index.value = idx
        _current.value = list[idx]
        _speed.value = speed
        mediaInfoSaved = false

        val builder = ExoPlayer.Builder(app)
            .setMediaSourceFactory(DefaultMediaSourceFactory(RoutingDataSource.Factory(app, smb)))
        val voice = list[idx].kind == MediaKind.AUDIO
        // 첫 디코더가 못 열면(고해상도 VR 등) 다른 디코더로 한 번 더 시도한다.
        val renderers = if (hwAccel) DefaultRenderersFactory(app).setEnableDecoderFallback(true) else softwareRenderersFactory(app)
        // 음성은 원음 그대로: 24비트 이상을 16비트로 깎지 않는다. 이때 배속은 시스템 오디오가 맡는다.
        if (voice) renderers.setEnableAudioFloatOutput(true).setEnableAudioTrackPlaybackParams(true)
        builder.setRenderersFactory(renderers)
        // 화면이 꺼져도(음성 백그라운드) 스트리밍이 멈추지 않게, 통화·다른 앱 소리에는 양보하게.
        builder.setWakeMode(if (list.any { SmbManager.isSmb(ZipUri.archive(it.uri)) }) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL)
        builder.setAudioAttributes(
            androidx.media3.common.AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                // 음성을 '대화'로 알리면 기기 음향 보정이 음성용으로 바뀌어 저음·고음이 깎일 수 있다.
                .setContentType(if (voice) C.AUDIO_CONTENT_TYPE_MUSIC else C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true,
        )
        builder.setHandleAudioBecomingNoisy(true) // 이어폰을 빼면 일시정지
        val p = builder.build()
        // 실험실: 선명하게 보정. GL 파이프라인 초기화는 기기에 따라 실패할 수 있어,
        // 실패해도 보정만 빠지고 재생은 그대로 이어지게 감싼다.
        // 실제 GL 초기화는 재생이 시작될 때라 여기서 못 잡는 실패는 onPlayerError에서 보정을 끄고 다시 연다.
        effectsOn = sharpen != null &&
            runCatching { p.setVideoEffects(listOf(SharpenEffect(sharpen.shader, sharpen.strength))) }.isSuccess
        p.setMediaItems(list.map { buildMediaItem(it, subtitleAuto) }, idx, list[idx].startMs)
        p.playbackParameters = PlaybackParameters(speed)
        p.addListener(listener)
        p.prepare()
        // 불러오는 사이 앱이 내려갔고 백그라운드 재생이 꺼져 있으면 저절로 재생되지 않게.
        p.playWhenReady = appForeground || keepsPlayingInBackground()
        _player.value = p
        applyRepeat()
        onItemChanged(list[idx])
        startTicker()
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _isPlaying.value = isPlaying
            val p = _player.value ?: return
            if (isPlaying) sync.onPlay(p.currentPosition) else sync.onPause()
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (!events.containsAny(
                    Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED,
                )
            ) return
            _playIntent.value = wantsPlay(player) && player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
            updateService()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            // 다른 트랙으로 넘어간 경우는 새 스크립트 준비가 끝난 뒤(onReady)에 보낸다 — 이전 스크립트로 재생되지 않게.
            if (newPosition.mediaItemIndex != oldPosition.mediaItemIndex) return
            if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                sync.onSeek(newPosition.positionMs, _player.value?.isPlaying == true)
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val p = _player.value ?: return
            val i = p.currentMediaItemIndex
            val list = _items.value
            val ended = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
            if (ended && _sleep.value?.endOfTrack == true) {
                p.pause()
                _sleep.value = null
            }
            if (i !in list.indices || i == _index.value) return
            // 이전 트랙을 끝까지 들었으면 처음으로 되돌려 둔다(건너뛴 경우는 next/prev가 위치를 이미 저장).
            if (ended) list.getOrNull(_index.value)?.let { prev -> scope.launch { repo.setLastPosition(prev.uri, 0) } }
            _index.value = i
            _current.value = list[i]
            mediaInfoSaved = false
            // A-B 구간은 이전 트랙의 시간이라 새 트랙에서는 지운다.
            _abA.value = null
            _abB.value = null
            onItemChanged(list[i])
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val p = _player.value ?: return
            val cur = _current.value ?: return
            if (playbackState == Player.STATE_READY) _error.value = null
            if (playbackState == Player.STATE_ENDED) {
                scope.launch { repo.setLastPosition(cur.uri, 0) }
                if (_sleep.value?.endOfTrack == true) _sleep.value = null
            }
            if (playbackState == Player.STATE_READY && !mediaInfoSaved && cur.durationMs <= 0L) {
                mediaInfoSaved = true
                val d = p.duration.takeIf { it > 0 } ?: return
                sync.updateDuration(cur.uri, d)
                val updated = cur.copy(durationMs = d, width = p.videoSize.width, height = p.videoSize.height)
                _current.value = updated
                _items.value = _items.value.toMutableList().also { l -> if (_index.value in l.indices) l[_index.value] = updated }
                if (cur.kind == MediaKind.VIDEO) {
                    scope.launch { repo.updateMediaInfo(cur.uri, d, p.videoSize.width, p.videoSize.height) }
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val p = _player.value
            val cur = _current.value
            // 선명하게 보정의 화면 처리가 이 기기에서 안 되면 보정만 빼고 이어서 재생한다.
            if (p != null && effectsOn && error.errorCode in VIDEO_EFFECT_ERRORS) {
                effectsOn = false
                runCatching { p.setVideoEffects(emptyList()) }
                p.prepare()
                return
            }
            // 자막 파일이 없거나 깨졌어도 영상은 볼 수 있게, 한 번은 자막을 빼고 다시 연다.
            // 파일 읽기·해석 오류일 때만 — 디코더·출력 오류까지 자막 탓으로 돌리면 자막만 사라진다.
            if (p != null && cur != null && cur.subtitleUri != null &&
                subtitleAutoOn && subtitleDroppedFor != cur.uri && error.errorCode in 2000..3999
            ) {
                subtitleDroppedFor = cur.uri
                val i = p.currentMediaItemIndex
                val pos = p.currentPosition
                p.replaceMediaItem(i, buildMediaItem(cur, false))
                p.seekTo(i, pos)
                p.prepare()
                return
            }
            _error.value = error.errorCodeName
        }
    }

    private fun onItemChanged(item: PlayItem) {
        _error.value = null
        sync.load(HandySync.Target(item.uri, item.title, item.scriptUri, item.durationMs, item.kind == MediaKind.AUDIO), _speed.value)
        _heatmap.value = null
        _transcript.value = emptyList()
        collectionUri?.let { work ->
            val pos = collectionPositions.getOrElse(_index.value) { _index.value }
            scope.launch { repo.setLastPosition(work, pos.toLong()) }
        }
        scope.launch {
            val script = item.scriptUri
            if (script != null && prefs.labScriptHeatmap.first()) {
                val bytes = withContext(Dispatchers.IO) { runCatching { readBytes(app, script) }.getOrNull() }
                if (bytes != null && _current.value?.uri == item.uri) {
                    _heatmap.value = withContext(Dispatchers.Default) { ScriptTools.heatmap(bytes) }
                }
            }
        }
        item.transcriptUri?.let { t ->
            scope.launch {
                val lines = withContext(Dispatchers.IO) {
                    runCatching { readBytes(app, t)?.let { TranscriptParser.parse(it) } }.getOrNull()
                }
                if (_current.value?.uri == item.uri) _transcript.value = lines.orEmpty()
            }
        }
    }

    // ───────────────────────── 조작 ─────────────────────────

    fun togglePlay() {
        val p = _player.value ?: return
        // 버퍼링 중에도 멈출 수 있게 '재생하려는 상태'로 판단한다.
        val suppressed = p.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE
        if (wantsPlay(p) && !suppressed) {
            p.pause()
        } else {
            if (suppressed) p.pause() // 소리를 빼앗긴 상태면 다시 요청하도록
            resume(p)
        }
    }

    /** 재생 오류 뒤 '다시 시도'. 보던 위치에서 이어 연다. */
    fun retry() {
        _player.value?.let { resume(it) }
    }

    private fun resume(p: Player) {
        ensurePrepared(p)
        if (p.playbackState == Player.STATE_ENDED) p.seekTo(p.currentMediaItemIndex, 0)
        p.play()
    }

    /** 오류로 멈춘 플레이어는 다시 준비해야 재생된다. */
    private fun ensurePrepared(p: Player) {
        if (p.playbackState != Player.STATE_IDLE) return
        _error.value = null
        p.prepare()
    }

    private fun wantsPlay(p: Player?): Boolean =
        p != null && p.playWhenReady && (p.playbackState == Player.STATE_READY || p.playbackState == Player.STATE_BUFFERING)

    fun seekTo(ms: Long) {
        val p = _player.value ?: return
        val max = p.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        p.seekTo(ms.coerceIn(0L, max))
        ensurePrepared(p)
    }

    fun seekBy(deltaMs: Long) {
        val p = _player.value ?: return
        seekTo(p.currentPosition + deltaMs)
    }

    val hasPrev: Boolean
        get() = when (_current.value?.kind) {
            MediaKind.AUDIO -> _index.value > 0
            MediaKind.VIDEO -> _prevUri.value != null
            null -> false
        }

    val hasNext: Boolean
        get() = when (_current.value?.kind) {
            MediaKind.AUDIO -> _index.value < _items.value.lastIndex
            MediaKind.VIDEO -> _nextUri.value != null
            null -> false
        }

    fun next() {
        when (_current.value?.kind) {
            MediaKind.AUDIO -> _player.value?.let {
                savePosition()
                if (it.hasNextMediaItem()) it.seekToNextMediaItem()
                ensurePrepared(it)
            }
            MediaKind.VIDEO -> _nextUri.value?.let { replaceVideo(it) }
            null -> {}
        }
    }

    fun prev() {
        when (_current.value?.kind) {
            MediaKind.AUDIO -> _player.value?.let {
                savePosition()
                // 몇 초 이상 들었으면 처음으로, 아니면 이전 트랙
                if (it.currentPosition > 3000 || !it.hasPreviousMediaItem()) it.seekTo(0) else it.seekToPreviousMediaItem()
                ensurePrepared(it)
            }
            MediaKind.VIDEO -> _prevUri.value?.let { replaceVideo(it) }
            null -> {}
        }
    }

    /**
     * 작품 상세에서 트랙을 눌렀을 때. 이미 그 작품의 같은 재생목록에 있으면 플레이어를 새로 만들지 않고 이동만 한다.
     * @param fullIndex 작품 전체 트랙 목록에서의 번호(null = 마지막으로 듣던 곳부터).
     */
    fun playWorkTrack(workUri: String, workTitle: String, cover: CoverData?, fullIndex: Int?) {
        if (_collection.value == workUri && isActive) {
            if (fullIndex == null) {
                if (_presentation.value == Presentation.DOCKED) minimize()
                _player.value?.let { if (!it.isPlaying) resume(it) }
                return
            }
            val q = collectionPositions.indexOf(fullIndex)
            if (q >= 0) {
                playIndex(q)
                return
            }
        }
        playAudio(workUri, workTitle, cover, fullIndex, expand = false)
    }

    /** 재생목록에서 트랙 하나로 바로 이동. */
    fun playIndex(i: Int) {
        val p = _player.value ?: return
        if (i !in _items.value.indices) return
        savePosition()
        p.seekTo(i, 0)
        resume(p)
    }

    private fun replaceVideo(uri: String) {
        load {
            val v = repo.getVideo(uri) ?: return@load null
            val fromStart = prefs.alwaysStartFromBeginning.first()
            val (prev, next) = runCatching { repo.getAdjacentUris(v) }.getOrDefault(null to null)
            _prevUri.value = prev
            _nextUri.value = next
            collectionUri = null
            _collection.value = null
            listOf(videoItem(v, fromStart)) to 0
        }
    }

    fun setSpeed(s: Float) {
        _speed.value = s
        _player.value?.playbackParameters = PlaybackParameters(s)
        sync.setSpeed(s)
    }

    fun setLoop(enabled: Boolean) {
        scope.launch { prefs.setLoop(enabled) }
    }

    private fun applyRepeat() {
        val p = _player.value ?: return
        p.repeatMode = when {
            !loop.value -> Player.REPEAT_MODE_OFF
            _current.value?.kind == MediaKind.AUDIO -> Player.REPEAT_MODE_ALL
            else -> Player.REPEAT_MODE_ONE
        }
    }

    fun toggleSubtitle() {
        val p = _player.value ?: return
        val on = !_subtitleOn.value
        _subtitleOn.value = on
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !on)
            .build()
    }

    /** A-B 구간반복: 1탭=A, 2탭=B(반복 시작), 3탭=해제. */
    fun toggleAb() {
        val p = _player.value ?: return
        val a = _abA.value
        val b = _abB.value
        val pos = p.currentPosition
        when {
            a == null -> _abA.value = pos
            b == null -> {
                val lo = minOf(a, pos)
                val hi = maxOf(a, pos)
                if (hi - lo >= 500) {
                    _abA.value = lo
                    _abB.value = hi
                } else {
                    _abA.value = pos
                }
            }
            else -> {
                _abA.value = null
                _abB.value = null
            }
        }
        startTicker()
    }

    /** 잠자기 타이머. minutes=0이면 해제, -1이면 지금 트랙이 끝날 때. */
    fun setSleep(minutes: Int) {
        _sleep.value = when {
            minutes == 0 -> null
            minutes < 0 -> SleepTimer(null, true)
            else -> SleepTimer(SystemClock.elapsedRealtime() + minutes * 60_000L, false)
        }
    }

    // ───────────────────────── 표시 ─────────────────────────

    fun expand() {
        if (isActive) _presentation.value = Presentation.FULL
    }

    fun minimize() {
        if (isActive) _presentation.value = Presentation.MINI
    }

    fun dock() {
        if (isActive) _presentation.value = Presentation.DOCKED
    }

    /** 전체 화면에서 뒤로가기. 설정에 따라 미니로 내리거나 재생을 끝낸다. */
    fun onBackFromFull() {
        // 아직 플레이어가 없으면(불러오는 중·실패) 내릴 것이 없으니 닫는다.
        if (miniOnBack.value && isActive) minimize() else close()
    }

    fun close() {
        loadJob?.cancel()
        savePosition()
        releasePlayer()
        _items.value = emptyList()
        _current.value = null
        _presentation.value = Presentation.NONE
        _loading.value = false
        _error.value = null
        _sleep.value = null
        collectionUri = null
        _collection.value = null
        PlaybackService.stop(app)
    }

    private fun releasePlayer() {
        tickJob?.cancel()
        sync.stop()
        val p = _player.value ?: return
        _player.value = null
        _isPlaying.value = false
        _playIntent.value = false
        p.removeListener(listener)
        runCatching { p.release() }
    }

    // ───────────────────────── 생명주기 ─────────────────────────

    /**
     * 백그라운드 재생이 허용된 미디어는 재생이 시작될 때(앱이 화면에 있을 때) 알림 서비스를 올린다.
     * 화면이 꺼지는 순간에 올리면 Android 12+가 막을 수 있어서다. 멈추면 잠시 뒤 내린다.
     */
    private fun updateService() {
        serviceStopJob?.cancel()
        val p = _player.value ?: return
        // 버퍼링이나 잠깐 소리를 양보한 동안에는 내리지 않는다(백그라운드에서는 다시 못 올린다).
        if (wantsPlay(p) && keepsPlayingInBackground()) {
            if (p.isPlaying) PlaybackService.start(app, _current.value?.title.orEmpty())
        } else {
            serviceStopJob = scope.launch {
                delay(if (appForeground) 0L else SERVICE_LINGER_MS)
                if (!(wantsPlay(_player.value) && keepsPlayingInBackground())) PlaybackService.stop(app)
            }
        }
    }

    /** 앱이 화면에서 사라짐. 백그라운드 재생이 허용되지 않은 미디어는 멈춘다(불러오는 중이어도). */
    fun onAppBackground(@Suppress("UNUSED_PARAMETER") context: Context) {
        appForeground = false
        val p = _player.value ?: return
        savePosition()
        if (!keepsPlayingInBackground()) p.playWhenReady = false
    }

    fun onAppForeground(@Suppress("UNUSED_PARAMETER") context: Context) {
        appForeground = true
        // 재생 중이 아니면 남아 있는 알림을 정리한다(재생 중이면 계속 둔다).
        if (!wantsPlay(_player.value)) PlaybackService.stop(app)
    }

    private fun savePosition() {
        val p = _player.value ?: return
        val cur = _current.value ?: return
        val pos = p.currentPosition
        val dur = p.duration.takeIf { it > 0 } ?: cur.durationMs
        val value = when {
            dur > 0 && pos >= dur - 5000 -> 0L
            pos > 0 -> pos
            else -> return
        }
        scope.launch { repo.setLastPosition(cur.uri, value) }
    }

    /**
     * 주기 작업 하나로 묶는다: 이어보기 위치 저장(5초), A-B 반복 확인, 잠자기 타이머.
     * A-B가 걸려 있을 때만 촘촘히 돈다.
     */
    private fun startTicker() {
        tickJob?.cancel()
        tickJob = scope.launch {
            var sinceSave = 0L
            while (true) {
                val step = if (_abB.value != null) 100L else 1000L
                delay(step)
                val p = _player.value ?: break
                val a = _abA.value
                val b = _abB.value
                if (a != null && b != null && p.isPlaying && p.currentPosition >= b) p.seekTo(a)
                sinceSave += step
                if (sinceSave >= 5000 && p.isPlaying) {
                    sinceSave = 0
                    savePosition()
                }
                val s = _sleep.value
                if (s?.endAt != null && SystemClock.elapsedRealtime() >= s.endAt) {
                    p.pause()
                    _sleep.value = null
                }
            }
        }
    }

    companion object {
        private val VIDEO_EFFECT_ERRORS = setOf(
            PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED,
            PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED,
        )

        /** 백그라운드에서 멈춘 뒤 알림을 유지하는 시간(다시 재생할 수 있게 잠깐 남긴다). */
        private const val SERVICE_LINGER_MS = 60_000L

        /**
         * 하드웨어 가속을 끈 경우에 쓸 렌더러 팩토리 — 소프트웨어 디코더를 우선한다.
         * 해당 코덱에 소프트웨어 디코더가 아예 없으면 원래 목록으로 되돌려 재생 실패를 막는다.
         */
        private fun softwareRenderersFactory(context: Context): DefaultRenderersFactory =
            DefaultRenderersFactory(context)
                .setEnableDecoderFallback(true)
                .setMediaCodecSelector(
                    MediaCodecSelector { mimeType, secure, tunneling ->
                        val all = MediaCodecUtil.getDecoderInfos(mimeType, secure, tunneling)
                        all.filter { it.softwareOnly }.ifEmpty { all }
                    },
                )

        private fun buildMediaItem(item: PlayItem, subtitleAuto: Boolean): MediaItem {
            val builder = MediaItem.Builder().setUri(Uri.parse(item.uri)).setMediaId(item.uri)
            val sub = item.subtitleUri
            if (subtitleAuto && sub != null) {
                val lower = Uri.decode(sub).lowercase()
                val mime = when {
                    lower.endsWith(".vtt") -> MimeTypes.TEXT_VTT
                    lower.endsWith(".ass") || lower.endsWith(".ssa") -> MimeTypes.TEXT_SSA
                    else -> MimeTypes.APPLICATION_SUBRIP
                }
                builder.setSubtitleConfigurations(
                    listOf(
                        MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub))
                            .setMimeType(mime)
                            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                            .build(),
                    ),
                )
            }
            return builder.build()
        }
    }
}
