package com.pengnini.app.ui.player

import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import com.pengnini.app.Container
import com.pengnini.app.R
import com.pengnini.app.playback.Presentation

/**
 * 작은 창(PiP) 재생. 영상이 재생 중일 때(전체 화면이든 미니 플레이어든) 들어가고,
 * 창 안에는 재생/멈춤과 10초 앞뒤 버튼만 둔다. 재생·동기화는 원래대로 계속된다.
 */
object Pip {
    /** 지금 작은 창 안인지. 플레이어 화면이 조작 막대를 숨기는 데 쓴다. */
    val active = mutableStateOf(false)

    /** 미니 플레이어 영상 칸의 창 안 위치. 홈으로 나갈 때 그 자리에서 작은 창으로 커지게 한다. */
    val miniRect = kotlinx.coroutines.flow.MutableStateFlow<android.graphics.Rect?>(null)

    private const val ACTION = "com.pengnini.app.PIP_ACTION"
    private const val EXTRA = "what"
    private const val PLAY = 1
    private const val BACK = 2
    private const val FORWARD = 3
    private const val STEP_MS = 10_000L

    fun supported(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    /** 지금 작은 창으로 보낼 만한 상태인지: 플레이어가 떠 있고(전체·미니) + 화면 있는 영상 + 재생 중. */
    fun eligible(): Boolean {
        val c = Container.playback
        return c.presentation.value != Presentation.NONE &&
            c.current.value?.hasPicture == true &&
            c.playIntent.value
    }

    fun enter(activity: Activity): Boolean {
        if (!supported(activity)) return false
        return runCatching { activity.enterPictureInPictureMode(params(activity, autoEnter = false)) }.getOrDefault(false)
    }

    /** 창 비율·버튼을 지금 상태에 맞춘다. 12 이상에서는 [autoEnter]로 홈 이동 시 자연스럽게 들어간다. */
    fun update(activity: Activity, autoEnter: Boolean) {
        if (!supported(activity)) return
        runCatching { activity.setPictureInPictureParams(params(activity, autoEnter)) }
    }

    private fun params(activity: Activity, autoEnter: Boolean): PictureInPictureParams {
        val b = PictureInPictureParams.Builder()
            .setAspectRatio(ratio())
            .setActions(actions(activity))
        // 미니 플레이어에서 나갈 때는 미니 카드의 영상 칸에서 작은 창으로 자연스럽게 커진다.
        val rect = miniRect.value
        if (Container.playback.presentation.value != Presentation.FULL && rect != null && !rect.isEmpty) b.setSourceRectHint(rect)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            b.setAutoEnterEnabled(autoEnter)
            b.setSeamlessResizeEnabled(true)
        }
        return b.build()
    }

    /** 영상 비율. 시스템이 받는 범위(약 1:2.39 ~ 2.39:1)로 자른다. */
    private fun ratio(): Rational {
        val c = Container.playback
        val size = c.player.value?.videoSize
        var w = size?.width ?: 0
        var h = size?.height ?: 0
        if (w <= 0 || h <= 0) {
            w = c.current.value?.width ?: 0
            h = c.current.value?.height ?: 0
        }
        if (w <= 0 || h <= 0) return Rational(16, 9)
        val r = w.toFloat() / h
        return when {
            r > 2.39f -> Rational(239, 100)
            r < 1 / 2.39f -> Rational(100, 239)
            else -> Rational(w, h)
        }
    }

    private fun actions(context: Context): List<RemoteAction> {
        val playing = Container.playback.playIntent.value
        fun action(what: Int, icon: Int, title: Int) = RemoteAction(
            Icon.createWithResource("android", icon),
            context.getString(title),
            context.getString(title),
            PendingIntent.getBroadcast(
                context,
                what,
                Intent(ACTION).setPackage(context.packageName).putExtra(EXTRA, what),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        return listOf(
            action(BACK, android.R.drawable.ic_media_rew, R.string.pip_back),
            if (playing) action(PLAY, android.R.drawable.ic_media_pause, R.string.pip_pause)
            else action(PLAY, android.R.drawable.ic_media_play, R.string.pip_play),
            action(FORWARD, android.R.drawable.ic_media_ff, R.string.pip_forward),
        )
    }

    /** 작은 창 버튼을 받는 수신기. 작은 창에 있는 동안만 등록한다. */
    fun receiver(): BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val c = Container.playback
            when (intent.getIntExtra(EXTRA, 0)) {
                PLAY -> c.togglePlay()
                BACK -> c.seekBy(-STEP_MS)
                FORWARD -> c.seekBy(STEP_MS)
            }
        }
    }

    fun register(context: Context, r: BroadcastReceiver) {
        ContextCompat.registerReceiver(context, r, IntentFilter(ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
    }
}
