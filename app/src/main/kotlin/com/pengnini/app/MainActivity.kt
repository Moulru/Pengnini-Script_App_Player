package com.pengnini.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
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
        // 시스템이 정리한 앱을 되살리면 보던 화면이 바로 복원되어 시작 화면의 잠금 확인을 건너뛴다.
        val restored = savedInstanceState != null
        setContent {
            PengniniTheme {
                if (restored && !AppLock.passed) RestoredLockGate() else PengniniApp()
            }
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
