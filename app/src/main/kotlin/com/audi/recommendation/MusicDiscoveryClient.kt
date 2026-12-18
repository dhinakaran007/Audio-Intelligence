package com.audi.recommendation

import com.audi.model.CandidateTrack
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class DiscoveryResult(
  val candidates: List<CandidateTrack>,
  val relatedArtists: List<Pair<String, Double>>,
  val seedArtistNormalized: String,
)

/**
 * Fetches candidate tracks and related-artist graph edges from public music catalog APIs
 * (Deezer public API with iTunes Search fallback) without requiring an API key.
 */
class MusicDiscoveryClient {

  suspend fun discoverSimilarTracks(
    seedArtist: String,
    seedTrackTitle: String? = null,
    nowMs: Long = System.currentTimeMillis(),
  ): DiscoveryResult = withContext(Dispatchers.IO) {
    val primaryArtist = TrackNormalizer.extractPrimaryArtist(seedArtist)
    val seedArtistNorm = TrackNormalizer.normalizeArtist(primaryArtist)
    if (primaryArtist.isBlank() || primaryArtist.equals("Unknown Artist", ignoreCase = true)) {
      return@withContext DiscoveryResult(emptyList(), emptyList(), seedArtistNorm)
    }

    val candidates = mutableListOf<CandidateTrack>()
    val relatedArtists = mutableListOf<Pair<String, Double>>()

    val artistId = fetchDeezerArtistId(primaryArtist)
    if (artistId != null) {
      // 1. Top tracks for the seed artist across different albums
      candidates += fetchDeezerArtistTopTracks(
        artistId = artistId,
        seedArtist = primaryArtist,
        isRelatedArtist = false,
        limit = 15,
        nowMs = nowMs,
      )

      // 2. Related artists (captures vibe/era/language/composer similarity)
      val related = fetchDeezerRelatedArtists(artistId, limit = 8)
      related.forEachIndexed { index, (relId, relName) ->
        val similarity = (1.0 - (index * 0.08)).coerceIn(0.35, 1.0)
        relatedArtists += TrackNormalizer.normalizeArtist(relName) to similarity
        if (index < 6) {
          candidates += fetchDeezerArtistTopTracks(
            artistId = relId,
            seedArtist = primaryArtist,
            isRelatedArtist = true,
            limit = 10,
            nowMs = nowMs,
          )
        }
      }
    }

    // 3. Fallback / supplement with iTunes Search API if Deezer yielded too few tracks
    if (candidates.size < 12) {
      val searchTerm = listOfNotNull(primaryArtist, seedTrackTitle?.takeIf { candidates.isEmpty() })
        .joinToString(" ")
      candidates += fetchItunesTracks(
        term = searchTerm,
        seedArtist = primaryArtist,
        nowMs = nowMs,
      )
    }

    DiscoveryResult(
      candidates = candidates.distinctBy { it.trackKey },
      relatedArtists = relatedArtists.distinctBy { it.first },
      seedArtistNormalized = seedArtistNorm,
    )
  }

  private fun fetchDeezerArtistId(artistName: String): Long? {
    val encoded = URLEncoder.encode(artistName, "UTF-8")
    val json = getJson("https://api.deezer.com/search/artist?q=$encoded&limit=3") ?: return null
    val data = json.optJSONArray("data") ?: return null
    if (data.length() == 0) return null

    val targetNorm = TrackNormalizer.normalizeArtist(artistName)
    for (i in 0 until data.length()) {
      val obj = data.optJSONObject(i) ?: continue
      val name = obj.optString("name")
      if (TrackNormalizer.normalizeArtist(name) == targetNorm) {
        return obj.optLong("id").takeIf { it > 0L }
      }
    }
    return data.optJSONObject(0)?.optLong("id")?.takeIf { it > 0L }
  }

