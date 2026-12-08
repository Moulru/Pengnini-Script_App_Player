package com.pengnini.app.data.forum

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.pengnini.app.R

/** 받는 동안 앱이 정리되지 않게 붙잡아 두고, 진행 상황을 알림으로 보여 준다. */
class DownloadService : Service() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(com.pengnini.app.withAppLocale(base))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        channel(this)
        // 앞으로 띄우는 건 처음 시작(startForegroundService)일 때만. 정지·모두 멈춤 요청마다 띄우면
        // 진행 알림이 '준비 중'으로 잠깐 바뀌었다 돌아오며 깜박였다.
        if (intent?.action == null) {
            val noti = build(this, getString(R.string.dl_preparing), -1, -1, 0, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTI_ID, noti, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTI_ID, noti)
            }
        }
        when (intent?.action) {
            ACTION_STOP -> {
                // 정지 요청이 늦게 도착했는데 그사이 새 받기가 시작됐으면 내려가지 않는다.
                if (!Downloads.active()) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
            ACTION_PAUSE_ALL -> Downloads.pauseAll()
        }
        return START_NOT_STICKY
    }

    /** 안드로이드 15: 데이터 동기화 서비스 시간 한도(하루 6시간)에 닿으면 멈추고 내려간다(안 하면 앱이 종료됨). */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Downloads.pauseAll()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        private const val CHANNEL_ID = "pengnini_downloads"
        private const val NOTI_ID = 7
        private const val DONE_ID = 8
        private const val ACTION_STOP = "stop"
        private const val ACTION_PAUSE_ALL = "pause_all"

        private fun channel(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, ctx.getString(R.string.dl_channel), NotificationManager.IMPORTANCE_LOW)
                        .apply { setShowBadge(false) },
                )
            }
        }

        private fun build(ctx: Context, title: String, done: Long, total: Long, queued: Int, speed: Long): Notification {
            val open = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.let {
                PendingIntent.getActivity(ctx, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            }
            val pause = PendingIntent.getService(
                ctx, 1, Intent(ctx, DownloadService::class.java).setAction(ACTION_PAUSE_ALL),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val pct = if (total > 0 && done >= 0) (done * 100 / total).toInt().coerceIn(0, 100) else -1
            val text = buildString {
                if (pct >= 0) append("$pct%")
                if (done > 0) {
                    if (isNotEmpty()) append(" · ")
                    append(mb(done))
                    if (total > 0) append(" / ").append(mb(total))
                }
                if (speed > 0) {
                    if (isNotEmpty()) append(" · ")
                    append(mb(speed)).append("/s")
                }
                if (queued > 0) {
                    if (isNotEmpty()) append(" · ")
                    append(ctx.getString(R.string.dl_queued_more, queued))
                }
            }
            return NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setProgress(100, pct.coerceAtLeast(0), pct < 0)
                .addAction(0, ctx.getString(R.string.dl_pause_all), pause)
                .build()
        }

        private fun mb(b: Long) = String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0)

        fun start(ctx: Context) {
            runCatching {
                val i = Intent(ctx, DownloadService::class.java)
                ctx.startForegroundService(i)
            }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.startService(Intent(ctx, DownloadService::class.java).setAction(ACTION_STOP)) }
        }

        fun progress(ctx: Context, title: String, done: Long, total: Long, queued: Int, speed: Long = 0) {
            channel(ctx)
            runCatching {
                ctx.getSystemService(NotificationManager::class.java).notify(NOTI_ID, build(ctx, title, done, total, queued, speed))
            }
        }

        /** 줄이 다 비었을 때: 받은 개수·실패 개수를 눌러서 지울 수 있는 알림으로 남긴다. */
        fun finished(ctx: Context, ok: Int, failed: Int) {
            channel(ctx)
            runCatching {
                val c = com.pengnini.app.withAppLocale(ctx)
                val open = c.packageManager.getLaunchIntentForPackage(c.packageName)?.let {
                    PendingIntent.getActivity(c, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                }
                val text = buildString {
                    if (ok > 0) append(c.getString(R.string.dl_finished_ok, ok))
                    if (failed > 0) {
                        if (isNotEmpty()) append(" · ")
                        append(c.getString(R.string.dl_finished_failed, failed))
                    }
                }
                val n = NotificationCompat.Builder(c, CHANNEL_ID)
                    .setSmallIcon(if (failed > 0) android.R.drawable.stat_notify_error else android.R.drawable.stat_sys_download_done)
                    .setContentTitle(c.getString(R.string.dl_finished_title))
                    .setContentText(text)
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .build()
                c.getSystemService(NotificationManager::class.java).notify(DONE_ID, n)
            }
        }
    }
}
