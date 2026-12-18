package com.audi.recommendation

import com.audi.model.AudioTrackInfo
import com.audi.model.CandidateTrack
import com.audi.model.PlayOutcome
import com.audi.model.TrackPlayEvent
import com.audi.model.TrackRecommendation
import kotlin.math.exp
import kotlin.math.tanh

/**
 * YouTube-Music-style multi-signal recommendation ranker combining:
 * 1. Short-term session vibe (recent completions vs. immediate skips)
 * 2. Time-decayed long-term artist & track affinity
 * 3. Discovery novelty (unheard tracks & unheard albums)
 * 4. Anti-repetition cooldowns & greedy MMR diversity re-ranking
 */
object VibeRecommendationEngine {

  private const val ONE_HOUR_MS = 3_600_000L
  private const val ONE_DAY_MS = 24L * ONE_HOUR_MS
  private const val SEVEN_DAYS_MS = 7L * ONE_DAY_MS
  private const val COOLDOWN_RECENT_TRACKS = 15
  private const val COOLDOWN_RECENT_ALBUMS = 8

  fun rank(
    currentTrack: AudioTrackInfo?,
    history: List<TrackPlayEvent>,
    candidates: List<CandidateTrack>,
    artistRelations: Map<String, Map<String, Double>>,
    nowMs: Long = System.currentTimeMillis(),
    queueSize: Int = 8,
  ): List<TrackRecommendation> {
    if (candidates.isEmpty() && history.isEmpty()) return emptyList()

    val currentKey = currentTrack?.let { TrackNormalizer.trackKey(it.title, it.artist) }
    val currentArtistNorm = currentTrack?.let { TrackNormalizer.normalizeArtist(it.artist) }

    // Merge external candidates with positively-engaged historical tracks for rediscovery
    val mergedPool = mergeCandidatesWithHistory(candidates, history, nowMs)
    if (mergedPool.isEmpty()) return emptyList()

    // Build cooldown & dislike sets
    val recentTrackKeys = history.take(COOLDOWN_RECENT_TRACKS).map { it.trackKey }.toSet()
    val lastDayTrackKeys = history
      .filter { nowMs - it.playedAtMs < ONE_DAY_MS }
      .map { it.trackKey }
      .toSet()
    val dislikedKeys = history
      .filter { it.outcome == PlayOutcome.DISLIKED && nowMs - it.playedAtMs < SEVEN_DAYS_MS }
      .map { it.trackKey }
      .toSet()

    val skipCountByTrack = history
      .filter { it.outcome == PlayOutcome.SKIPPED && nowMs - it.playedAtMs < SEVEN_DAYS_MS }
      .groupingBy { it.trackKey }
      .eachCount()

    val heardTrackKeys = history.map { it.trackKey }.toSet()
    val heardAlbums = history.mapNotNull { TrackNormalizer.normalizeAlbum(it.album) }.toSet()
    val recentAlbums = history
      .take(COOLDOWN_RECENT_ALBUMS)
      .mapNotNull { TrackNormalizer.normalizeAlbum(it.album) }
      .toSet()

    // Session vibe artists (positive recent tracks + current track, and immediate skip penalties)
    val sessionPositiveArtists = buildSessionArtistWeights(currentTrack, history, nowMs)
    val sessionSkippedArtists = history
      .take(6)
      .filter { it.outcome == PlayOutcome.SKIPPED || it.outcome == PlayOutcome.DISLIKED }
      .map { TrackNormalizer.normalizeArtist(it.artist) }
      .groupingBy { it }
      .eachCount()

    // Long-term time-decayed artist & track affinity
    val artistAffinity = buildDecayedArtistAffinity(history, nowMs)
    val trackAffinity = buildDecayedTrackAffinity(history, nowMs)

    // Filter out current track, disliked tracks, and recently played tracks
    val primaryFiltered = mergedPool.filter { candidate ->
      candidate.trackKey != currentKey &&
        candidate.trackKey !in dislikedKeys &&
        (skipCountByTrack[candidate.trackKey] ?: 0) < 2 &&
        candidate.trackKey !in recentTrackKeys &&
        candidate.trackKey !in lastDayTrackKeys
    }

    val eligible = if (primaryFiltered.size >= 3) {
      primaryFiltered
    } else {
      mergedPool.filter { it.trackKey != currentKey && it.trackKey !in dislikedKeys }
    }

    if (eligible.isEmpty()) return emptyList()

    val scored = eligible.map { candidate ->
      scoreCandidate(
        candidate = candidate,
        currentArtistNorm = currentArtistNorm,
        sessionPositiveArtists = sessionPositiveArtists,
        sessionSkippedArtists = sessionSkippedArtists,
        artistAffinity = artistAffinity,
        trackAffinity = trackAffinity,
        artistRelations = artistRelations,
        heardTrackKeys = heardTrackKeys,
        heardAlbums = heardAlbums,
        recentAlbums = recentAlbums,
        history = history,
        nowMs = nowMs,
      )
    }

    return selectDiverseQueue(scored, queueSize)
  }

