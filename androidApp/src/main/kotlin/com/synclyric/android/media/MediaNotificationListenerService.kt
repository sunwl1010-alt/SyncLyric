package com.synclyric.android.media

import android.content.ComponentName
import android.service.notification.NotificationListenerService

/**
 * Anchors notification-listener permission so Android / OEM ROMs grant access to active
 * MediaSessions, while delegating actual session tracking to [ActiveMediaSessionMonitor].
 */
class MediaNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        MediaBridgeRepository.setListenerBound(true)
        MediaBridgeRepository.appendLog("媒体通知监听服务已连接")
        ActiveMediaSessionMonitor.ensureStarted(applicationContext, forceRefresh = true)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        MediaBridgeRepository.setListenerBound(false)
        // Keep ActiveMediaSessionMonitor running so MIUI/HyperOS listener unbinds do not interrupt playback capture.
        runCatching {
            requestRebind(ComponentName(this, MediaNotificationListenerService::class.java))
        }
    }
}
