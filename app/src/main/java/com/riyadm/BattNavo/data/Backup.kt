package com.riyadm.BattNavo.data

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.core.net.toUri
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.riyadm.BattNavo.App
import com.riyadm.BattNavo.BuildConfig
import com.riyadm.BattNavo.core.AppUsage
import com.riyadm.BattNavo.core.ChargerTest
import com.riyadm.BattNavo.core.Gap
import com.riyadm.BattNavo.core.Health
import com.riyadm.BattNavo.core.Sample
import com.riyadm.BattNavo.core.Session
import com.riyadm.BattNavo.core.Wear
import com.riyadm.BattNavo.monitor.Log
import java.io.IOException
import java.time.Instant
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
data class BackupFile(
    val format: Int = 1,
    val app: String = BuildConfig.VERSION_NAME,
    val createdAt: Long,
    val device: String = "",
    val settings: Settings,
    val sessions: List<Session>,
    val usage: List<AppUsage> = emptyList(),
    val gaps: List<Gap> = emptyList(),
    val samples: List<Sample> = emptyList(),
    val tests: List<ChargerTest> = emptyList(),
)

private val thisDevice get() = Build.MANUFACTURER + " " + Build.MODEL

data class Restored(val settings: Settings, val samePhone: Boolean, val sessions: Int)

class Backup(private val context: Context, private val db: BatteryDb) {
    private val dao = db.dao()

