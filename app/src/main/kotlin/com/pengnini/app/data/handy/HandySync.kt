package com.pengnini.app.data.handy

import com.pengnini.app.data.media.AudioLevels
import com.pengnini.app.data.prefs.PrefsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicReference

sealed class HandySyncState {
    data object Idle : HandySyncState()
    data object Uploading : HandySyncState()
    data object Preparing : HandySyncState()
    data object Ready : HandySyncState()
    data class Error(val message: String) : HandySyncState()
}

/** 기기로 보낼 재생 명령. 단일 통로로 직렬화해 순서 꼬임을 막는다. */
private sealed interface DeviceCommand {
    data class Play(val serverTime: Long, val startTimeMs: Long) : DeviceCommand
    data object Stop : DeviceCommand
}

/**
 * 지금 재생 중인 미디어 하나와 기기를 맞추는 세션.
 * 플레이어 화면이 아니라 앱 전역 재생기([com.pengnini.app.playback.PlaybackController])에 붙어 있어
 * 미니 플레이어로 내려 만화를 보는 동안에도 동기화가 끊기지 않는다.
 *
 * @param readScript 스크립트 URI → 바이트(로컬·SMB 공통). 실패 시 null.
 * @param audioLevels 트랙 URI·진행률 알림 → 소리 세기([com.pengnini.app.data.media.AudioLevels]). 실패 시 null.
 */
