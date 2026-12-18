package com.audi.recommendation

/**
 * Pure normalization helpers to deduplicate tracks across different album editions,
 * featured-artist formatting, and movie soundtrack suffixes (e.g. "(From \"Beast\")").
 */
object TrackNormalizer {

  private val BRACKET_SUFFIX_REGEX = Regex("\\s*[\\(\\[].*?[\\)\\]]")
  private val DASH_FROM_REGEX = Regex("\\s*-\\s*(from|remastered|single|radio edit|live).*$", RegexOption.IGNORE_CASE)
  private val NON_ALNUM_REGEX = Regex("[^a-z0-9\\s]")
  private val MULTI_SPACE_REGEX = Regex("\\s+")
  private val ARTIST_SPLIT_REGEX = Regex("\\s*(?:,|&|/|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bx\\b)\\s*", RegexOption.IGNORE_CASE)

  private val NOISE_TOKENS = listOf(
    "karaoke",
    "instrumental",
    "slowed",
    "reverb",
    "8d audio",
    "ringtone",
    "sped up",
    "cover version",
    "tribute",
  )

  fun normalizeTitle(title: String): String {
    val cleaned = title
      .replace(BRACKET_SUFFIX_REGEX, " ")
      .replace(DASH_FROM_REGEX, " ")
      .lowercase()
      .replace(NON_ALNUM_REGEX, " ")
      .replace(MULTI_SPACE_REGEX, " ")
      .trim()
    return cleaned.ifEmpty { title.trim().lowercase() }
  }

  fun extractPrimaryArtist(artist: String): String {
    val first = artist.split(ARTIST_SPLIT_REGEX).firstOrNull()?.trim().orEmpty()
    return first.ifEmpty { artist.trim() }
  }

  fun extractAllArtists(artist: String): List<String> =
    artist.split(ARTIST_SPLIT_REGEX)
      .map { it.trim() }
      .filter { it.isNotEmpty() }
      .distinct()

  fun normalizeArtist(artist: String): String {
    val primary = extractPrimaryArtist(artist)
    val cleaned = primary
      .lowercase()
      .replace(NON_ALNUM_REGEX, " ")
      .replace(MULTI_SPACE_REGEX, " ")
      .trim()
    return cleaned.ifEmpty { primary.lowercase() }
  }

  fun normalizeAlbum(album: String?): String? {
    val raw = album?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return raw
      .replace(BRACKET_SUFFIX_REGEX, " ")
      .lowercase()
      .replace(NON_ALNUM_REGEX, " ")
      .replace(MULTI_SPACE_REGEX, " ")
      .trim()
      .takeIf { it.isNotEmpty() }
  }

  fun trackKey(title: String, artist: String): String =
    "${normalizeTitle(title)}|${normalizeArtist(artist)}"

  fun isNoiseVariant(title: String): Boolean {
    val lower = title.lowercase()
    return NOISE_TOKENS.any { lower.contains(it) }
  }
}
