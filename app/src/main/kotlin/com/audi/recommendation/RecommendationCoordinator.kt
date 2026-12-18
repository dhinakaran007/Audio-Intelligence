package com.audi.recommendation

import android.content.Context
import com.audi.audio.MediaSessionTracker
import com.audi.data.db.AudIDatabaseHelper
import com.audi.model.AudioTrackInfo
import com.audi.model.PlayOutcome
import com.audi.model.RecommendationState
import com.audi.model.TrackPlayEvent
import com.audi.model.TrackPlaybackState
import com.audi.model.TrackRecommendation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Coordinates passive listening-signal capture (completions vs. skips), SQLite persistence,
 * catalog discovery fetching, YouTube-Music-style ranking, and optional Auto-DJ playback.
 */
class RecommendationCoordinator(
  context: Context,
  private val mediaSessionTracker: MediaSessionTracker,
) {

  private val db = AudIDatabaseHelper(context)
  private val discoveryClient = MusicDiscoveryClient()
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val _state = MutableStateFlow(RecommendationState())
  val state: StateFlow<RecommendationState> = _state.asStateFlow()

  private var trackObserverJob: Job? = null
  private var autoDjWatcherJob: Job? = null

  private var trackedSession: ActiveTrackSession? = null
  private var lastFetchedArtistNorm: String? = null
  private val lastFetchedAtByArtist = mutableMapOf<String, Long>()
  private var autoDjTriggeredForKey: String? = null

  fun start() {
    if (trackObserverJob != null) return

    scope.launch { recomputeRecommendations() }

    trackObserverJob = scope.launch {
      mediaSessionTracker.activeTrack.collectLatest { track ->
        handleTrackUpdate(track)
      }
    }

    autoDjWatcherJob = scope.launch {
      while (isActive) {
        delay(2_000L)
        checkAutoDjTrigger()
      }
    }
  }

  fun stop() {
    trackObserverJob?.cancel()
    trackObserverJob = null
    autoDjWatcherJob?.cancel()
    autoDjWatcherJob = null
  }

  fun setAutoDjEnabled(enabled: Boolean) {
    _state.value = _state.value.copy(
      isAutoDjEnabled = enabled,
      statusMessage = if (enabled) {
        "Auto-DJ enabled: will queue the top suggestion near track end."
      } else {
        "Auto-DJ paused."
      },
    )
  }

  fun playRecommendation(recommendation: TrackRecommendation) {
    val query = "${recommendation.title} ${TrackNormalizer.extractPrimaryArtist(recommendation.artist)}"
    val result = mediaSessionTracker.requestPlaySong(query = query, useIntent = false)
    if (result.dispatched) {
      scope.launch {
        db.insertPlayEvent(
          TrackPlayEvent(
            trackKey = recommendation.trackKey,
            title = recommendation.title,
            artist = recommendation.artist,
            album = recommendation.album,
            sourceApp = "AudI Suggestion",
            durationMs = 0L,
            listenedMs = 0L,
            completionRatio = 1.0f,
            outcome = PlayOutcome.REQUESTED,
            signalWeight = PlayOutcome.REQUESTED.signalWeight,
            playedAtMs = System.currentTimeMillis(),
          ),
        )
        recomputeRecommendations(statusMessage = result.message)
      }
    } else {
      val fallbackResult = mediaSessionTracker.requestPlaySong(query = query, useIntent = true)
      _state.value = _state.value.copy(statusMessage = fallbackResult.message)
    }
  }

  fun dismissRecommendation(recommendation: TrackRecommendation) {
    scope.launch {
      db.insertPlayEvent(
        TrackPlayEvent(
          trackKey = recommendation.trackKey,
          title = recommendation.title,
          artist = recommendation.artist,
          album = recommendation.album,
          sourceApp = "AudI Suggestion",
          durationMs = 0L,
          listenedMs = 0L,
          completionRatio = 0f,
          outcome = PlayOutcome.DISLIKED,
          signalWeight = PlayOutcome.DISLIKED.signalWeight,
          playedAtMs = System.currentTimeMillis(),
        ),
      )
      recomputeRecommendations(statusMessage = "Dismissed \"${recommendation.title}\" — updated ranking.")
    }
  }

  fun refreshDiscovery() {
    val current = mediaSessionTracker.activeTrack.value
    scope.launch {
      val seedArtist = current?.artist
        ?: db.getRecentPlayEvents(limit = 10)
          .firstOrNull { it.signalWeight > 0.0 }
          ?.artist

      if (seedArtist.isNullOrBlank()) {
        _state.value = _state.value.copy(
          statusMessage = "Play a song in Amazon Music or any player to seed recommendations.",
        )
        return@launch
      }
      fetchCandidatesForArtist(seedArtist, current?.title, force = true)
    }
  }

  fun clearHistory() {
    scope.launch {
      db.clearHistoryAndCache()
      lastFetchedAtByArtist.clear()
      lastFetchedArtistNorm = null
      recomputeRecommendations(statusMessage = "Cleared local listening history and cache.")
    }
  }

  private suspend fun handleTrackUpdate(track: AudioTrackInfo?) {
    val nowMs = System.currentTimeMillis()
    val prev = trackedSession

    if (track == null) {
      if (prev != null) {
        finalizeSession(prev, nowMs)
        trackedSession = null
        recomputeRecommendations()
      }
      return
    }

    val newKey = TrackNormalizer.trackKey(track.title, track.artist)
    if (prev == null || prev.trackKey != newKey) {
      if (prev != null) {
        finalizeSession(prev, nowMs)
      }
      trackedSession = ActiveTrackSession(
        trackKey = newKey,
        track = track,
        startedAtMs = nowMs,
        lastObservedAtMs = nowMs,
        accumulatedPlayMs = 0L,
        maxObservedPositionMs = track.positionMs,
        lastPlaybackState = track.playbackState,
      )
      autoDjTriggeredForKey = null

      val artistNorm = TrackNormalizer.normalizeArtist(track.artist)
      val lastFetch = lastFetchedAtByArtist[artistNorm] ?: 0L
      val shouldFetch = artistNorm != lastFetchedArtistNorm || (nowMs - lastFetch > SIX_HOURS_MS)
      if (shouldFetch) {
        fetchCandidatesForArtist(track.artist, track.title, force = false)
      } else {
        recomputeRecommendations()
      }
    } else {
      val deltaMs = if (prev.lastPlaybackState == TrackPlaybackState.PLAYING) {
        (nowMs - prev.lastObservedAtMs).coerceIn(0L, 60_000L)
      } else {
        0L
      }
      trackedSession = prev.copy(
        track = track,
        lastObservedAtMs = nowMs,
        accumulatedPlayMs = prev.accumulatedPlayMs + deltaMs,
        maxObservedPositionMs = maxOf(prev.maxObservedPositionMs, track.positionMs),
        lastPlaybackState = track.playbackState,
      )
    }
  }

  private fun finalizeSession(session: ActiveTrackSession, nowMs: Long) {
    val extraPlayMs = if (session.lastPlaybackState == TrackPlaybackState.PLAYING) {
      (nowMs - session.lastObservedAtMs).coerceIn(0L, 60_000L)
    } else {
      0L
    }
    val totalListenedMs = maxOf(session.accumulatedPlayMs + extraPlayMs, session.maxObservedPositionMs)
    if (totalListenedMs < MIN_LOGGABLE_LISTEN_MS) return

    val durationMs = session.track.durationMs
    val completionRatio = if (durationMs > 0L) {
      (maxOf(session.maxObservedPositionMs, totalListenedMs).toFloat() / durationMs.toFloat())
        .coerceIn(0f, 1f)
    } else {
      (totalListenedMs.toFloat() / 180_000f).coerceIn(0f, 1f)
    }

    val outcome = when {
      completionRatio >= 0.75f || totalListenedMs >= 120_000L -> PlayOutcome.COMPLETED
      completionRatio < 0.30f && totalListenedMs < 45_000L -> PlayOutcome.SKIPPED
      else -> PlayOutcome.PARTIAL
    }

    db.insertPlayEvent(
      TrackPlayEvent(
        trackKey = session.trackKey,
        title = session.track.title,
        artist = session.track.artist,
        album = session.track.album,
        sourceApp = session.track.sourceAppName,
        durationMs = durationMs,
        listenedMs = totalListenedMs,
        completionRatio = completionRatio,
        outcome = outcome,
        signalWeight = outcome.signalWeight,
        playedAtMs = nowMs,
      ),
    )
  }

  private suspend fun fetchCandidatesForArtist(
    seedArtist: String,
    seedTitle: String?,
    force: Boolean,
  ) {
    val artistNorm = TrackNormalizer.normalizeArtist(seedArtist)
    val nowMs = System.currentTimeMillis()
    val lastFetch = lastFetchedAtByArtist[artistNorm] ?: 0L
    if (!force && (nowMs - lastFetch) < SIX_HOURS_MS && db.getAllCandidates(50).isNotEmpty()) {
      recomputeRecommendations()
      return
    }

    _state.value = _state.value.copy(isRefreshingCandidates = true)
    val discovery = discoveryClient.discoverSimilarTracks(
      seedArtist = seedArtist,
      seedTrackTitle = seedTitle,
      nowMs = nowMs,
    )

    if (discovery.candidates.isNotEmpty()) {
      db.upsertCandidates(discovery.candidates)
    }
    if (discovery.relatedArtists.isNotEmpty()) {
      db.upsertArtistRelations(
        sourceArtistNormalized = discovery.seedArtistNormalized,
        relations = discovery.relatedArtists,
        updatedAtMs = nowMs,
      )
    }
    lastFetchedArtistNorm = artistNorm
    lastFetchedAtByArtist[artistNorm] = nowMs

    val statusMsg = if (discovery.candidates.isNotEmpty()) {
      "Discovered ${discovery.candidates.size} candidate tracks around ${TrackNormalizer.extractPrimaryArtist(seedArtist)}."
    } else {
      "Offline or no new catalog matches — ranking from cached & local history."
    }
    recomputeRecommendations(statusMessage = statusMsg, isRefreshing = false)
  }

  private fun recomputeRecommendations(
    statusMessage: String? = _state.value.statusMessage,
    isRefreshing: Boolean = false,
  ) {
    val history = db.getRecentPlayEvents(limit = 250)
    val candidates = db.getAllCandidates(limit = 300)
    val relations = db.getArtistRelations()
    val currentTrack = mediaSessionTracker.activeTrack.value

    val ranked = VibeRecommendationEngine.rank(
      currentTrack = currentTrack,
      history = history,
      candidates = candidates,
      artistRelations = relations,
      nowMs = System.currentTimeMillis(),
      queueSize = 8,
    )

    _state.value = _state.value.copy(
      topSuggestion = ranked.firstOrNull(),
      upNextQueue = ranked.drop(1),
      recentPlays = history.take(10),
      isRefreshingCandidates = isRefreshing,
      statusMessage = statusMessage,
    )
  }

  private fun checkAutoDjTrigger() {
    val currentState = _state.value
    if (!currentState.isAutoDjEnabled) return
    val top = currentState.topSuggestion ?: return
    val session = trackedSession ?: return
    if (session.lastPlaybackState != TrackPlaybackState.PLAYING) return

    val durationMs = session.track.durationMs
    if (durationMs < 20_000L) return

    val elapsedSinceUpdate = (System.currentTimeMillis() - session.lastObservedAtMs).coerceAtLeast(0L)
    val estimatedPosMs = session.track.positionMs + elapsedSinceUpdate
    val remainingMs = durationMs - estimatedPosMs

    if (remainingMs in 0L..4_500L && autoDjTriggeredForKey != session.trackKey) {
      autoDjTriggeredForKey = session.trackKey
      playRecommendation(top)
    }
  }

  private data class ActiveTrackSession(
    val trackKey: String,
    val track: AudioTrackInfo,
    val startedAtMs: Long,
    val lastObservedAtMs: Long,
    val accumulatedPlayMs: Long,
    val maxObservedPositionMs: Long,
    val lastPlaybackState: TrackPlaybackState,
  )

  companion object {
    private const val MIN_LOGGABLE_LISTEN_MS = 4_000L
    private const val SIX_HOURS_MS = 6L * 3_600_000L
  }
}
