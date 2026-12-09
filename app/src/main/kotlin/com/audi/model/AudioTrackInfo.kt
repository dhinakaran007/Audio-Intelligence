package com.audi.model

/**
 * Represents the source category of an audio track.
 */
enum class AudioSourceType(val label: String) {
  STREAMING("Streaming Service"),
  LOCAL("Local File"),
  UNKNOWN("Unknown Source"),
}

/**
 * Represents the current playback state of an audio session.
 */
enum class TrackPlaybackState(val label: String) {
  PLAYING("Playing"),
  PAUSED("Paused"),
  BUFFERING("Buffering"),
  STOPPED("Stopped"),
  UNKNOWN("Unknown"),
}

/**
 * Standard model representing the currently playing or active audio track.
 */
data class AudioTrackInfo(
  val title: String,
  val artist: String,
  val album: String?,
  val sourcePackage: String,
  val sourceAppName: String,
  val sourceType: AudioSourceType,
  val playbackState: TrackPlaybackState,
  val durationMs: Long = 0L,
  val positionMs: Long = 0L,
  val trackBitrateKbps: Int? = null,
)
