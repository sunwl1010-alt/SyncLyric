package com.synclyric.android.media

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState as AndroidPlaybackState
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import com.synclyric.protocol.PlayStatus
import com.synclyric.protocol.PlaybackState
import com.synclyric.protocol.RemoteCommand
import com.synclyric.protocol.TrackMetadata

class MediaNotificationListenerService : NotificationListenerService() {

    private var sessionManager: MediaSessionManager? = null
    private var activeController: MediaController? = null

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        bindBestController(controllers.orEmpty())
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            publishSnapshot(activeController)
        }

        override fun onPlaybackStateChanged(state: AndroidPlaybackState?) {
            publishSnapshot(activeController)
        }

        override fun onSessionDestroyed() {
            refreshActiveSessions()
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        MediaBridgeRepository.setListenerBound(true)
        MediaBridgeRepository.registerCommandExecutor { cmd -> handleRemoteCommand(cmd) }
        MediaBridgeRepository.appendLog("媒体通知监听服务已就绪")

        sessionManager = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
        val component = ComponentName(this, MediaNotificationListenerService::class.java)
        runCatching {
            sessionManager?.addOnActiveSessionsChangedListener(sessionsListener, component)
        }
        refreshActiveSessions()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        MediaBridgeRepository.setListenerBound(false)
        MediaBridgeRepository.registerCommandExecutor(null)
        runCatching { sessionManager?.removeOnActiveSessionsChangedListener(sessionsListener) }
        detachCurrentController()
    }

    private fun refreshActiveSessions() {
        val component = ComponentName(this, MediaNotificationListenerService::class.java)
        val controllers = runCatching { sessionManager?.getActiveSessions(component) }.getOrNull().orEmpty()
        bindBestController(controllers)
    }

    private fun bindBestController(controllers: List<MediaController>) {
        val chosen = controllers.firstOrNull { isPlayingState(it.playbackState) && it.metadata != null }
            ?: controllers.firstOrNull { it.metadata != null }
            ?: controllers.firstOrNull()

        if (chosen?.sessionToken == activeController?.sessionToken) {
            publishSnapshot(activeController)
            return
        }

        detachCurrentController()
        activeController = chosen
        chosen?.registerCallback(controllerCallback)
        publishSnapshot(chosen)
    }

    private fun detachCurrentController() {
        activeController?.let { ctrl ->
            runCatching { ctrl.unregisterCallback(controllerCallback) }
        }
        activeController = null
    }

    private fun publishSnapshot(controller: MediaController?) {
        if (controller == null) {
            MediaBridgeRepository.clearMedia()
            return
        }
        val meta = controller.metadata
        val track = if (meta != null) {
            val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty().trim()
            val artist = (meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)).orEmpty().trim()
            val album = meta.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty().trim()
            val duration = meta.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
            if (title.isNotEmpty()) {
                TrackMetadata(
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = duration,
                    sourcePackage = controller.packageName.orEmpty()
                )
            } else {
                null
            }
        } else {
            null
        }

        val state = controller.playbackState?.let { ps ->
            val mappedStatus = when (ps.state) {
                AndroidPlaybackState.STATE_PLAYING -> PlayStatus.PLAYING
                AndroidPlaybackState.STATE_PAUSED,
                AndroidPlaybackState.STATE_BUFFERING -> PlayStatus.PAUSED
                else -> PlayStatus.STOPPED
            }
            val speed = if (ps.playbackSpeed > 0f) ps.playbackSpeed else 1.0f
            val basePos = ps.position.coerceAtLeast(0L)
            val livePos = if (mappedStatus == PlayStatus.PLAYING && ps.lastPositionUpdateTime > 0L) {
                val delta = (SystemClock.elapsedRealtime() - ps.lastPositionUpdateTime).coerceAtLeast(0L)
                basePos + (delta * speed).toLong()
            } else {
                basePos
            }
            PlaybackState(
                status = mappedStatus,
                positionMs = livePos,
                playbackRate = speed,
                capturedAtMonoMs = SystemClock.elapsedRealtime()
            )
        }

        MediaBridgeRepository.updateMedia(track, state)
    }

    private fun handleRemoteCommand(command: RemoteCommand) {
        when (command) {
            RemoteCommand.VOLUME_UP -> {
                val audio = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                return
            }
            RemoteCommand.VOLUME_DOWN -> {
                val audio = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                return
            }
            else -> Unit
        }

        val controller = activeController ?: return
        val controls = controller.transportControls
        when (command) {
            RemoteCommand.PLAY -> controls.play()
            RemoteCommand.PAUSE -> controls.pause()
            RemoteCommand.TOGGLE_PLAY_PAUSE -> {
                if (isPlayingState(controller.playbackState)) controls.pause() else controls.play()
            }
            RemoteCommand.NEXT -> controls.skipToNext()
            RemoteCommand.PREVIOUS -> controls.skipToPrevious()
            RemoteCommand.VOLUME_UP, RemoteCommand.VOLUME_DOWN -> Unit
        }
    }

    private fun isPlayingState(state: AndroidPlaybackState?): Boolean =
        state?.state == AndroidPlaybackState.STATE_PLAYING
}