  private fun mergeCandidatesWithHistory(
    candidates: List<CandidateTrack>,
    history: List<TrackPlayEvent>,
    nowMs: Long,
  ): List<CandidateTrack> {
    val byKey = LinkedHashMap<String, CandidateTrack>()
    for (c in candidates) {
      byKey.putIfAbsent(c.trackKey, c)
    }
    for (event in history) {
      if (event.signalWeight > 0.0 && !byKey.containsKey(event.trackKey)) {
        byKey[event.trackKey] = CandidateTrack(
          trackKey = event.trackKey,
          title = event.title,
          artist = event.artist,
          album = event.album,
          seedArtist = TrackNormalizer.extractPrimaryArtist(event.artist),
          popularityScore = 0.6,
          isRelatedArtist = false,
          fetchedAtMs = nowMs,
        )
      }
    }
    return byKey.values.toList()
  }

  private fun buildSessionArtistWeights(
    currentTrack: AudioTrackInfo?,
    history: List<TrackPlayEvent>,
    nowMs: Long,
  ): Map<String, Double> {
    val weights = mutableMapOf<String, Double>()
    if (currentTrack != null) {
      val currArtist = TrackNormalizer.normalizeArtist(currentTrack.artist)
      if (currArtist.isNotBlank() && currArtist != "unknown artist") {
        weights[currArtist] = 1.0
      }
    }
    val decaySteps = listOf(0.85, 0.65, 0.48, 0.35, 0.25)
    val recentPositive = history
      .filter { it.signalWeight > 0.0 && nowMs - it.playedAtMs < 6 * ONE_HOUR_MS }
      .take(decaySteps.size)

    recentPositive.forEachIndexed { idx, event ->
      val artistNorm = TrackNormalizer.normalizeArtist(event.artist)
      val contribution = decaySteps[idx] * event.signalWeight.coerceAtMost(1.0)
      weights[artistNorm] = maxOf(weights[artistNorm] ?: 0.0, contribution)
    }
    return weights
  }

  private fun buildDecayedArtistAffinity(
    history: List<TrackPlayEvent>,
    nowMs: Long,
  ): Map<String, Double> {
    val rawSum = mutableMapOf<String, Double>()
    for (event in history) {
      val ageDays = ((nowMs - event.playedAtMs).coerceAtLeast(0L)).toDouble() / ONE_DAY_MS
      val timeDecay = exp(-ageDays / 14.0)
      val artistNorm = TrackNormalizer.normalizeArtist(event.artist)
      rawSum[artistNorm] = (rawSum[artistNorm] ?: 0.0) + (event.signalWeight * timeDecay)
    }
    return rawSum.mapValues { (_, sum) -> tanh(sum / 2.5) }
  }

