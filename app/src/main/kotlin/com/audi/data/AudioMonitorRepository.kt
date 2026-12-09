package com.audi.data

import android.content.Context
import com.audi.audio.AudioDeviceMonitor
import com.audi.audio.AudioQualityCalculator
import com.audi.audio.MediaSessionTracker
import com.audi.model.AudioIntelligenceSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * Repository exposing live captured audio track, output device, and quality details
 * without local persistence.
 */
interface AudioMonitorRepository {
  val snapshot: Flow<AudioIntelligenceSnapshot>

  fun start()

  fun stop()

  fun refresh()
}

class DefaultAudioMonitorRepository(context: Context) : AudioMonitorRepository {

  private val mediaSessionTracker = MediaSessionTracker(context)
  private val audioDeviceMonitor = AudioDeviceMonitor(context)

  override val snapshot: Flow<AudioIntelligenceSnapshot> = combine(
    mediaSessionTracker.activeTrack,
    audioDeviceMonitor.activeOutputDevice,
    audioDeviceMonitor.outputDevices,
    audioDeviceMonitor.isPlaybackActive,
    mediaSessionTracker.hasNotificationAccess,
    audioDeviceMonitor.hasBluetoothPermission,
  ) { values ->
    @Suppress("UNCHECKED_CAST")
    val track = values[0] as com.audi.model.AudioTrackInfo?
    val activeDevice = values[1] as com.audi.model.OutputDeviceInfo?
    @Suppress("UNCHECKED_CAST")
    val devices = values[2] as List<com.audi.model.OutputDeviceInfo>
    val isPlaying = values[3] as Boolean
    val hasNotifAccess = values[4] as Boolean
    val hasBtPermission = values[5] as Boolean

    AudioIntelligenceSnapshot(
      activeTrack = track,
      activeOutputDevice = activeDevice,
      availableOutputDevices = devices,
      audioQuality = AudioQualityCalculator.calculate(activeDevice, track),
      isPlaybackActive = isPlaying,
      hasNotificationListenerAccess = hasNotifAccess,
      hasBluetoothConnectPermission = hasBtPermission,
    )
  }

  override fun start() {
    mediaSessionTracker.start()
    audioDeviceMonitor.start()
  }

  override fun stop() {
    mediaSessionTracker.stop()
    audioDeviceMonitor.stop()
  }

  override fun refresh() {
    mediaSessionTracker.refresh()
    audioDeviceMonitor.refresh()
  }
}
