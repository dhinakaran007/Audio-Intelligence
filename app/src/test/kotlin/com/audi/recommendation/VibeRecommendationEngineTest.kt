package com.audi.recommendation

import com.audi.model.AudioSourceType
import com.audi.model.AudioTrackInfo
import com.audi.model.CandidateTrack
import com.audi.model.PlayOutcome
import com.audi.model.TrackPlayEvent
import com.audi.model.TrackPlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VibeRecommendationEngineTest {

  private val now = 1_700_000_000_000L

  @Test
  fun rank_excludesCurrentTrackAndRecentlyPlayedAndDislikedTracks() {
    val current = AudioTrackInfo(
      title = "Arabic Kuthu",
      artist = "Anirudh Ravichander",
      album = "Beast",
      sourcePackage = "com.amazon.mp3",
      sourceAppName = "Amazon Music",
      sourceType = AudioSourceType.STREAMING,
      playbackState = TrackPlaybackState.PLAYING,
    )

    val history = listOf(
      TrackPlayEvent(
        trackKey = TrackNormalizer.trackKey("Beast Mode", "Anirudh Ravichander"),
        title = "Beast Mode",
        artist = "Anirudh Ravichander",
        album = "Beast",
        sourceApp = "Amazon Music",
        durationMs = 200_000L,
        listenedMs = 190_000L,
        completionRatio = 0.95f,
        outcome = PlayOutcome.COMPLETED,
        signalWeight = 1.0,
        playedAtMs = now - 300_000L,
      ),
      TrackPlayEvent(
        trackKey = TrackNormalizer.trackKey("Bad Track", "Some Artist"),
        title = "Bad Track",
        artist = "Some Artist",
        album = "Other",
        sourceApp = "Amazon Music",
        durationMs = 200_000L,
        listenedMs = 0L,
        completionRatio = 0f,
        outcome = PlayOutcome.DISLIKED,
        signalWeight = -1.5,
        playedAtMs = now - 600_000L,
      ),
    )

    val candidates = listOf(
      CandidateTrack(
        trackKey = TrackNormalizer.trackKey("Arabic Kuthu", "Anirudh Ravichander"),
        title = "Arabic Kuthu",
        artist = "Anirudh Ravichander",
        album = "Beast",
        seedArtist = "Anirudh Ravichander",
        popularityScore = 0.9,
        isRelatedArtist = false,
        fetchedAtMs = now,
      ),
      CandidateTrack(
        trackKey = TrackNormalizer.trackKey("Beast Mode", "Anirudh Ravichander"),
        title = "Beast Mode",
        artist = "Anirudh Ravichander",
        album = "Beast",
        seedArtist = "Anirudh Ravichander",
        popularityScore = 0.85,
        isRelatedArtist = false,
        fetchedAtMs = now,
      ),
      CandidateTrack(
        trackKey = TrackNormalizer.trackKey("Bad Track", "Some Artist"),
        title = "Bad Track",
        artist = "Some Artist",
        album = "Other",
        seedArtist = "Anirudh Ravichander",
        popularityScore = 0.9,
        isRelatedArtist = true,
        fetchedAtMs = now,
      ),
      CandidateTrack(
        trackKey = TrackNormalizer.trackKey("Naan Pizhai", "Anirudh Ravichander"),
        title = "Naan Pizhai",
        artist = "Anirudh Ravichander",
        album = "Kaathuvaakula Rendu Kaadhal",
        seedArtist = "Anirudh Ravichander",
        popularityScore = 0.85,
        isRelatedArtist = false,
        fetchedAtMs = now,
      ),
      CandidateTrack(
        trackKey = TrackNormalizer.trackKey("Aga Naga", "A.R. Rahman"),
        title = "Aga Naga",
        artist = "A.R. Rahman",
        album = "Ponniyin Selvan 2",
        seedArtist = "Anirudh Ravichander",
        popularityScore = 0.88,
        isRelatedArtist = true,
        fetchedAtMs = now,
      ),
      CandidateTrack(
        trackKey = TrackNormalizer.trackKey("Rowdy Baby", "Yuvan Shankar Raja"),
        title = "Rowdy Baby",
        artist = "Yuvan Shankar Raja",
        album = "Maari 2",
        seedArtist = "Anirudh Ravichander",
        popularityScore = 0.87,
        isRelatedArtist = true,
        fetchedAtMs = now,
      ),
    )

    val relations = mapOf(
      "anirudh ravichander" to mapOf(
        "a r rahman" to 0.9,
        "yuvan shankar raja" to 0.85,
      ),
    )

    val ranked = VibeRecommendationEngine.rank(
      currentTrack = current,
      history = history,
      candidates = candidates,
      artistRelations = relations,
      nowMs = now,
      queueSize = 5,
    )

    val keys = ranked.map { it.trackKey }
    assertFalse(keys.contains(TrackNormalizer.trackKey("Arabic Kuthu", "Anirudh Ravichander")))
    assertFalse(keys.contains(TrackNormalizer.trackKey("Beast Mode", "Anirudh Ravichander")))
    assertFalse(keys.contains(TrackNormalizer.trackKey("Bad Track", "Some Artist")))
    // Related artist from an unheard album should outrank same-artist track
    assertEquals("Aga Naga", ranked.first().title)
    assertTrue(ranked.first().isDiscovery)
  }

  @Test
  fun rank_penalizesSameAlbumRepetitionAndNoiseVariants() {
    val current = AudioTrackInfo(
      title = "Munbe Vaa",
      artist = "A.R. Rahman",
      album = "Sillunu Oru Kaadhal",
      sourcePackage = "com.amazon.mp3",
      sourceAppName = "Amazon Music",
      sourceType = AudioSourceType.STREAMING,
      playbackState = TrackPlaybackState.PLAYING,
    )

    val candidates = listOf(
      CandidateTrack(
        trackKey = TrackNormalizer.trackKey("New York Nagaram", "A.R. Rahman"),
        title = "New York Nagaram",
        artist = "A.R. Rahman",
        album = "Sillunu Oru Kaadhal",
        seedArtist = "A.R. Rahman",
        popularityScore = 0.9,
        isRelatedArtist = false,
        fetchedAtMs = now,
      ),
      CandidateTrack(
        trackKey = TrackNormalizer.trackKey("Kun Faya Kun (Slowed Reverb)", "A.R. Rahman"),
        title = "Kun Faya Kun (Slowed Reverb)",
        artist = "A.R. Rahman",
        album = "Rockstar",
        seedArtist = "A.R. Rahman",
        popularityScore = 0.9,
        isRelatedArtist = false,
        fetchedAtMs = now,
      ),
      CandidateTrack(
        trackKey = TrackNormalizer.trackKey("Vennmathiye", "Harris Jayaraj"),
        title = "Vennmathiye",
        artist = "Harris Jayaraj",
        album = "Minnale",
        seedArtist = "A.R. Rahman",
        popularityScore = 0.85,
        isRelatedArtist = true,
        fetchedAtMs = now,
      ),
    )

    val relations = mapOf(
      "a r rahman" to mapOf("harris jayaraj" to 0.92),
    )

    val ranked = VibeRecommendationEngine.rank(
      currentTrack = current,
      history = emptyList(),
      candidates = candidates,
      artistRelations = relations,
      nowMs = now,
      queueSize = 3,
    )

    assertEquals("Vennmathiye", ranked.first().title)
    assertEquals("Kun Faya Kun (Slowed Reverb)", ranked.last().title)
  }

  @Test
  fun trackNormalizer_cleansFromMovieSuffixes() {
    val key1 = TrackNormalizer.trackKey("Arabic Kuthu (From \"Beast\")", "Anirudh Ravichander, Jonita Gandhi")
    val key2 = TrackNormalizer.trackKey("Arabic Kuthu", "Anirudh Ravichander")
    assertEquals(key1, key2)
  }
}
