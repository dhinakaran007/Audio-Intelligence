package com.audi.model

/**
 * Qualitative tier of the current audio stream/output.
 */
enum class AudioQualityTier(val label: String) {
  HI_RES_LOSSLESS("Hi-Res Lossless"),
  CD_LOSSLESS("CD Lossless"),
  HIGH("High Quality"),
  STANDARD("Standard"),
  UNKNOWN("Unknown"),
}

/**
 * Standard model summarizing the final audio quality reaching the listener's ears,
 * along with source stream vs. output device bitrate breakdown.
 */
data class AudioQuality(
  val tier: AudioQualityTier = AudioQualityTier.UNKNOWN,
  val sampleRateHz: Int? = null,
  val bitDepth: Int? = null,
  val channelCount: Int? = null,
  val bitrateKbps: Int? = null,
  val sourceBitrateKbps: Int? = null,
  val outputBitrateKbps: Int? = null,
  val encodingLabel: String? = null,
  val bottleneckLabel: String? = null,
  val outputSourceLabel: String? = null,
  val isOutputLiveExact: Boolean = false,
)
