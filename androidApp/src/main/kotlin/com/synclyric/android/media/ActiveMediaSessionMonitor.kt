package com.synclyric.android.media

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState as AndroidPlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.util.Log
import com.synclyric.protocol.PlayStatus
import com.synclyric.protocol.PlaybackState
import com.synclyric.protocol.RemoteCommand
import com.synclyric.protocol.TrackMetadata

/**
 * Actively monitors active Android MediaSessions independently of whether the OS
 * has kept NotificationListenerService continuously bound (e.g. after APK overwrite-install
 * or aggressive OEM background throttling).
 */
object ActiveMediaSessionMonitor {

    private const val TAG = "SyncLyricMedia"

    private val lock = Any()
    private val publishLock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var appContext: Context? = null
    private var sessionManager: MediaSessionManager? = null
    private var activeController: MediaController? = null
    private var controllerGeneration: Long = 0L
    private var isRegistered: Boolean = false
    private var lastLoggedSummary: String = ""

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        bindBestController(controllers.orEmpty())
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            val (ctrl, gen) = synchronized(lock) { activeController to controllerGeneration }
            publishSnapshot(ctrl, gen)
        }

        override fun onPlaybackStateChanged(state: AndroidPlaybackState?) {
            val (ctrl, gen) = synchronized(lock) { activeController to controllerGeneration }
            publishSnapshot(ctrl, gen)
        }

        override fun onSessionDestroyed() {
            appContext?.let { refreshActiveSessions(it) }
        }
    }

    fun isNotificationAccessGranted(context: Context): Boolean {
        val flat = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()
        return flat.contains(context.packageName)
    }

    fun ensureStarted(context: Context, forceRefresh: Boolean = true): Boolean {
        val appCtx = context.applicationContext
        val component = ComponentName(appCtx, MediaNotificationListenerService::class.java)

        if (!isNotificationAccessGranted(appCtx)) {
            return false
        }

        if (!MediaBridgeRepository.listenerBound.value) {
            runCatching { NotificationListenerService.requestRebind(component) }
                .onFailure { Log.w(TAG, "requestRebind failed: ${it.message}") }
        }

        MediaBridgeRepository.registerCommandExecutor { cmd ->
            handleRemoteCommand(appCtx, cmd)
        }

        val justRegistered = synchronized(lock) {
            appContext = appCtx
            if (sessionManager == null) {
                sessionManager = appCtx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            }
            val mgr = sessionManager ?: return false
            if (!isRegistered) {
                runCatching {
                    mgr.addOnActiveSessionsChangedListener(sessionsListener, component, mainHandler)
                    isRegistered = true
                    true
                }.onFailure { err ->
                    Log.w(TAG, "addOnActiveSessionsChangedListener failed: ${err.message}")
                }.getOrDefault(false)
            } else {
                false
            }
        }

        if (justRegistered) {
            MediaBridgeRepository.appendLog("主动媒体会话监听已就绪")
            Log.i(TAG, "Active MediaSession listener registered")
        }

        if (forceRefresh) {
            refreshActiveSessions(appCtx)
        }
        return synchronized(lock) { isRegistered }
    }

    private fun refreshActiveSessions(context: Context) {
        val component = ComponentName(context, MediaNotificationListenerService::class.java)
        val mgr = synchronized(lock) {
            if (sessionManager == null) {
                sessionManager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            }
            sessionManager
        } ?: return

        val controllers = runCatching {
            mgr.getActiveSessions(component)
        }.onFailure { err ->
            Log.w(TAG, "getActiveSessions failed: ${err.message}")
        }.getOrNull().orEmpty()

        bindBestController(controllers)
    }

    private fun bindBestController(controllers: List<MediaController>) {
        val chosen = controllers.firstOrNull { isPlayingState(it.playbackState) && hasTrackTitle(it.metadata) }
            ?: controllers.firstOrNull { hasTrackTitle(it.metadata) }
            ?: controllers.firstOrNull { isPlayingState(it.playbackState) }
            ?: controllers.firstOrNull()

        val (boundController, boundGen) = synchronized(lock) {
            if (chosen?.sessionToken != activeController?.sessionToken) {
                activeController?.let { prev ->
                    runCatching { prev.unregisterCallback(controllerCallback) }
                }
                activeController = chosen
                controllerGeneration++
                chosen?.registerCallback(controllerCallback, mainHandler)
            }
            activeController to controllerGeneration
        }

        publishSnapshot(boundController, boundGen)
    }

    private fun publishSnapshot(controller: MediaController?, expectedGen: Long) {
        synchronized(publishLock) {
            val stillCurrent = synchronized(lock) {
                controllerGeneration == expectedGen &&
                    activeController?.sessionToken == controller?.sessionToken
            }
            if (!stillCurrent) return

            if (controller == null) {
                synchronized(lock) { lastLoggedSummary = "" }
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

            val finalStillCurrent = synchronized(lock) {
                controllerGeneration == expectedGen &&
                    activeController?.sessionToken == controller.sessionToken
            }
            if (!finalStillCurrent) return

            if (track != null) {
                val summary = "${track.title}|${track.artist}|${state?.status}|${track.sourcePackage}"
                val changed = synchronized(lock) {
                    if (summary != lastLoggedSummary) {
                        lastLoggedSummary = summary
                        true
                    } else {
                        false
                    }
                }
                if (changed) {
                    Log.i(TAG, "Captured media: ${track.title} - ${track.artist} [${state?.status}] (${track.sourcePackage})")
                }
            }

            MediaBridgeRepository.updateMedia(track, state)
        }
    }

    private fun handleRemoteCommand(context: Context, command: RemoteCommand) {
        when (command) {
            RemoteCommand.VOLUME_UP -> {
                val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                return
            }
            RemoteCommand.VOLUME_DOWN -> {
                val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                return
            }
            else -> Unit
        }

        var controller = synchronized(lock) { activeController }
        if (controller == null) {
            refreshActiveSessions(context)
            controller = synchronized(lock) { activeController }
        }
        val ctrl = controller ?: return
        val controls = ctrl.transportControls
        when (command) {
            RemoteCommand.PLAY -> controls.play()
            RemoteCommand.PAUSE -> controls.pause()
            RemoteCommand.TOGGLE_PLAY_PAUSE -> {
                if (isPlayingState(ctrl.playbackState)) controls.pause() else controls.play()
            }
            RemoteCommand.NEXT -> controls.skipToNext()
            RemoteCommand.PREVIOUS -> controls.skipToPrevious()
            RemoteCommand.VOLUME_UP, RemoteCommand.VOLUME_DOWN -> Unit
        }
    }

    private fun hasTrackTitle(metadata: MediaMetadata?): Boolean =
        !metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank()

    private fun isPlayingState(state: AndroidPlaybackState?): Boolean =
        state?.state == AndroidPlaybackState.STATE_PLAYING
}
