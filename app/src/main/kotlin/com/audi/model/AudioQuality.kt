package com.audi.model

/**
 * Qualitative tier of the current audio stream/output.
 */
enum class AudioQualityTier(val label: String) {
  HI_RES_LOSSLESS("Hi-Res Lossless"),
  CD_LOSSLESS("CD Quality Lossless"),
  HIGH("High Quality"),
  STANDARD("Standard"),
  UNKNOWN("Unknown"),
}

/**
 * Standard model summarizing the audio quality metrics for the active playback/output.
 */
data class AudioQuality(
  val tier: AudioQualityTier = AudioQualityTier.UNKNOWN,
  val sampleRateHz: Int? = null,
  val bitDepth: Int? = null,
  val channelCount: Int? = null,
  val bitrateKbps: Int? = null,
  val encodingLabel: String? = null,
)