class HandySync(
    private val scope: CoroutineScope,
    private val handy: HandyRepository,
    private val prefs: PrefsStore,
    private val readScript: suspend (String) -> ByteArray?,
    private val audioLevels: suspend (String, (Float) -> Unit) -> ByteArray?,
) {
    /** 동기화 대상. 영상이든 음성 트랙이든 같은 모양. */
    data class Target(val key: String, val name: String, val scriptUri: String?, val durationMs: Long, val isAudio: Boolean)

    private val _state = MutableStateFlow<HandySyncState>(HandySyncState.Idle)
    val state: StateFlow<HandySyncState> = _state

    private val _analysis = MutableStateFlow<Float?>(null)
    /** 트랙 소리를 분석 중이면 진행률(0..1). 금방 끝나는 분석은 알리지 않는다. */
    val analysis: StateFlow<Float?> = _analysis

    val syncOffsetMs: StateFlow<Int> = prefs.syncOffsetMs.stateIn(scope, SharingStarted.Eagerly, 0)
    val strokeMin: StateFlow<Int> = prefs.strokeMin.stateIn(scope, SharingStarted.Eagerly, 0)
    val strokeMax: StateFlow<Int> = prefs.strokeMax.stateIn(scope, SharingStarted.Eagerly, 100)

    @Volatile private var serverOffset = 0L
    @Volatile private var initialized = false
    @Volatile private var speed = 1.0f
    @Volatile private var target: Target? = null
    private var setupJob: Job? = null

    /** 보낸 명령 순번. 재시도 중에 새 명령이 들어오면 옛 명령 재시도를 그만둔다. */
    @Volatile private var seq = 0L
    @Volatile private var lastWasStop = false
    private var stopRetries = 0

    private fun send(cmd: DeviceCommand) {
        seq++
        lastWasStop = cmd is DeviceCommand.Stop
        commands.trySend(cmd)
    }

    // 기기 명령 단일 통로(CONFLATED) — 빠른 시크/버퍼링으로 명령이 몰려도
    // 항상 마지막 의도만 순서대로 전달돼 정지/재생이 뒤섞이지 않는다.
    private val commands = Channel<DeviceCommand>(Channel.CONFLATED)

    /** 명령 하나가 나가는 동안 잡는다. 통로 밖에서 바로 멈출 때([stopDevice]) 뒤섞이지 않게. */
    private val deviceLock = Mutex()

    /** 준비가 끝났을 때 현재 위치로 재생 명령을 다시 보내 달라고 재생기에 알린다. */
    var onReady: () -> Unit = {}

    init {
        scope.launch {
            for (cmd in commands) deviceLock.withLock {
                when (cmd) {
                    // 일시적 네트워크 블립은 짧게 재시도해 자가회복, 계속 실패할 때만 오류 표시.
                    is DeviceCommand.Play ->
                        if (retry { handy.play(cmd.serverTime, cmd.startTimeMs) }) {
                            stopRetries = 0
                            if (initialized && _state.value is HandySyncState.Error) {
                                _state.value = HandySyncState.Ready
                            }
                        } else {
                            _state.value = HandySyncState.Error("기기 전송 실패")
                        }
                    // 정지가 끝내 안 되면 기기가 계속 움직인다 — 오류로 알리고 잠시 뒤 다시 보낸다.
                    DeviceCommand.Stop -> if (!retry { handy.stop() }) {
                        _state.value = HandySyncState.Error("기기 정지 실패")
                        if (stopRetries++ < MAX_STOP_RETRIES) {
                            scope.launch {
                                delay(STOP_RETRY_DELAY_MS)
                                if (lastWasStop) send(DeviceCommand.Stop)
                            }
                        }
                    } else {
                        stopRetries = 0
                    }
                }
            }
        }
        // 준비 완료 시 현재 세기 범위를 기기에 반영
        scope.launch {
            state.collect { if (it is HandySyncState.Ready) runCatching { handy.setStrokeRange(strokeMin.value, strokeMax.value) } }
        }
        // 반전 설정이 바뀌면 다시 올린다. 첫 값(저장된 현재 값)은 무시.
        scope.launch { prefs.scriptInvert.drop(1).collect { if (_state.value !is HandySyncState.Idle) resync() } }
        // 음성 동기화 설정을 바꾸면 듣던 트랙에 바로 반영한다.
        scope.launch {
            combine(prefs.labVoiceSync, prefs.labVoiceSyncSpeed, prefs.defaultScriptCpm) { m, s, c ->
                // 지금 상태에 영향을 주는 값만 남겨 엉뚱한 설정에는 다시 올리지 않는다.
                when (m) {
                    VOICE_SYNC_AUDIO -> m to s
                    VOICE_SYNC_DEFAULT -> m to c
                    else -> m to 0
                }
            }.distinctUntilChanged().drop(1).collect {
                val t = target ?: return@collect
                if (!t.isAudio || t.scriptUri != null || !handy.hasKey) return@collect
                if (initialized || setupJob?.isActive == true) send(DeviceCommand.Stop)
                reset()
                start()
            }
        }
        // 오프셋을 바꾸면(퀵슬롯) 재생 중일 때 현재 위치로 다시 맞춘다.
        scope.launch {
            syncOffsetMs.drop(1).collect {
                delay(200)
                if (initialized) onReady()
            }
        }
    }

    val hasTarget: Boolean get() = target != null

    /** 새 미디어로 바꾼다. 같은 대상이면 아무 것도 하지 않는다. */
    fun load(t: Target?, playbackSpeed: Float) {
        if (t?.key == target?.key && t?.scriptUri == target?.scriptUri) return
        // 이전 대상의 스크립트가 기기에서 계속 돌지 않게 먼저 멈춘다(명령 통로로 보내 순서 보장).
        if (initialized || setupJob?.isActive == true) send(DeviceCommand.Stop)
        target = t
        speed = playbackSpeed
        reset()
        if (t != null) start()
    }

    /**
     * 길이를 모른 채(네트워크 공유 등) 기본 패턴을 임시 길이로 올렸다면, 실제 길이를 알게 됐을 때 다시 만든다.
     * 그래야 임시 길이보다 긴 영상 뒷부분에서 멈추지 않는다.
     */
    fun updateDuration(key: String, durationMs: Long) {
        val t = target ?: return
        if (t.key != key || t.durationMs > 0 || durationMs <= 0) return
        target = t.copy(durationMs = durationMs)
        if (t.scriptUri != null || !handy.hasKey) return
        scope.launch {
            if (t.isAudio && prefs.labVoiceSync.first() != VOICE_SYNC_DEFAULT) return@launch
            if (target?.key == key && (initialized || setupJob?.isActive == true)) resync()
        }
    }

    private fun reset() {
        setupJob?.cancel()
        initialized = false
        _state.value = HandySyncState.Idle
    }

    private fun start() {
        val t = target ?: return
        if (!handy.hasKey) return
        setupJob = scope.launch {
            // 올리는 스크립트에 반영한 배속. 준비 중에 배속이 바뀌면 끝난 뒤 다시 올린다.
            val uploadSpeed = speed
            val useDefault = t.scriptUri == null
            // 스크립트가 없으면: 영상은 기본 스크립트 설정, 음성은 실험실의 음성 동기화 설정을 따른다.
            val voiceMode = if (useDefault && t.isAudio) prefs.labVoiceSync.first() else VOICE_SYNC_DEFAULT
            if (useDefault) {
                if (t.isAudio) {
                    if (voiceMode != VOICE_SYNC_AUDIO && voiceMode != VOICE_SYNC_DEFAULT) return@launch
                } else if (!prefs.defaultScriptEnabled.first()) {
                    return@launch
                }
            }
            val invert = prefs.scriptInvert.first()
            _state.value = HandySyncState.Uploading
            try {
                // JSON 변환은 스크립트가 크면 수십 ms가 걸린다 — 메인 스레드에서 하지 않는다.
                val bytes = if (useDefault && voiceMode == VOICE_SYNC_AUDIO) {
                    // 긴 트랙은 처음 한 번 분석하는 동안 기다린다(재생은 그대로 이어진다).
                    val voiceSpeed = prefs.labVoiceSyncSpeed.first()
                    val levels = analyze(t.key) ?: run {
                        _state.value = HandySyncState.Error("음성 분석 실패")
                        return@launch
                    }
                    withContext(Dispatchers.Default) {
                        ScriptTools.transform(ScriptTools.audioScript(levels, AudioLevels.FRAME_MS, voiceSpeed), invert, uploadSpeed)
                    }
                } else if (useDefault) withContext(Dispatchers.Default) {
                    val cpm = prefs.defaultScriptCpm.first()
                    val durMs = t.durationMs.takeIf { it > 0 } ?: 7_200_000L // 길이 미상(SMB 등) 시 2시간
                    // 반전은 대칭이라 적용 불필요.
                    ScriptTools.transform(ScriptTools.defaultScript(durMs, cpm), false, uploadSpeed)
                } else run {
                    val raw = readScript(t.scriptUri!!) ?: run {
                        _state.value = HandySyncState.Error("스크립트 읽기 실패")
                        return@launch
                    }
                    withContext(Dispatchers.Default) { ScriptTools.transform(raw, invert, uploadSpeed) }
                }
                if (bytes == null) {
                    _state.value = HandySyncState.Error("스크립트 변환 실패")
                    return@launch
                }
                val sha = withContext(Dispatchers.Default) { handy.sha256(bytes) }
                val url = handy.uploadScript(if (useDefault) "default" else t.name, bytes, sha).getOrElse {
                    _state.value = HandySyncState.Error("업로드 실패: ${it.message ?: "알 수 없음"}")
                    return@launch
                }
                _state.value = HandySyncState.Preparing
                handy.setupHssp(url, sha).getOrElse {
                    _state.value = HandySyncState.Error("setup 실패")
                    return@launch
                }
                serverOffset = handy.syncOffset(samples = 10) ?: run {
                    _state.value = HandySyncState.Error("시간 동기화 실패")
                    return@launch
                }
                if (speed != uploadSpeed) {
                    resync()
                    return@launch
                }
                initialized = true
                _state.value = HandySyncState.Ready
                onReady()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = HandySyncState.Error(e.message ?: "오류")
            }
        }
    }

    private suspend fun analyze(uri: String): ByteArray? = coroutineScope {
        val progress = AtomicReference(0f)
        val ticker = launch {
            delay(ANALYSIS_SHOW_DELAY_MS)
            while (true) {
                _analysis.value = progress.get()
                delay(200)
            }
        }
        try {
            audioLevels(uri) { progress.set(it) }
        } finally {
            ticker.cancel()
            _analysis.value = null
        }
    }

    /** 반전·배속 변경 시: 정지 → 재업로드. */
    private fun resync() {
        if (target == null || !handy.hasKey) return
        send(DeviceCommand.Stop)
        reset()
        start()
    }

    /** 배속을 스크립트에 반영하기 위해, 이미 업로드된 상태면 재업로드. */
    fun setSpeed(s: Float) {
        val v = s.coerceIn(0.25f, 4f)
        if (v == speed) return
        speed = v
        if (initialized) resync()
    }

    /** 사용자가 오류 배지를 눌러 재연결. */
    fun retry() {
        if (_state.value is HandySyncState.Ready) return
        reset()
        start()
    }

    // 스크립트 설정이 끝난 뒤(initialized)면 Ready/Error 무관하게 명령을 보낸다.
    // → 일시 실패로 Error가 돼도 다음 재생/시크에서 자동 재시도되어 스스로 회복.
    fun onPlay(positionMs: Long) {
        if (initialized) send(playCommand(positionMs))
    }

    fun onPause() {
        if (initialized) send(DeviceCommand.Stop)
    }

    fun onSeek(positionMs: Long, playing: Boolean) {
        if (initialized && playing) send(playCommand(positionMs))
    }

    /** 재생 종료·미디어 해제: 기기를 멈추고 대상을 비운다. */
    fun stop() {
        val wasActive = initialized || setupJob?.isActive == true
        target = null
        reset()
        if (wasActive && handy.hasKey) send(DeviceCommand.Stop)
    }

    /** 기기를 지금 바로 멈추고 그 결과를 기다린다(키를 바꾸거나 앱을 끝내기 직전). 대상은 남겨 둔다. */
    suspend fun stopDevice() {
        val wasActive = initialized || setupJob?.isActive == true
        reset()
        if (!wasActive || !handy.hasKey) return
        seq++ // 나가 있는 명령의 재시도를 그만두게
        lastWasStop = false
        while (commands.tryReceive().isSuccess) Unit
        deviceLock.withLock { withTimeoutOrNull(CMD_TIMEOUT_MS) { handy.stop() } }
    }

    /** 이전 키의 기기를 멈춘 뒤 [apply]로 키를 바꾸고, 재생 중이면 새 키로 다시 맞춘다. */
    fun changeKey(apply: () -> Unit) {
        scope.launch {
            stopDevice()
            apply()
            reset()
            start()
        }
    }

    fun setOffset(ms: Int) {
        scope.launch { prefs.setSyncOffsetMs(ms) }
    }

    fun setStrokeRange(min: Int, max: Int) {
        scope.launch {
            prefs.setStrokeRange(min, max)
            if (_state.value is HandySyncState.Ready) runCatching { handy.setStrokeRange(min, max) }
        }
    }

    /** 위치와 서버시각을 같은 시점에 함께 캡처해 어긋남을 막는다. */
    private fun playCommand(positionMs: Long): DeviceCommand.Play {
        // 스크립트에 배속을 미리 반영해 두었으므로 보내는 위치도 1/speed로 환산
        val adjusted = ((positionMs + syncOffsetMs.value).coerceAtLeast(0) / speed).toLong()
        return DeviceCommand.Play(System.currentTimeMillis() + serverOffset, adjusted)
    }

    /** 짧은 시간 제한으로 재시도. 그사이 새 명령이 들어오면 이 명령은 의미가 없으므로 성공으로 치고 넘어간다. */
    private suspend fun retry(block: suspend () -> Result<Unit>): Boolean {
        val mine = seq
        repeat(CMD_MAX_ATTEMPTS) { attempt ->
            if (seq != mine) return true
            val ok = withTimeoutOrNull(CMD_TIMEOUT_MS) { block().isSuccess } ?: false
            if (ok) return true
            if (attempt < CMD_MAX_ATTEMPTS - 1) delay(CMD_RETRY_DELAY_MS)
        }
        return seq != mine
    }

    companion object {
        /** 음성 동기화(실험실): 하지 않음 / 소리에 맞추기 / 기본 스크립트. */
        const val VOICE_SYNC_OFF = "off"
        const val VOICE_SYNC_AUDIO = "audio"
        const val VOICE_SYNC_DEFAULT = "default"

        private const val ANALYSIS_SHOW_DELAY_MS = 500L
        private const val CMD_MAX_ATTEMPTS = 3 // 최초 1회 + 재시도 2회
        private const val CMD_RETRY_DELAY_MS = 300L
        private const val CMD_TIMEOUT_MS = 4_000L
        private const val MAX_STOP_RETRIES = 5
        private const val STOP_RETRY_DELAY_MS = 3_000L
    }
}

