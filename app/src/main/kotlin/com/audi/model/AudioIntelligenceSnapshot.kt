package com.audi.model

/**
 * Combined snapshot of captured audio intelligence state.
 */
data class AudioIntelligenceSnapshot(
  val activeTrack: AudioTrackInfo? = null,
  val activeOutputDevice: OutputDeviceInfo? = null,
  val availableOutputDevices: List<OutputDeviceInfo> = emptyList(),
  val audioQuality: AudioQuality = AudioQuality(),
  val isPlaybackActive: Boolean = false,
  val hasNotificationListenerAccess: Boolean = false,
  val hasBluetoothConnectPermission: Boolean = false,
  val needsUsbPermission: Boolean = false,
)
