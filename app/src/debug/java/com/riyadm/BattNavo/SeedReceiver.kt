package com.riyadm.BattNavo

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.riyadm.BattNavo.core.AppUsage
import com.riyadm.BattNavo.core.Plug
import com.riyadm.BattNavo.core.Sample
import com.riyadm.BattNavo.core.Session
import com.riyadm.BattNavo.data.IconStyle
import com.riyadm.BattNavo.data.ThemeMode
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.sin
import kotlin.random.Random

/** Debug builds only: fills the database with 90 days of plausible history, or flips settings from adb. */
class SeedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as App
        val pending = goAsync()
        app.scope.launch {
            intent.getStringExtra("theme")?.let { t -> app.settings.updateData { it.copy(theme = ThemeMode.valueOf(t)) } }
            intent.getStringExtra("icon")?.let { t -> app.settings.updateData { it.copy(iconStyle = IconStyle.valueOf(t)) } }
            if (intent.getBooleanExtra("seed", false)) seed(app)
            app.monitor.poke()
            pending.finish()
        }
    }

    private suspend fun seed(app: App) {
        val rnd = Random(7)
        val zone = ZoneId.systemDefault()
        val design = 4614
        app.settings.updateData { it.copy(designMah = design) }
        val pkgs = app.packageManager.getInstalledApplications(0).map { it.packageName }
            .filter { app.packageManager.getLaunchIntentForPackage(it) != null }.take(9)
        val today = LocalDate.now()
        var level = 78
        val names = listOf("Desk 30 W", "Bedside", "Car cable")
        for (d in 90 downTo 1) {
            val day = today.minusDays(d.toLong())
            val cap = design * (0.93 - (90 - d) * 0.0003) + rnd.nextDouble(-70.0, 70.0)
            val from = rnd.nextInt(8, 34)
            val useStart = day.atTime(7, 10).atZone(zone).toInstant().toEpochMilli()
            val useEnd = day.atTime(21, rnd.nextInt(0, 50)).atZone(zone).toInstant().toEpochMilli()
            val total = useEnd - useStart
            val on = (total * rnd.nextDouble(0.22, 0.4)).toLong()
            val sleep = ((total - on) * rnd.nextDouble(0.7, 0.93)).toLong()
            val awake = total - on - sleep
            val drop = level - from
            val onP = drop * 0.8
            val awP = drop * 0.14
            val slP = drop * 0.06
            val use = app.dao.insert(
                Session(
                    charging = false, startTime = useStart, endTime = useEnd, open = false, startLevel = level, endLevel = from, onMs = on, awakeMs = awake, sleepMs = sleep,
                    onMah = onP * cap / 100, awakeMah = awP * cap / 100, sleepMah = slP * cap / 100, onPct = onP, awakePct = awP, sleepPct = slP,
                    energyMwh = drop * cap / 100 * 3.85, minTempC = 24f, maxTempC = rnd.nextDouble(33.0, 40.0).toFloat(), tempMsSum = 30.0 * total, peakMa = 1800.0, peakMw = 6900.0, measured = true,
                ),
            )
            if (d <= 8) {
                var left = 1.0
                app.dao.putUsage(pkgs.map { p -> val f = left * 0.36; left -= f; AppUsage(use, p, (on * f).toLong(), onP * cap / 100 * f * rnd.nextDouble(0.7, 1.3)) })
            }
            if (d <= 4) app.dao.putSamples((0..160).map { i ->
                val f = i / 160.0
                val lit = sin(i * 0.7) > 0.25
                Sample(sessionId = use, time = useStart + (total * f).toLong(), level = (level - drop * f).toInt(), currentMa = if (lit) -420 - 260 * rnd.nextDouble() else -30 - 40 * rnd.nextDouble(),
                    voltageMv = (4150 - 500 * f).toInt(), tempC = (28 + 5 * sin(i * 0.09)).toFloat(), screenOn = lit, charging = false, sleepMs = if (lit) 0 else (total / 160 * 0.85).toLong())
            })
            val to = if (d % 11 == 0) 100 else rnd.nextInt(80, 92)
            val name = names[d % 3]
            val watts = when (d % 3) { 0 -> 17.5; 1 -> 9.6; else -> 7.1 }
            val mah = (to - from) * cap / 100
            val ms = (mah / (watts * 1000 / 3.9) * 3_600_000).toLong()
            val c0 = useEnd + 60_000
            val chg = app.dao.insert(
                Session(
                    charging = true, startTime = c0, endTime = c0 + ms, open = false, startLevel = from, endLevel = to, onMs = ms / 5, awakeMs = ms - ms / 5, onMah = mah * 0.17, awakeMah = mah * 0.83,
                    onPct = (to - from) * 0.17, awakePct = (to - from) * 0.83, energyMwh = mah * 3.9, minTempC = 26f, maxTempC = rnd.nextDouble(34.0, 41.5).toFloat(), tempMsSum = 33.0 * ms,
                    peakMa = watts * 1000 / 3.9 * 1.4, peakMw = watts * 1400, plug = if (d % 3 == 1) Plug.WIRELESS.name else Plug.AC.name, charger = name, fullTime = if (to == 100) c0 + ms else null, measured = true,
                ),
            )
            if (d <= 4) app.dao.putSamples((0..100).map { i ->
                val f = i / 100.0
                Sample(sessionId = chg, time = c0 + (ms * f).toLong(), level = (from + (to - from) * f).toInt(), currentMa = watts * 1000 / 3.9 * (if (f < 0.7) 1.2 else 1.2 - (f - 0.7) * 2),
                    voltageMv = (3700 + 600 * f).toInt(), tempC = (29 + 8 * sin(f * 3)).toFloat(), screenOn = i < 20, charging = true, sleepMs = 0)
            })
            // The night that follows, used for the night report.
            val n0 = c0 + ms + 60_000
            val n1 = day.plusDays(1).atTime(7, 5).atZone(zone).toInstant().toEpochMilli()
            level = to
            if (d <= 2 && n1 > n0) {
                val lost = 5
                val span = n1 - n0
                val night = app.dao.insert(
                    Session(charging = false, startTime = n0, endTime = n1, open = false, startLevel = to, endLevel = to - lost, awakeMs = span / 12, sleepMs = span - span / 12, awakeMah = 60.0, sleepMah = 150.0,
                        awakePct = 1.5, sleepPct = 3.5, minTempC = 22f, maxTempC = 27f, tempMsSum = 24.0 * span, measured = true),
                )
                app.dao.putSamples((0..60).map { i ->
                    Sample(sessionId = night, time = n0 + span * i / 60, level = to - lost * i / 60, currentMa = -22.0, voltageMv = 4000, tempC = 24f, screenOn = false, charging = false, sleepMs = if (i == 0) 0 else (span / 60 * 0.92).toLong())
                })
                level = to - lost
            }
        }
        app.monitor.refreshCapacity(app.settings.updateData { it })
    }
}
