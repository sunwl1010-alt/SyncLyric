package com.synclyric.android.service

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
import com.synclyric.android.media.MediaBridgeRepository
import com.synclyric.android.transport.WsClientTransport
import com.synclyric.android.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

class SyncForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var transport: WsClientTransport

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        transport = WsClientTransport(applicationContext, serviceScope)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            transport.stop()
            MediaBridgeRepository.updateSyncStatus(running = false, connected = false, text = "已停止同步")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val host = intent?.getStringExtra(EXTRA_HOST)?.takeIf { it.isNotBlank() } ?: "127.0.0.1"
        val port = intent?.getIntExtra(EXTRA_PORT, 18421) ?: 18421
        val pin = intent?.getStringExtra(EXTRA_PIN).orEmpty()

        val initialNotification = buildNotification("正在连接 $host:$port ...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                initialNotification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, initialNotification)
        }

        MediaBridgeRepository.updateSyncStatus(running = true, connected = false, text = "正在连接 $host:$port ...")
        transport.start(host, port, pin) { connected, statusText ->
            MediaBridgeRepository.updateSyncStatus(running = true, connected = connected, text = statusText)
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            mgr.notify(NOTIFICATION_ID, buildNotification(statusText))
        }
        return START_STICKY
    }

    override fun onDestroy() {
        transport.close()
        serviceScope.cancel()
        MediaBridgeRepository.updateSyncStatus(running = false, connected = false, text = "未连接")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "SyncLyric 同步服务",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "保持与 Windows 电脑的歌词同步连接"
            setShowBadge(false)
        }
        mgr.createNotificationChannel(channel)
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, SyncForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("SyncLyric 同步运行中")
            .setContentText(statusText)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(0, "停止", stopPending)
            .build()
    }

    companion object {
        const val ACTION_START = "com.synclyric.android.action.START"
        const val ACTION_STOP = "com.synclyric.android.action.STOP"
        const val EXTRA_HOST = "extra_host"
        const val EXTRA_PORT = "extra_port"
        const val EXTRA_PIN = "extra_pin"

        private const val CHANNEL_ID = "synclyric_sync"
        private const val NOTIFICATION_ID = 2001
    }
}
