package com.audi.audio

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import com.audi.model.AudioSourceType
import com.audi.model.AudioTrackInfo
import com.audi.model.TrackPlaybackState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class PlaybackAction {
  PLAY_PAUSE,
  NEXT,
  PREVIOUS,
}

data class SongRequestResult(
  val dispatched: Boolean,
  val message: String,
)

/**
 * Observes active [MediaController] sessions via [MediaSessionManager], emits the current
 * [AudioTrackInfo], and provides transport controls and song-search playback requests.
 */
class MediaSessionTracker(context: Context) {

  private val appContext = context.applicationContext
  private val mediaSessionManager =
    appContext.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
  private val mainHandler = Handler(Looper.getMainLooper())
  private val listenerComponent = AudioNotificationListenerService.componentName(appContext)

  private val _activeTrack = MutableStateFlow<AudioTrackInfo?>(null)
  val activeTrack: StateFlow<AudioTrackInfo?> = _activeTrack.asStateFlow()

  private val _hasNotificationAccess = MutableStateFlow(false)
  val hasNotificationAccess: StateFlow<Boolean> = _hasNotificationAccess.asStateFlow()

  private var activeController: MediaController? = null
  private var cachedControllers: List<MediaController> = emptyList()
  private var isStarted = false

  private val controllerCallback = object : MediaController.Callback() {
    override fun onMetadataChanged(metadata: MediaMetadata?) {
      updateFromController(activeController)
    }

    override fun onPlaybackStateChanged(state: PlaybackState?) {
      updateFromController(activeController)
    }

    override fun onSessionDestroyed() {
      refresh()
    }
  }

