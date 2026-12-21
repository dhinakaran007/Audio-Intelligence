package com.audi.data

import android.content.Context
import com.audi.audio.AudioDeviceMonitor
import com.audi.audio.AudioQualityCalculator
import com.audi.audio.MediaSessionTracker
import com.audi.audio.PlaybackAction
import com.audi.audio.SongRequestResult
import com.audi.model.AudioIntelligenceSnapshot
import com.audi.model.RecommendationState
import com.audi.model.TrackRecommendation
import com.audi.recommendation.RecommendationCoordinator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * Repository exposing live captured audio track, output device, quality details,
 * and YouTube-Music-style track recommendations backed by local SQLite history.
 */
interface AudioMonitorRepository {
  val snapshot: Flow<AudioIntelligenceSnapshot>
  val recommendationState: Flow<RecommendationState>

  fun start()

  fun stop()

  fun refresh()

  fun requestUsbPermission()

  fun performPlaybackAction(action: PlaybackAction): Boolean

  fun requestPlaySong(query: String, useIntent: Boolean = false): SongRequestResult

  fun playRecommendation(recommendation: TrackRecommendation)

  fun dismissRecommendation(recommendation: TrackRecommendation)

  fun setAutoDjEnabled(enabled: Boolean)

  fun refreshDiscovery()

  fun clearTasteHistory()
}

class DefaultAudioMonitorRepository(context: Context) : AudioMonitorRepository {

  private val mediaSessionTracker = MediaSessionTracker(context)
  private val audioDeviceMonitor = AudioDeviceMonitor(context)
  private val recommendationCoordinator = RecommendationCoordinator(context, mediaSessionTracker)

  override val snapshot: Flow<AudioIntelligenceSnapshot> = combine(
    mediaSessionTracker.activeTrack,
    audioDeviceMonitor.activeOutputDevice,
    audioDeviceMonitor.outputDevices,
    audioDeviceMonitor.isPlaybackActive,
    mediaSessionTracker.hasNotificationAccess,
    audioDeviceMonitor.hasBluetoothPermission,
    audioDeviceMonitor.needsUsbPermission,
  ) { values ->
    @Suppress("UNCHECKED_CAST")
    val track = values[0] as com.audi.model.AudioTrackInfo?
    val activeDevice = values[1] as com.audi.model.OutputDeviceInfo?
    @Suppress("UNCHECKED_CAST")
    val devices = values[2] as List<com.audi.model.OutputDeviceInfo>
    val isPlaying = values[3] as Boolean
    val hasNotifAccess = values[4] as Boolean
    val hasBtPermission = values[5] as Boolean
    val needsUsbPermission = values[6] as Boolean

    AudioIntelligenceSnapshot(
      activeTrack = track,
      activeOutputDevice = activeDevice,
      availableOutputDevices = devices,
      audioQuality = AudioQualityCalculator.calculate(activeDevice, track),
      isPlaybackActive = isPlaying,
      hasNotificationListenerAccess = hasNotifAccess,
      hasBluetoothConnectPermission = hasBtPermission,
      needsUsbPermission = needsUsbPermission,
    )
  }

  override val recommendationState: Flow<RecommendationState> = recommendationCoordinator.state

  override fun start() {
    mediaSessionTracker.start()
    audioDeviceMonitor.start()
    recommendationCoordinator.start()
  }

  override fun stop() {
    recommendationCoordinator.stop()
    mediaSessionTracker.stop()
    audioDeviceMonitor.stop()
  }

  override fun refresh() {
    mediaSessionTracker.refresh()
    audioDeviceMonitor.refresh()
  }

  override fun requestUsbPermission() {
    audioDeviceMonitor.requestUsbPermission()
  }

  override fun performPlaybackAction(action: PlaybackAction): Boolean =
    mediaSessionTracker.performPlaybackAction(action)

  override fun requestPlaySong(query: String, useIntent: Boolean): SongRequestResult =
    mediaSessionTracker.requestPlaySong(query = query, useIntent = useIntent)

  override fun playRecommendation(recommendation: TrackRecommendation) {
    recommendationCoordinator.playRecommendation(recommendation)
  }

  override fun dismissRecommendation(recommendation: TrackRecommendation) {
    recommendationCoordinator.dismissRecommendation(recommendation)
  }

  override fun setAutoDjEnabled(enabled: Boolean) {
    recommendationCoordinator.setAutoDjEnabled(enabled)
  }

  override fun refreshDiscovery() {
    recommendationCoordinator.refreshDiscovery()
  }

  override fun clearTasteHistory() {
    recommendationCoordinator.clearHistory()
  }
}
