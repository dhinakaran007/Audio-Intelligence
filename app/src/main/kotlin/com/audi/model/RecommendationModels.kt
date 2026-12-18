package com.audi.model

/**
 * Implicit or explicit outcome recorded for a track listen/suggestion.
 */
enum class PlayOutcome(val label: String, val signalWeight: Double) {
  COMPLETED("Finished", 1.0),
  PARTIAL("Partial", 0.25),
  SKIPPED("Skipped", -1.2),
  REQUESTED("Played", 0.8),
  DISLIKED("Dismissed", -1.5),
}

/**
 * Recorded play/skip/feedback event stored in local SQLite history.
 */
data class TrackPlayEvent(
  val id: Long = 0L,
  val trackKey: String,
  val title: String,
  val artist: String,
  val album: String?,
  val sourceApp: String,
  val durationMs: Long,
  val listenedMs: Long,
  val completionRatio: Float,
  val outcome: PlayOutcome,
  val signalWeight: Double,
  val playedAtMs: Long,
)

/**
 * Candidate track discovered from listening history or music catalog APIs.
 */
data class CandidateTrack(
  val trackKey: String,
  val title: String,
  val artist: String,
  val album: String?,
  val seedArtist: String,
  val popularityScore: Double,
  val isRelatedArtist: Boolean,
  val fetchedAtMs: Long,
)

/**
 * Ranked next-track suggestion produced by the recommendation engine.
 */
data class TrackRecommendation(
  val trackKey: String,
  val title: String,
  val artist: String,
  val album: String?,
  val matchPercent: Int,
  val reason: String,
  val isDiscovery: Boolean,
  val seedArtist: String,
)

/**
 * Snapshot of the Discover / Up Next tab state.
 */
data class RecommendationState(
  val topSuggestion: TrackRecommendation? = null,
  val upNextQueue: List<TrackRecommendation> = emptyList(),
  val recentPlays: List<TrackPlayEvent> = emptyList(),
  val isAutoDjEnabled: Boolean = false,
  val isRefreshingCandidates: Boolean = false,
  val statusMessage: String? = null,
)
