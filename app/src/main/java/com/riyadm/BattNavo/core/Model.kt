package com.riyadm.BattNavo.core

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

enum class Plug { NONE, AC, USB, WIRELESS, DOCK, OTHER }

/** One reading of the battery. Current is already calibrated: positive flows into the battery. */
data class Snapshot(
    val wallMs: Long,
    /** Time since boot including deep sleep. */
    val elapsedMs: Long,
    /** Time since boot excluding deep sleep. */
    val uptimeMs: Long,
    val level: Int,
    val rawCurrent: Long? = null,
    val currentMa: Double? = null,
    val voltageMv: Int = 0,
    val tempC: Float = 0f,
    val counterMah: Double? = null,
    val plug: Plug = Plug.NONE,
    val full: Boolean = false,
    val screenOn: Boolean = true,
    val cycleCount: Int? = null,
    val healthCode: Int = 0,
    val technology: String? = null,
    /** Plugged in, but the phone says it is not charging: it holds a limit of its own, or is too hot or cold. */
    val paused: Boolean = false,
) {
    val charging: Boolean get() = plug != Plug.NONE
    val powerW: Double? get() = currentMa?.let { it * voltageMv / 1_000_000.0 }
}

/**
 * One uninterrupted stretch of charging or discharging.
 * "Awake" and "sleep" both describe screen-off time; "gap" is time the monitor was not running.
 */
@Serializable
@Entity(tableName = "sessions", indices = [Index("startTime"), Index("charging")])
data class Session(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val charging: Boolean,
    val startTime: Long,
    val endTime: Long,
    val open: Boolean = true,
    val startLevel: Int,
    val endLevel: Int,
    val onMs: Long = 0,
    val awakeMs: Long = 0,
    val sleepMs: Long = 0,
    val gapMs: Long = 0,
    val onMah: Double = 0.0,
    val awakeMah: Double = 0.0,
    val sleepMah: Double = 0.0,
    val gapMah: Double = 0.0,
    val onPct: Double = 0.0,
    val awakePct: Double = 0.0,
    val sleepPct: Double = 0.0,
    val gapPct: Double = 0.0,
    val energyMwh: Double = 0.0,
    val minTempC: Float = 0f,
    val maxTempC: Float = 0f,
    val tempMsSum: Double = 0.0,
    val peakMa: Double = 0.0,
    val peakMw: Double = 0.0,
    val plug: String = Plug.NONE.name,
    val charger: String? = null,
    val fullTime: Long? = null,
    val excluded: Boolean = false,
    val measured: Boolean = false,
    val gaps: Int = 0,
    /** Every bit of this session came from a precise hardware counter. */
    @ColumnInfo(defaultValue = "0") val counted: Boolean = false,
    /** Level and charge so far at the first and the last moment the level changed. */
    val edgeLevel0: Int? = null,
    val edgeMah0: Double? = null,
    val edgeLevel1: Int? = null,
    val edgeMah1: Double? = null,
    /** What the counter itself said at the last change, and once the battery was really full. */
    val edgeCounter: Double? = null,
    val fullCounter: Double? = null,
    /** Charge for each single percent between the two edges, in 0.1 mAh, comma separated. */
    val steps: String? = null,
) {
    val offMs get() = awakeMs + sleepMs
    val activeMs get() = onMs + offMs
    val offMah get() = awakeMah + sleepMah
    val offPct get() = awakePct + sleepPct
    val totalMah get() = onMah + awakeMah + sleepMah + gapMah
    val levelDelta get() = if (charging) endLevel - startLevel else startLevel - endLevel
    val avgTempC get() = if (activeMs > 0) (tempMsSum / activeMs).toFloat() else maxTempC
    val sleepShare get() = if (offMs > 0) sleepMs.toDouble() / offMs else 0.0
    /** Useful time: waiting on the charger, once full or at the phone's own limit, does not count. */
    val spanMs get() = if (charging) activeMs + gapMs else endTime - startTime
}

@Serializable
@Entity(tableName = "samples", indices = [Index("time"), Index("sessionId")])
data class Sample(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val time: Long,
    val level: Int,
    val currentMa: Double?,
    val voltageMv: Int,
    val tempC: Float,
    val screenOn: Boolean,
    val charging: Boolean,
    /** Deep sleep accumulated since the previous sample. */
    val sleepMs: Long,
) {
    val powerW: Double? get() = currentMa?.let { it * voltageMv / 1_000_000.0 }
}

@Serializable
@Entity(tableName = "app_usage", primaryKeys = ["sessionId", "pkg"], indices = [Index("pkg")])
data class AppUsage(
    val sessionId: Long,
    val pkg: String,
    val foregroundMs: Long,
    val mah: Double,
)

@Serializable
@Entity(tableName = "gaps", indices = [Index("start")])
data class Gap(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val start: Long,
    val end: Long,
    val reason: String,
)
