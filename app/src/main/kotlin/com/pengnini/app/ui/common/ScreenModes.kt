package com.pengnini.app.ui.common

import android.view.View
import android.view.Window
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * 몰입 모드(시스템 바 숨김)와 화면 켜짐 유지를 여러 화면이 겹쳐 쓸 때를 위한 참조 카운트.
 * 만화 뷰어 위에 전체 화면 플레이어를 열었다 닫아도 뷰어의 상태가 풀리지 않게,
 * 마지막 사용자가 내려놓을 때만 원래대로 돌린다.
 */
object ScreenModes {
    private var immersive = 0
    private var keepOn = 0

    fun enterImmersive(window: Window, view: View) {
        if (immersive++ == 0) {
            val c = WindowCompat.getInsetsController(window, view)
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    fun exitImmersive(window: Window, view: View) {
        if (immersive > 0 && --immersive == 0) {
            WindowCompat.getInsetsController(window, view).show(WindowInsetsCompat.Type.systemBars())
        }
    }

    fun keepScreenOn(view: View) {
        if (keepOn++ == 0) view.keepScreenOn = true
    }

    fun releaseScreenOn(view: View) {
        if (keepOn > 0 && --keepOn == 0) view.keepScreenOn = false
    }
}
