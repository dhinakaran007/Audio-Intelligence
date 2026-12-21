package com.audi.model

/**
 * High-level classification of the audio output device type.
 */
enum class OutputDeviceType(val label: String) {
  SPEAKER("Speaker"),
  WIRED_HEADPHONES("Wired Headphones"),
  BLUETOOTH("Bluetooth"),
  USB_AUDIO("USB Audio"),
  OTHER("Other"),
}

/**
 * Standard model representing an audio output device and its capabilities/streaming details.
 */
data class OutputDeviceInfo(
  val id: Int,
  val name: String,
  val type: OutputDeviceType,
  val isActive: Boolean = false,
  val sampleRatesHz: List<Int> = emptyList(),
  val channelCounts: List<Int> = emptyList(),
  val encodings: List<String> = emptyList(),
  val maxSampleRateHz: Int? = null,
  val activeSampleRateHz: Int? = null,
  val bitDepth: Int? = null,
  val streamingBitrateKbps: Int? = null,
  val qualityTier: AudioQualityTier = AudioQualityTier.UNKNOWN,
  val bluetoothCodec: String? = null,
  val isEstimatedBitrate: Boolean = true,
  val bitrateSourceLabel: String? = null,
  val isBitrateLiveExact: Boolean = false,
  val supportedBitDepths: List<Int> = emptyList(),
  val usbProtocolLabel: String? = null,
  val isUsbStreamingActive: Boolean? = null,
  val needsUsbPermission: Boolean = false,
)