/** 로비(탭 화면) 상단에 보이는 기기 연결 상태. */
sealed class HandyLink {
    data object NoKey : HandyLink()
    data object Checking : HandyLink()
    data class Connected(val battery: Int?) : HandyLink()
    data object Offline : HandyLink()
}

/**
 * 앱을 열면(설정 ON 시) 기기 연결을 확인하고 서버 시간 동기화까지 미리 해 둔다.
 * 재생할 때 가장 오래 걸리는 왕복 측정을 미리 치러 두어 첫 재생이 빨라진다.
 */
class HandyLinkMonitor(private val scope: CoroutineScope, private val handy: HandyRepository) {
    private val _link = MutableStateFlow<HandyLink>(HandyLink.NoKey)
    val link: StateFlow<HandyLink> = _link
    private var job: Job? = null

    /** @param force 키가 바뀌었을 때: 진행 중인 확인(옛 키)을 버리고 다시 확인한다. */
    fun connect(force: Boolean = false) {
        if (!handy.hasKey) {
            refreshKeyState()
            return
        }
        if (job?.isActive == true) {
            if (!force) return
            job?.cancel()
        }
        _link.value = HandyLink.Checking
        job = scope.launch {
            val ok = runCatching { handy.prewarm() }.getOrDefault(false)
            val result = if (ok) {
                HandyLink.Connected(runCatching { handy.fetchStatus().getOrNull()?.battery }.getOrNull())
            } else {
                HandyLink.Offline
            }
            ensureActive() // 그사이 키가 바뀌었으면 옛 결과를 쓰지 않는다
            _link.value = result
        }
    }

    /** 키가 바뀌거나 지워졌을 때 상태만 갱신. */
    fun refreshKeyState() {
        if (!handy.hasKey) {
            job?.cancel()
            _link.value = HandyLink.NoKey
        } else if (_link.value is HandyLink.NoKey) {
            _link.value = HandyLink.Offline
        }
    }
}