  private fun buildDecayedTrackAffinity(
    history: List<TrackPlayEvent>,
    nowMs: Long,
  ): Map<String, Double> {
    val rawSum = mutableMapOf<String, Double>()
    for (event in history) {
      val ageDays = ((nowMs - event.playedAtMs).coerceAtLeast(0L)).toDouble() / ONE_DAY_MS
      val timeDecay = exp(-ageDays / 21.0)
      rawSum[event.trackKey] = (rawSum[event.trackKey] ?: 0.0) + (event.signalWeight * timeDecay)
    }
    return rawSum.mapValues { (_, sum) -> tanh(sum / 1.8) }
  }

  private fun scoreCandidate(
    candidate: CandidateTrack,
    currentArtistNorm: String?,
    sessionPositiveArtists: Map<String, Double>,
    sessionSkippedArtists: Map<String, Int>,
    artistAffinity: Map<String, Double>,
    trackAffinity: Map<String, Double>,
    artistRelations: Map<String, Map<String, Double>>,
    heardTrackKeys: Set<String>,
    heardAlbums: Set<String>,
    recentAlbums: Set<String>,
    history: List<TrackPlayEvent>,
    nowMs: Long,
  ): ScoredCandidate {
    val artistNorm = TrackNormalizer.normalizeArtist(candidate.artist)
    val albumNorm = TrackNormalizer.normalizeAlbum(candidate.album)

    // 1. Session vibe similarity (direct or via related-artist graph)
    var bestVibeSim = 0.0
    var vibeAnchorArtist: String? = null
    for ((sessionArtist, sessionWeight) in sessionPositiveArtists) {
      val directSim = if (artistNorm == sessionArtist) 0.72 else 0.0
      val relatedSim = (artistRelations[sessionArtist]?.get(artistNorm) ?: 0.0) * 0.96
      val candidateSeedSim = if (
        candidate.isRelatedArtist &&
        TrackNormalizer.normalizeArtist(candidate.seedArtist) == sessionArtist
      ) {
        0.78
      } else {
        0.0
      }
      val combined = maxOf(directSim, relatedSim, candidateSeedSim) * sessionWeight
      if (combined > bestVibeSim) {
        bestVibeSim = combined
        vibeAnchorArtist = sessionArtist
      }
    }
    val recentSkipsForArtist = sessionSkippedArtists[artistNorm] ?: 0
    val vibeScore = (bestVibeSim - (recentSkipsForArtist * 0.35)).coerceIn(0.0, 1.0)

    // 2. Long-term taste affinity (mapped from [-1, 1] -> [0, 1])
    val rawArtistTaste = artistAffinity[artistNorm] ?: 0.0
    val rawTrackTaste = trackAffinity[candidate.trackKey] ?: 0.0
    val tasteNormalized = (((rawArtistTaste * 0.65) + (rawTrackTaste * 0.35)) + 1.0) / 2.0

    // 3. Discovery novelty
    val isUnheardTrack = candidate.trackKey !in heardTrackKeys
    val isUnheardAlbum = albumNorm != null && albumNorm !in heardAlbums
    val lastPlayedMs = history.firstOrNull { it.trackKey == candidate.trackKey }?.playedAtMs
    val noveltyScore = when {
      isUnheardTrack && isUnheardAlbum -> 1.0
      isUnheardTrack -> 0.70
      lastPlayedMs != null && nowMs - lastPlayedMs > SEVEN_DAYS_MS -> 0.30
      else -> 0.05
    }

    // 4. Popularity & cleanliness prior
    val noisePenalty = if (TrackNormalizer.isNoiseVariant(candidate.title)) 0.50 else 0.0
    val qualityPrior = (candidate.popularityScore - noisePenalty).coerceIn(0.0, 1.0)

    // 5. Anti-repetition penalties (same album / same current artist)
    val sameRecentAlbumPenalty = if (albumNorm != null && albumNorm in recentAlbums) 0.55 else 0.0
    val sameCurrentArtistPenalty = if (artistNorm == currentArtistNorm) 0.32 else 0.0

    val totalScore = (
      (0.38 * vibeScore) +
        (0.24 * tasteNormalized) +
        (0.23 * noveltyScore) +
        (0.15 * qualityPrior) -
        sameRecentAlbumPenalty -
        sameCurrentArtistPenalty
      )

    val reason = buildReason(
      candidate = candidate,
      isUnheardTrack = isUnheardTrack,
      isUnheardAlbum = isUnheardAlbum,
      vibeAnchorArtist = vibeAnchorArtist,
      rawArtistTaste = rawArtistTaste,
    )

    return ScoredCandidate(
      candidate = candidate,
      artistNorm = artistNorm,
      albumNorm = albumNorm,
      baseScore = totalScore,
      isDiscovery = isUnheardTrack,
      reason = reason,
    )
  }

