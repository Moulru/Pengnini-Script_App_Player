package com.pengnini.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.content.BroadcastReceiver
import android.content.res.Configuration
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.pengnini.app.ui.player.Pip
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.pengnini.app.playback.Presentation
import com.pengnini.app.ui.PengniniApp
import com.pengnini.app.ui.lock.RestoredLockGate
import com.pengnini.app.ui.theme.PengniniTheme

/**
 * 볼륨 키를 화면(만화 뷰어)에 넘겨주는 통로. 뷰어가 떠 있을 때만 [handler]가 있고,
 * true를 돌려주면 시스템 볼륨 조절 대신 쪽 넘김으로 쓴다.
 */
object KeyBus {
    @Volatile var handler: ((Int) -> Boolean)? = null
}

@OptIn(kotlinx.coroutines.FlowPreview::class)
class MainActivity : ComponentActivity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(withAppLocale(base))

    private val notiPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* 결과 무시: 거부돼도 앱은 동작, 알림만 안 보임 */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 다크 고정 — 기기가 라이트여도 상태바 글자는 밝게.
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
        ) {
            notiPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        watchPip()
        // 자동 회전 대신 설정한 방향으로 고정(플레이어·만화 뷰어의 회전 버튼은 그 화면 동안만 덮어쓴다).
        // 첫 화면이 그려지기 전에 걸어야 켜자마자 한 번 도는 일이 없다. 설정 파일 하나라 금방 읽힌다.
        kotlinx.coroutines.runBlocking {
            kotlinx.coroutines.withTimeoutOrNull(300) { Container.prefs.orientation.first() }
        }?.let { com.pengnini.app.ui.common.AppOrientation.setBase(it) }
        requestedOrientation = kotlinx.coroutines.runBlocking { com.pengnini.app.ui.common.AppOrientation.requested.first() }
        lifecycleScope.launch { Container.prefs.orientation.collect { com.pengnini.app.ui.common.AppOrientation.setBase(it) } }
        lifecycleScope.launch {
            com.pengnini.app.ui.common.AppOrientation.requested.collect {
                wantedOrientation = it
                // 작은 창 안에서는 방향을 바꾸지 않는다(돌아올 때 화면이 한 번 더 도는 것을 막는다).
                if (!isInPictureInPictureMode) requestedOrientation = it
            }
        }
        // 시스템이 정리한 앱을 되살리면 보던 화면이 바로 복원되어 시작 화면의 잠금 확인을 건너뛴다.
        val restored = savedInstanceState != null
        setContent {
            PengniniTheme {
                if (restored && !AppLock.passed) RestoredLockGate() else PengniniApp()
            }
        }
    }

    @Volatile private var pipAuto = true
    private var wantedOrientation: Int? = null
    /** 미니 플레이어에서 작은 창으로 들어갔으면 그때의 모습. 돌아오면 다시 미니로. */
    private var pipFrom: Presentation? = null
    private var pipReceiver: BroadcastReceiver? = null

    /** 재생 상태가 바뀔 때마다 작은 창 설정(비율·버튼·홈 이동 시 자동 진입)을 맞춘다. */
    private fun watchPip() {
        if (!Pip.supported(this)) return
        val c = Container.playback
        lifecycleScope.launch {
            combine(c.presentation, c.current, c.playIntent, Container.prefs.pipAuto, Pip.miniRect.debounce(200)) { _, _, _, auto, _ -> auto }
                .collect { auto ->
                    pipAuto = auto
                    Pip.update(this@MainActivity, autoEnter = auto && Pip.eligible())
                }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // 12 미만은 자동 진입 설정이 없어 홈으로 나가는 순간 직접 들어간다.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && pipAuto && Pip.eligible()) Pip.enter(this)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        Pip.active.value = isInPictureInPictureMode
        val c = Container.playback
        if (isInPictureInPictureMode) {
            // 미니 플레이어로 보던 중이면 작은 창 안은 영상만 꽉 차게 전체 플레이어로 바꾼다.
            val now = c.presentation.value
            if (now == Presentation.MINI || now == Presentation.DOCKED) {
                pipFrom = now
                c.expand()
            }
            if (pipReceiver == null) pipReceiver = Pip.receiver().also { Pip.register(this, it) }
        } else {
            pipReceiver?.let { runCatching { unregisterReceiver(it) } }
            pipReceiver = null
            // 미니에서 들어왔으면 앱으로 돌아올 때도 미니로 되돌린다.
            pipFrom?.let { from ->
                if (c.presentation.value == Presentation.FULL) if (from == Presentation.DOCKED) c.dock() else c.minimize()
            }
            pipFrom = null
            wantedOrientation?.let { requestedOrientation = it }
            // 버튼으로 들어갈 때 자동 진입을 끈 설정으로 덮어썼으니, 나오면 원래대로 되돌린다.
            Pip.update(this, autoEnter = pipAuto && Pip.eligible())
        }
    }

    override fun onStart() {
        super.onStart()
        Container.playback.onAppForeground(this)
    }

    override fun onStop() {
        super.onStop()
        // 설정 변경(회전 등)으로 잠깐 멈추는 경우는 제외 — configChanges로 재생성되지 않지만 안전하게.
        if (!isChangingConfigurations) Container.playback.onAppBackground(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        pipReceiver?.let { runCatching { unregisterReceiver(it) } }
        pipReceiver = null
        // 앱을 완전히 닫으면(최근 앱에서 밀기 등) 재생과 기기도 함께 멈춘다.
        if (isFinishing) Container.playback.close()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) {
            val h = KeyBus.handler
            // 만화 위에 전체 화면 플레이어가 떠 있으면 볼륨 키는 원래대로 볼륨에 쓴다.
            if (h != null && Container.playback.presentation.value != Presentation.FULL) {
                // 누름에서만 넘기고, 뗌은 삼켜 시스템 볼륨 UI가 뜨지 않게 한다.
                return if (event.action == KeyEvent.ACTION_DOWN) h(code) else true
            }
        }
        return super.dispatchKeyEvent(event)
    }
}