  private fun fetchDeezerRelatedArtists(artistId: Long, limit: Int): List<Pair<Long, String>> {
    val json = getJson("https://api.deezer.com/artist/$artistId/related?limit=$limit") ?: return emptyList()
    val data = json.optJSONArray("data") ?: return emptyList()
    val result = mutableListOf<Pair<Long, String>>()
    for (i in 0 until data.length()) {
      val obj = data.optJSONObject(i) ?: continue
      val id = obj.optLong("id")
      val name = obj.optString("name")
      if (id > 0L && name.isNotBlank()) {
        result += id to name
      }
    }
    return result
  }

  private fun fetchDeezerArtistTopTracks(
    artistId: Long,
    seedArtist: String,
    isRelatedArtist: Boolean,
    limit: Int,
    nowMs: Long,
  ): List<CandidateTrack> {
    val json = getJson("https://api.deezer.com/artist/$artistId/top?limit=$limit") ?: return emptyList()
    val data = json.optJSONArray("data") ?: return emptyList()
    return parseDeezerTrackArray(data, seedArtist, isRelatedArtist, nowMs)
  }

  private fun parseDeezerTrackArray(
    data: JSONArray,
    seedArtist: String,
    isRelatedArtist: Boolean,
    nowMs: Long,
  ): List<CandidateTrack> {
    val list = mutableListOf<CandidateTrack>()
    for (i in 0 until data.length()) {
      val obj = data.optJSONObject(i) ?: continue
      val title = obj.optString("title").trim()
      val artist = obj.optJSONObject("artist")?.optString("name")?.trim().orEmpty()
      if (title.isBlank() || artist.isBlank()) continue
      val album = obj.optJSONObject("album")?.optString("title")?.trim()?.takeIf { it.isNotEmpty() }
      val rank = obj.optLong("rank", 300_000L)
      val popularity = (rank.toDouble() / 1_000_000.0).coerceIn(0.1, 1.0)

      list += CandidateTrack(
        trackKey = TrackNormalizer.trackKey(title, artist),
        title = title,
        artist = artist,
        album = album,
        seedArtist = seedArtist,
        popularityScore = popularity,
        isRelatedArtist = isRelatedArtist,
        fetchedAtMs = nowMs,
      )
    }
    return list
  }

  private fun fetchItunesTracks(
    term: String,
    seedArtist: String,
    nowMs: Long,
  ): List<CandidateTrack> {
    val encoded = URLEncoder.encode(term, "UTF-8")
    val json = getJson("https://itunes.apple.com/search?term=$encoded&entity=song&limit=25") ?: return emptyList()
    val results = json.optJSONArray("results") ?: return emptyList()
    val list = mutableListOf<CandidateTrack>()
    for (i in 0 until results.length()) {
      val obj = results.optJSONObject(i) ?: continue
      val title = obj.optString("trackName").trim()
      val artist = obj.optString("artistName").trim()
      if (title.isBlank() || artist.isBlank()) continue
      val album = obj.optString("collectionName").trim().takeIf { it.isNotEmpty() }
      val isSameArtist = TrackNormalizer.normalizeArtist(artist) == TrackNormalizer.normalizeArtist(seedArtist)
      list += CandidateTrack(
        trackKey = TrackNormalizer.trackKey(title, artist),
        title = title,
        artist = artist,
        album = album,
        seedArtist = seedArtist,
        popularityScore = 0.65,
        isRelatedArtist = !isSameArtist,
        fetchedAtMs = nowMs,
      )
    }
    return list
  }

  private fun getJson(urlString: String): JSONObject? {
    return runCatching {
      val connection = (URL(urlString).openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = 5_000
        readTimeout = 5_000
        setRequestProperty("Accept", "application/json")
      }
      try {
        if (connection.responseCode !in 200..299) return@runCatching null
        val body = connection.inputStream.bufferedReader().use { it.readText() }
        JSONObject(body)
      } finally {
        connection.disconnect()
      }
    }.getOrNull()
  }
}