  private fun selectDiverseQueue(
    scored: List<ScoredCandidate>,
    queueSize: Int,
  ): List<TrackRecommendation> {
    val remaining = scored.toMutableList()
    val picked = mutableListOf<TrackRecommendation>()
    val pickedAlbums = mutableSetOf<String>()
    val recentPickedArtists = ArrayDeque<String>()

    while (remaining.isNotEmpty() && picked.size < queueSize) {
      val slotIndex = picked.size
      val isExplorationSlot = slotIndex % 3 == 2

      val bestIdx = remaining.indices.maxByOrNull { idx ->
        val item = remaining[idx]
        val albumPenalty = if (item.albumNorm != null && item.albumNorm in pickedAlbums) 0.60 else 0.0
        val artistPenalty = if (item.artistNorm in recentPickedArtists) 0.42 else 0.0
        val explorationBoost = if (isExplorationSlot && item.isDiscovery && item.candidate.isRelatedArtist) 0.22 else 0.0
        item.baseScore + explorationBoost - albumPenalty - artistPenalty
      } ?: break

      val chosen = remaining.removeAt(bestIdx)
      chosen.albumNorm?.let { pickedAlbums.add(it) }
      recentPickedArtists.addLast(chosen.artistNorm)
      if (recentPickedArtists.size > 2) recentPickedArtists.removeFirst()

      val matchPercent = ((chosen.baseScore.coerceIn(0.15, 0.98) * 100.0)).toInt().coerceIn(55, 99)
      picked += TrackRecommendation(
        trackKey = chosen.candidate.trackKey,
        title = chosen.candidate.title,
        artist = chosen.candidate.artist,
        album = chosen.candidate.album,
        matchPercent = matchPercent,
        reason = chosen.reason,
        isDiscovery = chosen.isDiscovery,
        seedArtist = chosen.candidate.seedArtist,
      )
    }

    return picked
  }

  private fun buildReason(
    candidate: CandidateTrack,
    isUnheardTrack: Boolean,
    isUnheardAlbum: Boolean,
    vibeAnchorArtist: String?,
    rawArtistTaste: Double,
  ): String = when {
    candidate.isRelatedArtist && isUnheardAlbum ->
      "Similar vibe to ${candidate.seedArtist} • New album"
    candidate.isRelatedArtist && isUnheardTrack ->
      "Similar vibe to ${candidate.seedArtist}"
    isUnheardTrack && rawArtistTaste > 0.25 ->
      "More from ${candidate.artist} • Unheard track"
    isUnheardTrack && vibeAnchorArtist != null ->
      "Fresh discovery for your current vibe"
    else ->
      "Matches your listening taste"
  }

  private data class ScoredCandidate(
    val candidate: CandidateTrack,
    val artistNorm: String,
    val albumNorm: String?,
    val baseScore: Double,
    val isDiscovery: Boolean,
    val reason: String,
  )
}
