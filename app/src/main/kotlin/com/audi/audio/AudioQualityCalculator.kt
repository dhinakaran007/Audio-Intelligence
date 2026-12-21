package com.audi.audio

import com.audi.model.AudioQuality
import com.audi.model.AudioQualityTier
import com.audi.model.AudioTrackInfo
import com.audi.model.OutputDeviceInfo
import com.audi.model.OutputDeviceType

/**
 * Pure utility for deriving [AudioQuality] and classifying tiers strictly by bitrate
 * according to global audio quality standards:
 * - > 1411 kbps: Hi-Res Lossless (e.g. 24-bit/96kHz+)
 * - 850..1411 kbps: CD Lossless (e.g. 16-bit/44.1kHz FLAC/PCM, LDAC 990 kbps)
 * - 256..849 kbps: High Quality (e.g. 256 kbps AAC, 320 kbps Ogg/MP3, aptX, aptX HD, SBC)
 * - 1..255 kbps: Standard (e.g. 128-192 kbps)
 */
object AudioQualityCalculator {

  private const val DEFAULT_SAMPLE_RATE_HZ = 48_000
  private const val DEFAULT_BIT_DEPTH = 16
  private const val DEFAULT_CHANNEL_COUNT = 2

  /**
   * Typical maximum stream bitrates (in kbps) for streaming services that do not expose
   * their active bitrate via Android's MediaMetadata.
   */
  private val STREAMING_APP_BITRATE_KBPS = mapOf(
    "com.google.android.apps.youtube.music" to 256,
    "com.google.android.youtube" to 256,
    "com.spotify.music" to 320,
    "com.soundcloud.android" to 256,
    "com.pandora.android" to 192,
    "com.jio.media.jiobeats" to 320,
    "com.gaana" to 320,
    "com.bsbportal.music" to 320,
    "com.amazon.mp3" to 850,
    "com.apple.android.music" to 1411,
    "com.aspiro.tidal" to 1411,
    "com.qobuz.music" to 1411,
    "deezer.android.app" to 1411,
  )

  /**
   * Computes an [AudioQuality] summary representing the final audio quality reaching
   * the listener's ears from the active [OutputDeviceInfo] and optional [AudioTrackInfo].
   */
  fun calculate(
    outputDevice: OutputDeviceInfo?,
    activeTrack: AudioTrackInfo?,
  ): AudioQuality {
    if (outputDevice == null && activeTrack == null) {
      return AudioQuality()
    }

    val sampleRateHz = outputDevice?.activeSampleRateHz
      ?: outputDevice?.maxSampleRateHz
      ?: DEFAULT_SAMPLE_RATE_HZ
    val bitDepth = outputDevice?.bitDepth ?: DEFAULT_BIT_DEPTH
    val channelCount = outputDevice?.channelCounts?.maxOrNull()?.coerceAtMost(2) ?: DEFAULT_CHANNEL_COUNT
    val encodingLabel = outputDevice?.bluetoothCodec ?: outputDevice?.encodings?.firstOrNull()

    val sourceBitrateKbps = activeTrack?.trackBitrateKbps
      ?: activeTrack?.sourcePackage?.let { STREAMING_APP_BITRATE_KBPS[it] }

    val outputBitrateKbps = outputDevice?.streamingBitrateKbps
      ?: estimatePcmBitrateKbps(sampleRateHz, bitDepth, channelCount)

    val effectiveBitrateKbps = when {
      sourceBitrateKbps != null && outputBitrateKbps > 0 ->
        minOf(sourceBitrateKbps, outputBitrateKbps)
      sourceBitrateKbps != null ->
        sourceBitrateKbps
      else ->
        outputBitrateKbps
    }

    val bottleneckLabel = buildBottleneckLabel(
      sourceBitrateKbps = sourceBitrateKbps,
      outputBitrateKbps = outputBitrateKbps,
      outputDevice = outputDevice,
    )

    val tier = classifyTierByBitrate(effectiveBitrateKbps)

    return AudioQuality(
      tier = tier,
      sampleRateHz = sampleRateHz,
      bitDepth = bitDepth,
      channelCount = channelCount,
      bitrateKbps = effectiveBitrateKbps,
      sourceBitrateKbps = sourceBitrateKbps,
      outputBitrateKbps = outputBitrateKbps,
      encodingLabel = encodingLabel,
      bottleneckLabel = bottleneckLabel,
      outputSourceLabel = outputDevice?.bitrateSourceLabel,
      isOutputLiveExact = outputDevice?.isBitrateLiveExact == true,
    )
  }

  private fun buildBottleneckLabel(
    sourceBitrateKbps: Int?,
    outputBitrateKbps: Int,
    outputDevice: OutputDeviceInfo?,
  ): String? {
    if (sourceBitrateKbps == null || outputDevice == null) return null
    return when {
      outputDevice.type == OutputDeviceType.BLUETOOTH && outputBitrateKbps < sourceBitrateKbps -> {
        val codec = outputDevice.bluetoothCodec ?: "Bluetooth"
        "Limited by $codec ($outputBitrateKbps kbps)"
      }
      outputBitrateKbps < sourceBitrateKbps ->
        "Limited by ${outputDevice.name} ($outputBitrateKbps kbps)"
      sourceBitrateKbps < outputBitrateKbps ->
        "Limited by source stream ($sourceBitrateKbps kbps)"
      else ->
        "Full stream preserved ($sourceBitrateKbps kbps)"
    }
  }

  /**
   * Estimates uncompressed PCM bitrate in kbps: (sampleRate * bitDepth * channels) / 1000.
   */
  fun estimatePcmBitrateKbps(
    sampleRateHz: Int,
    bitDepth: Int,
    channelCount: Int,
  ): Int {
    if (sampleRateHz <= 0 || bitDepth <= 0 || channelCount <= 0) return 0
    return ((sampleRateHz.toLong() * bitDepth * channelCount) / 1000L).toInt()
  }

  /**
   * Classifies [AudioQualityTier] strictly from bitrate (in kbps) using global audio standards.
   */
  fun classifyTierByBitrate(bitrateKbps: Int): AudioQualityTier = when {
    bitrateKbps > 1411 -> AudioQualityTier.HI_RES_LOSSLESS
    bitrateKbps >= 850 -> AudioQualityTier.CD_LOSSLESS
    bitrateKbps >= 256 -> AudioQualityTier.HIGH
    bitrateKbps > 0 -> AudioQualityTier.STANDARD
    else -> AudioQualityTier.UNKNOWN
  }
}