  private val sessionsChangedListener =
    MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
      handleControllersChanged(controllers.orEmpty())
    }

  fun start() {
    if (isStarted) {
      refresh()
      return
    }
    isStarted = true
    refresh()
  }

  fun stop() {
    if (!isStarted) return
    isStarted = false
    runCatching {
      mediaSessionManager.removeOnActiveSessionsChangedListener(sessionsChangedListener)
    }
    cachedControllers = emptyList()
    detachActiveController()
  }

  fun refresh() {
    val enabled = AudioNotificationListenerService.isEnabled(appContext)
    _hasNotificationAccess.value = enabled

    if (!enabled) {
      cachedControllers = emptyList()
      detachActiveController()
      _activeTrack.value = null
      return
    }

    runCatching {
      mediaSessionManager.removeOnActiveSessionsChangedListener(sessionsChangedListener)
      mediaSessionManager.addOnActiveSessionsChangedListener(
        sessionsChangedListener,
        listenerComponent,
        mainHandler,
      )
      val controllers = mediaSessionManager.getActiveSessions(listenerComponent)
      handleControllersChanged(controllers)
    }.onFailure {
      cachedControllers = emptyList()
      detachActiveController()
      _activeTrack.value = null
    }
  }

  fun performPlaybackAction(action: PlaybackAction): Boolean {
    val controller = activeController ?: return false
    val controls = controller.transportControls
    return runCatching {
      when (action) {
        PlaybackAction.PLAY_PAUSE -> {
          val state = controller.playbackState?.state
          if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) {
            controls.pause()
          } else {
            controls.play()
          }
        }
        PlaybackAction.NEXT -> controls.skipToNext()
        PlaybackAction.PREVIOUS -> controls.skipToPrevious()
      }
      true
    }.getOrDefault(false)
  }

  /**
   * Sends a song playback request to Amazon Music (or the active media session) via
   * [MediaController.TransportControls.playFromSearch] or [MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH].
   */
  fun requestPlaySong(
    query: String,
    useIntent: Boolean = false,
    targetPackage: String = AMAZON_MUSIC_PACKAGE,
  ): SongRequestResult {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) {
      return SongRequestResult(dispatched = false, message = "Enter a song or artist name first.")
    }

    if (!useIntent) {
      val targetController = cachedControllers.firstOrNull { it.packageName == targetPackage }
        ?: activeController
      if (targetController != null) {
        val extras = Bundle().apply {
          putString(SearchManager.QUERY, trimmed)
          putString(MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.Audio.Media.ENTRY_CONTENT_TYPE)
          putString(MediaStore.EXTRA_MEDIA_TITLE, trimmed)
        }
        val sent = runCatching {
          targetController.transportControls.playFromSearch(trimmed, extras)
          true
        }.getOrDefault(false)
        if (sent) {
          val appLabel = resolveAppName(targetController.packageName)
          return SongRequestResult(
            dispatched = true,
            message = "Sent playFromSearch(\"$trimmed\") to $appLabel session.",
          )
        }
      }
      return SongRequestResult(
        dispatched = false,
        message = "No active $targetPackage session found. Try \"Open & Search\" instead.",
      )
    }

    val intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
      setPackage(targetPackage)
      putExtra(SearchManager.QUERY, trimmed)
      putExtra(MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.Audio.Media.ENTRY_CONTENT_TYPE)
      putExtra(MediaStore.EXTRA_MEDIA_TITLE, trimmed)
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return runCatching {
      appContext.startActivity(intent)
      SongRequestResult(
        dispatched = true,
        message = "Launched Amazon Music with MEDIA_PLAY_FROM_SEARCH(\"$trimmed\").",
      )
    }.getOrElse { error ->
      SongRequestResult(
        dispatched = false,
        message = "Failed to launch Amazon Music intent: ${error.localizedMessage ?: "Not installed"}",
      )
    }
  }

  private fun handleControllersChanged(controllers: List<MediaController>) {
    cachedControllers = controllers
    val preferred = selectPrimaryController(controllers)
    if (preferred?.sessionToken != activeController?.sessionToken) {
      detachActiveController()
      activeController = preferred
      activeController?.registerCallback(controllerCallback, mainHandler)
    }
    updateFromController(activeController)
  }

  private fun detachActiveController() {
    activeController?.let { controller ->
      runCatching { controller.unregisterCallback(controllerCallback) }
    }
    activeController = null
  }

  private fun selectPrimaryController(controllers: List<MediaController>): MediaController? {
    if (controllers.isEmpty()) return null
    return controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
      ?: controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_BUFFERING }
      ?: controllers.firstOrNull { it.metadata != null }
      ?: controllers.firstOrNull()
  }

  private fun updateFromController(controller: MediaController?) {
    if (controller == null) {
      _activeTrack.value = null
      return
    }
    val metadata = controller.metadata ?: run {
      _activeTrack.value = null
      return
    }
    val playbackState = controller.playbackState

    val title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE)
      ?.takeIf { it.isNotBlank() }
      ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
      ?.takeIf { it.isNotBlank() }

    if (title == null) {
      _activeTrack.value = null
      return
    }

    val artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
      ?.takeIf { it.isNotBlank() }
      ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
      ?.takeIf { it.isNotBlank() }
      ?: "Unknown Artist"

    val album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)
      ?.takeIf { it.isNotBlank() }

    val durationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
    val positionMs = playbackState?.position?.coerceAtLeast(0L) ?: 0L
    val packageName = controller.packageName

    _activeTrack.value = AudioTrackInfo(
      title = title,
      artist = artist,
      album = album,
      sourcePackage = packageName,
      sourceAppName = resolveAppName(packageName),
      sourceType = classifySourceType(packageName),
      playbackState = mapPlaybackState(playbackState?.state),
      durationMs = durationMs,
      positionMs = positionMs,
      trackBitrateKbps = null, // External MediaMetadata does not expose stream bitrate
    )
  }

  private fun resolveAppName(packageName: String): String {
    return runCatching {
      val pm = appContext.packageManager
      val appInfo = pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
      pm.getApplicationLabel(appInfo).toString()
    }.getOrElse {
      runCatching {
        @Suppress("DEPRECATION")
        val appInfo = appContext.packageManager.getApplicationInfo(packageName, 0)
        appContext.packageManager.getApplicationLabel(appInfo).toString()
      }.getOrDefault(packageName)
    }
  }

  private fun mapPlaybackState(state: Int?): TrackPlaybackState = when (state) {
    PlaybackState.STATE_PLAYING -> TrackPlaybackState.PLAYING
    PlaybackState.STATE_PAUSED -> TrackPlaybackState.PAUSED
    PlaybackState.STATE_BUFFERING,
    PlaybackState.STATE_CONNECTING -> TrackPlaybackState.BUFFERING
    PlaybackState.STATE_STOPPED,
    PlaybackState.STATE_NONE -> TrackPlaybackState.STOPPED
    else -> TrackPlaybackState.UNKNOWN
  }

  private fun classifySourceType(packageName: String): AudioSourceType = when (packageName) {
    in STREAMING_PACKAGES -> AudioSourceType.STREAMING
    in LOCAL_PLAYER_PACKAGES -> AudioSourceType.LOCAL
    else -> AudioSourceType.UNKNOWN
  }

  companion object {
    const val AMAZON_MUSIC_PACKAGE = "com.amazon.mp3"

    private val STREAMING_PACKAGES = setOf(
      "com.spotify.music",
      "com.google.android.apps.youtube.music",
      "com.google.android.youtube",
      "com.apple.android.music",
      AMAZON_MUSIC_PACKAGE,
      "com.aspiro.tidal",
      "deezer.android.app",
      "com.soundcloud.android",
      "com.pandora.android",
      "com.qobuz.music",
      "com.jio.media.jiobeats",
      "com.gaana",
      "com.bsbportal.music",
    )

    private val LOCAL_PLAYER_PACKAGES = setOf(
      "com.google.android.music",
      "com.sec.android.app.music",
      "com.miui.player",
      "org.videolan.vlc",
      "com.maxmpz.audioplayer",
      "com.foobar2000.foobar2000",
      "com.neutroncode.mp",
      "com.hiby.music",
      "com.fiio.music",
      "in.krosbits.musicolet",
      "com.piyushgarg.musicplayer",
    )
  }
}
