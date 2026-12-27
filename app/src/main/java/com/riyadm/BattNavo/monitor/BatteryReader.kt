package com.riyadm.BattNavo.monitor

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import com.riyadm.BattNavo.core.Plug
import com.riyadm.BattNavo.core.Snapshot
import com.riyadm.BattNavo.core.calibrated
import com.riyadm.BattNavo.data.Settings
import java.io.File

/** Facts the system may expose about the battery itself. Every field is null when the phone hides it. */
data class BatteryFacts(
    val cycleCount: Int?,
    val healthPercent: Int?,
    val manufactured: Long?,
    val firstUsed: Long?,
    val technology: String?,
    val healthCode: Int,
    val chargeCounterMah: Double?,
    val needsGrant: Boolean,
)

class BatteryReader(private val context: Context) {
    private val bm = context.getSystemService(BatteryManager::class.java)
    private val pm = context.getSystemService(PowerManager::class.java)
    private val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)

    /** The battery broadcast is sticky, so asking for it works even when a phone drops the live events. */
    private fun sticky(): Intent? = context.registerReceiver(null, filter)

    fun rawCurrent(): Long? {
        val v = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        if (v != Int.MIN_VALUE && v != 0) return v.toLong()
        val avg = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
        if (avg != Int.MIN_VALUE && avg != 0) return avg.toLong()
        return readSysfs() ?: if (v == 0) 0L else null
    }

    private var sysfsDead = false

    /** Older phones that lack the API still publish the value here; newer ones deny access. */
    private fun readSysfs(): Long? {
        if (sysfsDead) return null
        val v = runCatching { File("/sys/class/power_supply/battery/current_now").readText().trim().toLong() }.getOrNull()
        if (v == null) sysfsDead = true
        return v
    }

    fun read(s: Settings): Snapshot {
        val i = sticky()
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.takeIf { it > 0 } ?: 100
        val rawLevel = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val level = if (rawLevel >= 0) rawLevel * 100 / scale else bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN) ?: BatteryManager.BATTERY_STATUS_UNKNOWN
        val plug = when (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) {
            0 -> Plug.NONE
            BatteryManager.BATTERY_PLUGGED_AC -> Plug.AC
            BatteryManager.BATTERY_PLUGGED_USB -> Plug.USB
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> Plug.WIRELESS
            BatteryManager.BATTERY_PLUGGED_DOCK -> Plug.DOCK
            else -> Plug.OTHER
        }
        val raw = rawCurrent()
        val unit = s.currentUnit
        val cells = if (s.dualCell) 2 else 1
        val ma = if (raw == null || unit == null || s.sensorMissing) null
        else calibrated(raw, unit, s.currentSign, cells, plug != Plug.NONE)
        return Snapshot(
            wallMs = System.currentTimeMillis(),
            elapsedMs = SystemClock.elapsedRealtime(),
            uptimeMs = SystemClock.uptimeMillis(),
            level = level.coerceIn(0, 100),
            rawCurrent = raw,
            currentMa = ma,
            voltageMv = voltage(i?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0, s.seriesCells),
            tempC = (i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f,
            counterMah = counter()?.times(cells),
            plug = plug,
            full = status == BatteryManager.BATTERY_STATUS_FULL,
            screenOn = pm.isInteractive,
            cycleCount = cycles(i),
            healthCode = i?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0) ?: 0,
            technology = i?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)?.takeIf { it.isNotBlank() },
            // Some phones report this state while charging; a real current proves them wrong.
            paused = plug != Plug.NONE && status == BatteryManager.BATTERY_STATUS_NOT_CHARGING && (ma ?: 0.0) < 150,
        )
    }

    /** Millivolts is the documented unit; a few phones send volts or microvolts. */
    private fun voltage(v: Int, series: Boolean): Int {
        val mv = when {
            v in 1..20 -> v * 1000
            v > 100_000 -> v / 1000
            else -> v
        }
        return if (series) mv / 2 else mv
    }

    private fun counter(): Double? {
        val v = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        return if (v == Int.MIN_VALUE || v <= 0) null else v / 1000.0
    }

    private fun cycles(i: Intent?): Int? =
        if (Build.VERSION.SDK_INT >= 34) i?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1)?.takeIf { it > 0 } else null

    /** Android's own idea of when charging finishes; it knows about charge curves the app cannot see. */
    fun systemChargeTime(): Long? =
        if (Build.VERSION.SDK_INT >= 28) bm.computeChargeTimeRemaining().takeIf { it > 0 } else null

    fun facts(dualCell: Boolean): BatteryFacts {
        val i = sticky()
        var denied = false
        fun prop(id: Int): Long? = try {
            bm.getLongProperty(id).takeIf { it != Long.MIN_VALUE && it > 0 }
        } catch (_: SecurityException) {
            denied = true
            null
        } catch (_: RuntimeException) {
            null
        }
        val modern = Build.VERSION.SDK_INT >= 34
        val made = if (modern) prop(PROP_MANUFACTURING_DATE) else null
        val used = if (modern) prop(PROP_FIRST_USAGE_DATE) else null
        val soh = if (modern) prop(PROP_STATE_OF_HEALTH)?.toInt()?.takeIf { it in 1..100 } else null
        return BatteryFacts(
            cycleCount = cycles(i),
            healthPercent = soh,
            manufactured = made?.times(1000),
            firstUsed = used?.times(1000),
            technology = i?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)?.takeIf { it.isNotBlank() },
            healthCode = i?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0) ?: 0,
            chargeCounterMah = counter()?.times(if (dualCell) 2 else 1),
            needsGrant = denied,
        )
    }

    /**
     * Best guess for when this phone was set up: nothing the user installed can be older.
     * Restoring onto a new phone installs everything again, so the date starts over there as it should.
     */
    fun setUpAround(): Long? = runCatching {
        context.packageManager.getInstalledPackages(0)
            .filter { (it.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM == 0 }
            .minOfOrNull { it.firstInstallTime }?.takeIf { it > 1_262_304_000_000 }
    }.getOrNull()

    /** Capacity the manufacturer built into the phone's power profile, or null when it looks like a placeholder. */
    @SuppressLint("PrivateApi")
    fun designCapacity(): Int? = runCatching {
        val cls = Class.forName("com.android.internal.os.PowerProfile")
        val profile = cls.getConstructor(Context::class.java).newInstance(context)
        (cls.getMethod("getBatteryCapacity").invoke(profile) as Double).toInt()
    }.getOrNull()?.takeIf { it in 1001..40_000 }

    private companion object {
        // Not in the public SDK; reading them needs BATTERY_STATS, which a user can grant over adb.
        const val PROP_MANUFACTURING_DATE = 7
        const val PROP_FIRST_USAGE_DATE = 8
        const val PROP_STATE_OF_HEALTH = 10
    }
}
