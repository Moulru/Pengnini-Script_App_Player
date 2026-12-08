package com.pengnini.app.ui.common

import android.content.pm.ActivityInfo
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update

/**
 * 화면 방향. 기기 자동 회전은 쓰지 않고, 설정에서 고른 방향([base])으로 고정한다.
 * 플레이어·만화 뷰어는 회전 버튼으로 그 화면 동안만 방향을 바꿀 수 있다([ScreenOrientation]).
 * 여러 화면이 겹치면(만화 위에 플레이어) 가장 나중에 연 화면의 방향을 따른다.
 */
object AppOrientation {
    const val PORTRAIT = "portrait"
    const val LANDSCAPE = "landscape"

    private val base = MutableStateFlow(LANDSCAPE)
    private val overrides = MutableStateFlow<List<Pair<Any, String>>>(emptyList())

    /** 화면별로 마지막에 고른 방향. 앱을 켜 둔 동안만 기억한다(다음 영상도 같은 방향으로). */
    private val remembered = mutableMapOf<String, String>()

    /** Activity에 걸 방향 값. */
    val requested: Flow<Int> = combine(base, overrides) { b, o -> info(o.lastOrNull()?.second ?: b) }.distinctUntilChanged()

    fun setBase(v: String) {
        val norm = if (v == LANDSCAPE) LANDSCAPE else PORTRAIT
        if (base.value != norm) remembered.clear()
        base.value = norm
    }

    internal fun initial(screen: String): String = remembered[screen] ?: base.value

    internal fun put(owner: Any, screen: String, v: String, remember: Boolean) {
        if (remember) remembered[screen] = v
        overrides.update { l ->
            val i = l.indexOfFirst { it.first === owner }
            if (i >= 0) l.toMutableList().also { it[i] = owner to v } else l + (owner to v)
        }
    }

    internal fun remove(owner: Any) = overrides.update { l -> l.filterNot { it.first === owner } }

    /**
     * 세로는 완전히 고정. 가로는 휴대폰을 반대로 쥐어도 화면이 거꾸로 보이지 않게 양쪽 가로만 허용한다
     * (세로로는 절대 바뀌지 않는다).
     */
    private fun info(v: String) =
        if (v == LANDSCAPE) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
}

/** 한 화면의 방향. 보이는 동안만 앱 방향을 덮어쓰고, 닫히면 설정 방향으로 돌아간다. */
@Stable
class ScreenOrientation internal constructor(private val screen: String) {
    var value by mutableStateOf(AppOrientation.initial(screen))
        private set
    val landscape get() = value == AppOrientation.LANDSCAPE

    fun toggle() {
        value = if (landscape) AppOrientation.PORTRAIT else AppOrientation.LANDSCAPE
        AppOrientation.put(this, screen, value, remember = true)
    }

    internal fun attach() = AppOrientation.put(this, screen, value, remember = false)
    internal fun detach() = AppOrientation.remove(this)
}

/** [screen]은 기억용 이름(player, reader). */
@Composable
fun rememberScreenOrientation(screen: String): ScreenOrientation {
    val o = remember(screen) { ScreenOrientation(screen) }
    DisposableEffect(o) {
        o.attach()
        onDispose { o.detach() }
    }
    return o
}

/**
 * 가로로 돌렸을 때 옆으로 오는 내비게이션 바·카메라 구멍(노치) 자리. 이만큼 비켜 두지 않으면
 * 가장자리 버튼이 그 아래에 깔려 보이지 않거나 눌리지 않는다.
 */
val SideSafeInsets: androidx.compose.foundation.layout.WindowInsets
    @Composable get() = androidx.compose.foundation.layout.WindowInsets.displayCutout
        .union(androidx.compose.foundation.layout.WindowInsets.navigationBars)
        .only(androidx.compose.foundation.layout.WindowInsetsSides.Horizontal)
