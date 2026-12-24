package dev.glowcow.altairgnss.recording

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackDao {
    @Query("SELECT * FROM tracks ORDER BY startedAt DESC")
    fun observeTracks(): Flow<List<Track>>

    @Query("SELECT * FROM tracks WHERE id = :id")
    fun observeTrack(id: Long): Flow<Track?>

    @Query("SELECT * FROM tracks WHERE endedAt IS NULL ORDER BY startedAt DESC LIMIT 1")
    fun observeActive(): Flow<Track?>

    @Query("SELECT * FROM tracks WHERE endedAt IS NULL ORDER BY startedAt DESC LIMIT 1")
    suspend fun active(): Track?

    @Query("SELECT * FROM tracks WHERE endedAt IS NOT NULL ORDER BY startedAt")
    suspend fun finished(): List<Track>

    @Query("SELECT * FROM tracks WHERE startedAt = :startedAt LIMIT 1")
    suspend fun startedAt(startedAt: Long): Track?

    @Insert
    suspend fun insert(track: Track): Long

    @Query("UPDATE tracks SET endedAt = :at WHERE id = :id")
    suspend fun close(id: Long, at: Long)

    @Query("UPDATE tracks SET startedAt = :at WHERE id = :id")
    suspend fun setStartedAt(id: Long, at: Long)

    @Query("UPDATE tracks SET zeroAltitude = :altitude WHERE id = :id")
    suspend fun setZero(id: Long, altitude: Double?)

    @Query("UPDATE tracks SET activity = :activity WHERE id = :id")
    suspend fun setActivity(id: Long, activity: String)

    @Query("SELECT * FROM tracks WHERE place IS NULL AND geotag AND endedAt IS NOT NULL")
    suspend fun unplaced(): List<Track>

    @Query("UPDATE tracks SET place = :place WHERE id = :id")
    suspend fun setPlace(id: Long, place: String)

    @Query("DELETE FROM tracks WHERE id = :id")
    suspend fun delete(id: Long)

    @Insert
    suspend fun insert(point: Point)

    @Insert
    suspend fun insertAll(points: List<Point>)

    /** Adds a whole recording, in place of the one with the id [replaced] if there is one: all of it or nothing. */
    @Transaction
    suspend fun put(replaced: Long?, track: Track, points: List<Point>, marks: List<Mark>) {
        replaced?.let { delete(it) }
        val id = insert(track)
        points.chunked(BATCH).forEach { batch -> insertAll(batch.map { it.copy(trackId = id) }) }
        insertMarks(marks.map { it.copy(trackId = id) })
    }

    @Query("SELECT * FROM points WHERE trackId = :trackId ORDER BY timeMs")
    fun observePoints(trackId: Long): Flow<List<Point>>

    @Query("SELECT * FROM points WHERE trackId = :trackId ORDER BY timeMs")
    suspend fun points(trackId: Long): List<Point>

    @Query("SELECT * FROM points WHERE trackId = :trackId AND latitude IS NOT NULL ORDER BY timeMs LIMIT 1")
    suspend fun firstPlaced(trackId: Long): Point?

    @Query("SELECT MAX(timeMs) FROM points WHERE trackId = :trackId")
    suspend fun lastPointTime(trackId: Long): Long?

    @Insert
    suspend fun insert(mark: Mark): Long

    @Insert
    suspend fun insertMarks(marks: List<Mark>)

    @Query("SELECT * FROM marks WHERE trackId = :trackId ORDER BY timeMs")
    fun observeMarks(trackId: Long): Flow<List<Mark>>

    @Query("SELECT * FROM marks WHERE trackId = :trackId ORDER BY timeMs")
    suspend fun marks(trackId: Long): List<Mark>

    @Query("UPDATE marks SET label = :label WHERE id = :id")
    suspend fun setMarkLabel(id: Long, label: String)

    @Query("DELETE FROM marks WHERE id = :id")
    suspend fun deleteMark(id: Long)
}

private const val BATCH = 1_000