    suspend fun write(uri: Uri, settings: Settings, withSamples: Boolean) = withContext(Dispatchers.IO) {
        val file = BackupFile(
            createdAt = System.currentTimeMillis(),
            device = thisDevice,
            // Plug addresses can contain access tokens, so they never leave the phone.
            settings = settings.copy(plugOffUrl = "", plugOnUrl = "", plugNetwork = ""),
            sessions = dao.allSessions(),
            usage = dao.allUsage(),
            gaps = dao.allGaps(),
            tests = dao.allTests(),
            samples = if (withSamples) dao.allSamples() else emptyList(),
        )
        val bytes = AppJson.encodeToString(BackupFile.serializer(), file).encodeToByteArray()
        // "wt" truncates; without it a shorter backup leaves the tail of the old one behind.
        (context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open file")).use { it.write(bytes) }
    }

    /** Adds sessions that are not on this phone yet. Charges from another phone say nothing about this battery. */
    suspend fun restore(uri: Uri): Restored = withContext(Dispatchers.IO) {
        val text = (context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open file"))
            .use { it.readBytes().decodeToString() }
        val file = AppJson.decodeFromString(BackupFile.serializer(), text)
        val same = file.device.isEmpty() || file.device == thisDevice
        val count = db.withTransaction {
            val known = dao.startTimes().toHashSet()
            val fresh = file.sessions.filter { it.startTime !in known }
            val offset = dao.maxSessionId()
            val ids = fresh.withIndex().associate { (i, s) -> s.id to offset + i + 1 }
            dao.putSessions(fresh.map { it.copy(id = ids.getValue(it.id), open = false, excluded = it.excluded || !same && it.charging) })
            dao.putUsage(file.usage.mapNotNull { u -> ids[u.sessionId]?.let { u.copy(sessionId = it) } })
            dao.putSamples(file.samples.mapNotNull { x -> ids[x.sessionId]?.let { x.copy(id = 0, sessionId = it) } })
            val tested = dao.allTests().map { it.time }.toHashSet()
            dao.putTests(file.tests.filter { it.time !in tested }.map { it.copy(id = 0) })
            if (known.isEmpty()) dao.putGaps(file.gaps.map { it.copy(id = 0) })
            fresh.size
        }
        Restored(file.settings, same, count)
    }

    suspend fun exportSessionsCsv(uri: Uri, designMah: Double) = withContext(Dispatchers.IO) {
        write(uri) { out ->
            out.appendLine("type,start,end,start_level,end_level,screen_on_min,screen_off_awake_min,deep_sleep_min,gap_min,total_mah,screen_on_mah,screen_off_mah,energy_wh,avg_temp_c,max_temp_c,peak_ma,peak_w,wear_cycles,est_capacity_mah,charger,excluded")
            dao.allSessions().forEach { s ->
                fun min(ms: Long) = n(ms / 60_000.0, 1)
                out.appendLine(
                    listOf(
                        if (s.charging) "charge" else "discharge",
                        Instant.ofEpochMilli(s.startTime), Instant.ofEpochMilli(s.endTime), s.startLevel, s.endLevel,
                        min(s.onMs), min(s.awakeMs), min(s.sleepMs), min(s.gapMs),
                        n(s.totalMah, 1), n(s.onMah, 1), n(s.offMah, 1), n(s.energyMwh / 1000, 3),
                        n(s.avgTempC.toDouble(), 1), n(s.maxTempC.toDouble(), 1), n(s.peakMa, 0), n(s.peakMw / 1000, 2),
                        if (s.charging) n(Wear.of(s, designMah), 4) else "",
                        Health.capacityOf(s)?.takeIf { s.charging || s.counted }?.let { n(it, 0) } ?: "",
                        csvText(s.charger), s.excluded,
                    ).joinToString(","),
                )
            }
        }
    }

    suspend fun exportSamplesCsv(uri: Uri) = withContext(Dispatchers.IO) {
        write(uri) { out ->
            out.appendLine("time,session,level,current_ma,voltage_mv,power_w,temp_c,screen_on,charging,deep_sleep_s")
            var after = 0L
            while (true) {
                val page = dao.samplesPage(after, 2_000)
                if (page.isEmpty()) break
                page.forEach { x ->
                    out.appendLine(
                        listOf(
                            Instant.ofEpochMilli(x.time), x.sessionId, x.level, x.currentMa?.let { n(it, 0) } ?: "", x.voltageMv,
                            x.powerW?.let { n(it, 3) } ?: "", n(x.tempC.toDouble(), 1), x.screenOn, x.charging, x.sleepMs / 1000,
                        ).joinToString(","),
                    )
                }
                after = page.last().id
            }
        }
    }

    private suspend fun write(uri: Uri, body: suspend (Appendable) -> Unit) {
        val stream = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open file")
        stream.bufferedWriter().use { body(it) }
    }

    private fun n(v: Double, digits: Int) = String.format(Locale.US, "%.${digits}f", v)

    companion object {
        /** Quotes text and defuses values a spreadsheet would run as a formula. */
        fun csvText(v: String?): String {
            if (v.isNullOrEmpty()) return ""
            val safe = if (v.first() in "=+-@\t\r") "'$v" else v
            return "\"" + safe.replace("\"", "\"\"") + "\""
        }
    }
}

class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        val settings = app.settings.data.first()
        if (settings.backupUri.isEmpty()) return Result.success()
        return try {
            app.backup.write(settings.backupUri.toUri(), settings, settings.backupSamples)
            app.settings.updateData { it.copy(lastBackup = System.currentTimeMillis()) }
            Result.success()
        } catch (e: IOException) {
            Log.w("Backup failed", e)
            Result.retry()
        } catch (e: SecurityException) {
            // The folder was removed or access revoked; retrying cannot help.
            Log.w("Backup location lost", e)
            Result.failure()
        }
    }

    companion object {
        private const val NAME = "backup"

        fun schedule(context: Context, s: Settings) {
            val wm = WorkManager.getInstance(context)
            if (s.backupUri.isEmpty()) {
                wm.cancelUniqueWork(NAME)
                return
            }
            val days = if (s.backupEvery == BackupEvery.DAILY) 1L else 7L
            val net = if (s.backupUnmetered) NetworkType.UNMETERED else NetworkType.NOT_REQUIRED
            val request = PeriodicWorkRequestBuilder<BackupWorker>(days, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(net).build())
                .build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
