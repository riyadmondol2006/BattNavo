package com.riyadm.BattNavo.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import com.riyadm.BattNavo.core.AppUsage
import com.riyadm.BattNavo.core.ChargerTest
import com.riyadm.BattNavo.core.Gap
import com.riyadm.BattNavo.core.Sample
import com.riyadm.BattNavo.core.Session
import kotlinx.coroutines.flow.Flow

data class AppTotal(val pkg: String, val foregroundMs: Long, val mah: Double)

@Dao
interface BatteryDao {
    @Insert suspend fun insert(s: Session): Long
    @Update suspend fun update(s: Session)
    @Query("SELECT * FROM sessions WHERE open = 1 ORDER BY id DESC") suspend fun openSessions(): List<Session>
    @Query("SELECT * FROM sessions WHERE id = :id") fun session(id: Long): Flow<Session?>
    @Query("SELECT * FROM sessions ORDER BY startTime") fun sessionsFlow(): Flow<List<Session>>
    @Query("SELECT * FROM sessions ORDER BY startTime DESC") fun sessions(): Flow<List<Session>>
    @Query("SELECT * FROM sessions ORDER BY startTime") suspend fun allSessions(): List<Session>
    @Query("SELECT * FROM sessions WHERE charging = 0 AND endTime >= :since") suspend fun dischargesSince(since: Long): List<Session>
    @Query("SELECT * FROM sessions WHERE charging = 1 ORDER BY startTime") fun chargesFlow(): Flow<List<Session>>
    @Query("UPDATE sessions SET excluded = :excluded WHERE id = :id") suspend fun setExcluded(id: Long, excluded: Boolean)
    @Query("UPDATE sessions SET charger = :name WHERE id = :id") suspend fun setCharger(id: Long, name: String?)
    @Query("SELECT DISTINCT charger FROM sessions WHERE charger IS NOT NULL ORDER BY charger") fun chargers(): Flow<List<String>>
    @Query("DELETE FROM sessions WHERE id = :id") suspend fun deleteSession(id: Long)

    @Insert suspend fun insert(s: Sample)
    @Query("SELECT * FROM samples WHERE sessionId = :id ORDER BY time") fun samplesOf(id: Long): Flow<List<Sample>>
    @Query("SELECT * FROM samples WHERE time >= :since ORDER BY time") suspend fun samplesSince(since: Long): List<Sample>
    @Query("SELECT * FROM samples WHERE time >= :since ORDER BY time") fun samplesFlow(since: Long): Flow<List<Sample>>
    @Query("SELECT * FROM samples ORDER BY time") suspend fun allSamples(): List<Sample>
    @Query("SELECT * FROM samples WHERE id > :after ORDER BY id LIMIT :limit") suspend fun samplesPage(after: Long, limit: Int): List<Sample>
    @Query("UPDATE samples SET time = time + :shift WHERE sessionId = :id") suspend fun shiftSamples(id: Long, shift: Long)
    @Query("DELETE FROM samples WHERE time < :before") suspend fun pruneSamples(before: Long)
    @Query("DELETE FROM samples WHERE sessionId = :id") suspend fun deleteSamplesOf(id: Long)

    @Query("INSERT OR REPLACE INTO app_usage(sessionId, pkg, foregroundMs, mah) VALUES (:session, :pkg, COALESCE((SELECT foregroundMs FROM app_usage WHERE sessionId = :session AND pkg = :pkg), 0) + :ms, COALESCE((SELECT mah FROM app_usage WHERE sessionId = :session AND pkg = :pkg), 0) + :mah)")
    suspend fun addUsage(session: Long, pkg: String, ms: Long, mah: Double)
    @Query("SELECT pkg, SUM(foregroundMs) AS foregroundMs, SUM(mah) AS mah FROM app_usage WHERE sessionId = :id GROUP BY pkg") fun usageOf(id: Long): Flow<List<AppTotal>>
    @Query("SELECT u.pkg AS pkg, SUM(u.foregroundMs) AS foregroundMs, SUM(u.mah) AS mah FROM app_usage u JOIN sessions s ON s.id = u.sessionId WHERE s.endTime >= :since GROUP BY u.pkg") fun usageSince(since: Long): Flow<List<AppTotal>>
    @Query("SELECT * FROM app_usage") suspend fun allUsage(): List<AppUsage>
    @Query("DELETE FROM app_usage WHERE sessionId = :id") suspend fun deleteUsageOf(id: Long)

    @Insert suspend fun insert(g: Gap)
    @Query("SELECT * FROM gaps ORDER BY start DESC LIMIT 1") fun lastGap(): Flow<Gap?>
    @Query("SELECT * FROM gaps ORDER BY start") suspend fun allGaps(): List<Gap>

    @Insert suspend fun insert(t: ChargerTest)
    @Query("SELECT * FROM charger_tests ORDER BY time DESC") fun tests(): Flow<List<ChargerTest>>
    @Query("SELECT * FROM charger_tests ORDER BY time") suspend fun allTests(): List<ChargerTest>
    @Query("DELETE FROM charger_tests WHERE id = :id") suspend fun deleteTest(id: Long)
    @Insert suspend fun putTests(l: List<ChargerTest>)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putSessions(l: List<Session>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putSamples(l: List<Sample>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putUsage(l: List<AppUsage>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putGaps(l: List<Gap>)
    @Query("SELECT COALESCE(MAX(id), 0) FROM sessions") suspend fun maxSessionId(): Long
    @Query("SELECT startTime FROM sessions") suspend fun startTimes(): List<Long>
    @Query("DELETE FROM sessions") suspend fun clearSessions()
    @Query("DELETE FROM samples") suspend fun clearSamples()
    @Query("DELETE FROM app_usage") suspend fun clearUsage()
    @Query("DELETE FROM gaps") suspend fun clearGaps()

    @Transaction
    suspend fun remove(id: Long) {
        deleteSamplesOf(id)
        deleteUsageOf(id)
        deleteSession(id)
    }

    @Transaction
    suspend fun clearAll() {
        clearSamples(); clearUsage(); clearGaps(); clearSessions()
    }
}

@Database(entities = [Session::class, Sample::class, AppUsage::class, Gap::class, ChargerTest::class], version = 2, autoMigrations = [AutoMigration(from = 1, to = 2)])
abstract class BatteryDb : RoomDatabase() {
    abstract fun dao(): BatteryDao

    companion object {
        fun open(context: Context) = Room.databaseBuilder(context, BatteryDb::class.java, "battery.db").build()
    }
}
