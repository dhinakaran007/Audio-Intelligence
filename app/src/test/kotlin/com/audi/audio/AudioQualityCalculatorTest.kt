package com.audi.audio

import com.audi.model.AudioQualityTier
import com.audi.model.AudioSourceType
import com.audi.model.AudioTrackInfo
import com.audi.model.OutputDeviceInfo
import com.audi.model.OutputDeviceType
import com.audi.model.TrackPlaybackState
import org.junit.Assert.assertEquals
import org.junit.Test

class AudioQualityCalculatorTest {

  @Test
  fun estimatePcmBitrateKbps_cdQuality_returns1411() {
    val bitrate = AudioQualityCalculator.estimatePcmBitrateKbps(
      sampleRateHz = 44_100,
      bitDepth = 16,
      channelCount = 2,
    )
    assertEquals(1411, bitrate)
  }

  @Test
  fun calculate_hiResWiredHeadphones_noTrack_returnsHiResLossless() {
    val device = OutputDeviceInfo(
      id = 1,
      name = "USB-C DAC",
      type = OutputDeviceType.WIRED_HEADPHONES,
      isActive = true,
      maxSampleRateHz = 96_000,
      bitDepth = 24,
      channelCounts = listOf(2),
      streamingBitrateKbps = 4608,
      encodings = listOf("PCM 24-bit"),
    )

    val quality = AudioQualityCalculator.calculate(device, activeTrack = null)

    assertEquals(AudioQualityTier.HI_RES_LOSSLESS, quality.tier)
    assertEquals(4608, quality.bitrateKbps)
  }

  @Test
  fun calculate_ytMusicPremium_returnsHighQuality256kbps() {
    val device = OutputDeviceInfo(
      id = 1,
      name = "Built-in Speaker",
      type = OutputDeviceType.SPEAKER,
      isActive = true,
      maxSampleRateHz = 192_000,
      bitDepth = 32,
      streamingBitrateKbps = 12288,
    )
    val track = AudioTrackInfo(
      title = "Track",
      artist = "Artist",
      album = null,
      sourcePackage = "com.google.android.apps.youtube.music",
      sourceAppName = "YouTube Music",
      sourceType = AudioSourceType.STREAMING,
      playbackState = TrackPlaybackState.PLAYING,
    )

    val quality = AudioQualityCalculator.calculate(device, track)

    assertEquals(AudioQualityTier.HIGH, quality.tier)
    assertEquals(256, quality.bitrateKbps)
  }

  @Test
  fun calculate_amazonMusicHd_onWiredHeadphones_returnsCdLossless() {
    val device = OutputDeviceInfo(
      id = 2,
      name = "Wired Headphones",
      type = OutputDeviceType.WIRED_HEADPHONES,
      isActive = true,
      maxSampleRateHz = 48_000,
      bitDepth = 24,
      streamingBitrateKbps = 2304,
    )
    val track = AudioTrackInfo(
      title = "Track",
      artist = "Artist",
      album = null,
      sourcePackage = "com.amazon.mp3",
      sourceAppName = "Amazon Music",
      sourceType = AudioSourceType.STREAMING,
      playbackState = TrackPlaybackState.PLAYING,
    )

    val quality = AudioQualityCalculator.calculate(device, track)

    assertEquals(AudioQualityTier.CD_LOSSLESS, quality.tier)
    assertEquals(850, quality.bitrateKbps)
  }

  @Test
  fun calculate_amazonMusicHd_onBluetoothAac_cappedToHighQuality256kbps() {
    val device = OutputDeviceInfo(
      id = 3,
      name = "Earbuds",
      type = OutputDeviceType.BLUETOOTH,
      isActive = true,
      maxSampleRateHz = 48_000,
      bitDepth = 16,
      streamingBitrateKbps = 256,
      bluetoothCodec = "AAC",
    )
    val track = AudioTrackInfo(
      title = "Track",
      artist = "Artist",
      album = null,
      sourcePackage = "com.amazon.mp3",
      sourceAppName = "Amazon Music",
      sourceType = AudioSourceType.STREAMING,
      playbackState = TrackPlaybackState.PLAYING,
    )

    val quality = AudioQualityCalculator.calculate(device, track)

    assertEquals(AudioQualityTier.HIGH, quality.tier)
    assertEquals(256, quality.bitrateKbps)
    assertEquals("AAC", quality.encodingLabel)
  }
}
