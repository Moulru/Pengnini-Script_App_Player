package com.pengnini.app.ui.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.pengnini.app.R

/**
 * 매우 가벼운 Foreground Service.
 * 백그라운드 재생 토글이 ON일 때 PlayerScreen이 start, 화면 종료 시 stop.
 * 메모리 회수 방지용 알림 1개만 유지. 알림 컨트롤(재생/정지 버튼)은 안 만듦.
 */
class PlaybackService : Service() {

    override fun attachBaseContext(base: Context) = super.attachBaseContext(com.pengnini.app.withAppLocale(base))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.settings_playback_background),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    setShowBadge(false)
                    description = getString(R.string.player_bg_channel_desc)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val title = intent?.getStringExtra(EXTRA_TITLE).orEmpty()
        // 알림을 누르면 앱으로 돌아온다(재생 중인 화면 그대로).
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            android.app.PendingIntent.getActivity(
                this, 0, it, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
        val noti: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Pengnini")
            .setContentText(title.ifBlank { getString(R.string.player_bg_playing) })
            .setContentIntent(open)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        // 시작 요청을 받았으면 정지 요청이라도 먼저 startForeground를 불러야 시스템이 앱을 죽이지 않는다.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTI_ID, noti, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTI_ID, noti)
        }
        if (intent?.action == ACTION_STOP) {
            stopForegroundCompat()
            stopSelf(startId) // 그사이 들어온 시작 요청이 있으면 내려가지 않는다
        } else {
            running = true
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    companion object {
        private const val CHANNEL_ID = "pengnini_playback"
        private const val NOTI_ID = 1

        private const val EXTRA_TITLE = "title"
        private const val ACTION_STOP = "stop"

        /** 서비스가 떠 있는지. 떠 있을 때만 정지 요청을 보낸다(안 떠 있는데 시작 요청을 보내면 그게 새 시작이 된다). */
        @Volatile var running = false
            private set

        fun start(ctx: Context, title: String = "") {
            val intent = Intent(ctx, PlaybackService::class.java).putExtra(EXTRA_TITLE, title)
            // Android 12+는 백그라운드에서의 foreground service 시작을 차단할 수 있음
            // (ForegroundServiceStartNotAllowedException) → 크래시 대신 무시.
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ctx.startForegroundService(intent)
                } else {
                    ctx.startService(intent)
                }
            }.onSuccess { running = true } // 바로 이어지는 정지 요청을 놓치지 않게
        }

        /**
         * stopService로 바로 끊지 않고 정지 요청을 보낸다. 시작 요청 직후 서비스가 startForeground를 부르기 전에
         * 끊기면 Android 9+가 앱을 강제 종료하기 때문이다(서비스가 startForeground 후 스스로 내려간다).
         */
        fun stop(ctx: Context) {
            if (!running) return
            runCatching {
                val i = Intent(ctx, PlaybackService::class.java).setAction(ACTION_STOP)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i) else ctx.startService(i)
            }.onSuccess { running = false }
        }
    }
}
