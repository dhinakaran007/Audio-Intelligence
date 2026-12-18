package com.audi.data.db

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.audi.model.CandidateTrack
import com.audi.model.PlayOutcome
import com.audi.model.TrackPlayEvent

/**
 * Local SQLite database storing listening history (completions, skips, explicit feedback),
 * discovered candidate tracks, and related-artist graph edges for ranking.
 */
class AudIDatabaseHelper(context: Context) :
  SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

  override fun onCreate(db: SQLiteDatabase) {
    db.execSQL(
      """
      CREATE TABLE $TABLE_PLAY_HISTORY (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        track_key TEXT NOT NULL,
        title TEXT NOT NULL,
        artist TEXT NOT NULL,
        album TEXT,
        source_app TEXT NOT NULL,
        duration_ms INTEGER NOT NULL,
        listened_ms INTEGER NOT NULL,
        completion_ratio REAL NOT NULL,
        outcome TEXT NOT NULL,
        signal_weight REAL NOT NULL,
        played_at_ms INTEGER NOT NULL
      )
      """.trimIndent(),
    )
    db.execSQL(
      "CREATE INDEX idx_play_history_time ON $TABLE_PLAY_HISTORY(played_at_ms DESC)",
    )
    db.execSQL(
      "CREATE INDEX idx_play_history_key ON $TABLE_PLAY_HISTORY(track_key)",
    )

    db.execSQL(
      """
      CREATE TABLE $TABLE_CANDIDATE_TRACKS (
        track_key TEXT PRIMARY KEY,
        title TEXT NOT NULL,
        artist TEXT NOT NULL,
        album TEXT,
        seed_artist TEXT NOT NULL,
        popularity_score REAL NOT NULL,
        is_related_artist INTEGER NOT NULL,
        fetched_at_ms INTEGER NOT NULL
      )
      """.trimIndent(),
    )

    db.execSQL(
      """
      CREATE TABLE $TABLE_ARTIST_RELATIONS (
        source_artist TEXT NOT NULL,
        related_artist TEXT NOT NULL,
        similarity_score REAL NOT NULL,
        updated_at_ms INTEGER NOT NULL,
        PRIMARY KEY (source_artist, related_artist)
      )
      """.trimIndent(),
    )
  }

  override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
    db.execSQL("DROP TABLE IF EXISTS $TABLE_PLAY_HISTORY")
    db.execSQL("DROP TABLE IF EXISTS $TABLE_CANDIDATE_TRACKS")
    db.execSQL("DROP TABLE IF EXISTS $TABLE_ARTIST_RELATIONS")
    onCreate(db)
  }

  fun insertPlayEvent(event: TrackPlayEvent): Long {
    val values = ContentValues().apply {
      put("track_key", event.trackKey)
      put("title", event.title)
      put("artist", event.artist)
      put("album", event.album)
      put("source_app", event.sourceApp)
      put("duration_ms", event.durationMs)
      put("listened_ms", event.listenedMs)
      put("completion_ratio", event.completionRatio)
      put("outcome", event.outcome.name)
      put("signal_weight", event.signalWeight)
      put("played_at_ms", event.playedAtMs)
    }
    return writableDatabase.insert(TABLE_PLAY_HISTORY, null, values)
  }

  fun getRecentPlayEvents(limit: Int = 250): List<TrackPlayEvent> {
    val result = mutableListOf<TrackPlayEvent>()
    val cursor = readableDatabase.query(
      TABLE_PLAY_HISTORY,
      null,
      null,
      null,
      null,
      null,
      "played_at_ms DESC",
      limit.toString(),
    )
    cursor.use { c ->
      val idxId = c.getColumnIndexOrThrow("id")
      val idxKey = c.getColumnIndexOrThrow("track_key")
      val idxTitle = c.getColumnIndexOrThrow("title")
      val idxArtist = c.getColumnIndexOrThrow("artist")
      val idxAlbum = c.getColumnIndexOrThrow("album")
      val idxSource = c.getColumnIndexOrThrow("source_app")
      val idxDuration = c.getColumnIndexOrThrow("duration_ms")
      val idxListened = c.getColumnIndexOrThrow("listened_ms")
      val idxRatio = c.getColumnIndexOrThrow("completion_ratio")
      val idxOutcome = c.getColumnIndexOrThrow("outcome")
      val idxWeight = c.getColumnIndexOrThrow("signal_weight")
      val idxPlayedAt = c.getColumnIndexOrThrow("played_at_ms")

      while (c.moveToNext()) {
        val outcome = runCatching { PlayOutcome.valueOf(c.getString(idxOutcome)) }
          .getOrDefault(PlayOutcome.PARTIAL)
        result.add(
          TrackPlayEvent(
            id = c.getLong(idxId),
            trackKey = c.getString(idxKey),
            title = c.getString(idxTitle),
            artist = c.getString(idxArtist),
            album = c.getString(idxAlbum),
            sourceApp = c.getString(idxSource),
            durationMs = c.getLong(idxDuration),
            listenedMs = c.getLong(idxListened),
            completionRatio = c.getFloat(idxRatio),
            outcome = outcome,
            signalWeight = c.getDouble(idxWeight),
            playedAtMs = c.getLong(idxPlayedAt),
          ),
        )
      }
    }
    return result
  }

  fun upsertCandidates(candidates: List<CandidateTrack>) {
    if (candidates.isEmpty()) return
    val db = writableDatabase
    db.beginTransaction()
    try {
      for (candidate in candidates) {
        val values = ContentValues().apply {
          put("track_key", candidate.trackKey)
          put("title", candidate.title)
          put("artist", candidate.artist)
          put("album", candidate.album)
          put("seed_artist", candidate.seedArtist)
          put("popularity_score", candidate.popularityScore)
          put("is_related_artist", if (candidate.isRelatedArtist) 1 else 0)
          put("fetched_at_ms", candidate.fetchedAtMs)
        }
        db.insertWithOnConflict(
          TABLE_CANDIDATE_TRACKS,
          null,
          values,
          SQLiteDatabase.CONFLICT_REPLACE,
        )
      }
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
  }

  fun getAllCandidates(limit: Int = 300): List<CandidateTrack> {
    val result = mutableListOf<CandidateTrack>()
    val cursor = readableDatabase.query(
      TABLE_CANDIDATE_TRACKS,
      null,
      null,
      null,
      null,
      null,
      "fetched_at_ms DESC, popularity_score DESC",
      limit.toString(),
    )
    cursor.use { c ->
      val idxKey = c.getColumnIndexOrThrow("track_key")
      val idxTitle = c.getColumnIndexOrThrow("title")
      val idxArtist = c.getColumnIndexOrThrow("artist")
      val idxAlbum = c.getColumnIndexOrThrow("album")
      val idxSeed = c.getColumnIndexOrThrow("seed_artist")
      val idxPop = c.getColumnIndexOrThrow("popularity_score")
      val idxRel = c.getColumnIndexOrThrow("is_related_artist")
      val idxFetched = c.getColumnIndexOrThrow("fetched_at_ms")

      while (c.moveToNext()) {
        result.add(
          CandidateTrack(
            trackKey = c.getString(idxKey),
            title = c.getString(idxTitle),
            artist = c.getString(idxArtist),
            album = c.getString(idxAlbum),
            seedArtist = c.getString(idxSeed),
            popularityScore = c.getDouble(idxPop),
            isRelatedArtist = c.getInt(idxRel) == 1,
            fetchedAtMs = c.getLong(idxFetched),
          ),
        )
      }
    }
    return result
  }

  fun upsertArtistRelations(
    sourceArtistNormalized: String,
    relations: List<Pair<String, Double>>,
    updatedAtMs: Long,
  ) {
    if (relations.isEmpty()) return
    val db = writableDatabase
    db.beginTransaction()
    try {
      for ((relatedArtistNormalized, score) in relations) {
        val values = ContentValues().apply {
          put("source_artist", sourceArtistNormalized)
          put("related_artist", relatedArtistNormalized)
          put("similarity_score", score)
          put("updated_at_ms", updatedAtMs)
        }
        db.insertWithOnConflict(
          TABLE_ARTIST_RELATIONS,
          null,
          values,
          SQLiteDatabase.CONFLICT_REPLACE,
        )
      }
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
  }

  fun getArtistRelations(): Map<String, Map<String, Double>> {
    val map = mutableMapOf<String, MutableMap<String, Double>>()
    val cursor = readableDatabase.query(
      TABLE_ARTIST_RELATIONS,
      null,
      null,
      null,
      null,
      null,
      null,
    )
    cursor.use { c ->
      val idxSource = c.getColumnIndexOrThrow("source_artist")
      val idxRelated = c.getColumnIndexOrThrow("related_artist")
      val idxScore = c.getColumnIndexOrThrow("similarity_score")
      while (c.moveToNext()) {
        val src = c.getString(idxSource)
        val rel = c.getString(idxRelated)
        val score = c.getDouble(idxScore)
        map.getOrPut(src) { mutableMapOf() }[rel] = score
      }
    }
    return map
  }

  fun clearHistoryAndCache() {
    writableDatabase.apply {
      delete(TABLE_PLAY_HISTORY, null, null)
      delete(TABLE_CANDIDATE_TRACKS, null, null)
      delete(TABLE_ARTIST_RELATIONS, null, null)
    }
  }

  companion object {
    private const val DB_NAME = "audi_taste.db"
    private const val DB_VERSION = 1
    private const val TABLE_PLAY_HISTORY = "play_history"
    private const val TABLE_CANDIDATE_TRACKS = "candidate_tracks"
    private const val TABLE_ARTIST_RELATIONS = "artist_relations"
  }
}
