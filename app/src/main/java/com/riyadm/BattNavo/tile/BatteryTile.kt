package com.riyadm.BattNavo.tile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.riyadm.BattNavo.App
import com.riyadm.BattNavo.Fmt
import com.riyadm.BattNavo.MainActivity
import com.riyadm.BattNavo.R
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

class BatteryTile : TileService() {
    private var job: Job? = null

    override fun onStartListening() {
        job?.cancel()
        job = CoroutineScope(Dispatchers.Main).launch {
            while (isActive) {
                render()
                delay(2_000)
            }
        }
    }

    override fun onStopListening() {
        job?.cancel()
    }

    private suspend fun render() {
        val app = application as App
        val s = app.settings.data.first()
        val now = app.monitor.live.value?.now ?: app.reader.read(s)
        val f = Fmt(ContextCompat.getContextForLanguage(this), s.tempUnit)
        val t = qsTile ?: return
        t.icon = Icon.createWithResource(this, R.drawable.ic_stat)
        t.state = if (now.charging) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        val main = now.powerW?.let { f.watts(abs(it)) } ?: f.pct(now.level)
        if (Build.VERSION.SDK_INT >= 29) {
            t.label = main
            t.subtitle = f.pct(now.level) + " · " + f.temp(now.tempC)
        } else t.label = main + " · " + f.temp(now.tempC)
        t.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 40, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        /** Shows Android's own "add tile" dialog. */
        @RequiresApi(33)
        fun offer(context: Context, alarm: Boolean) {
            context.getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(context, if (alarm) AlarmTile::class.java else BatteryTile::class.java),
                context.getString(if (alarm) R.string.alarm_title else R.string.app_name),
                Icon.createWithResource(context, if (alarm) R.drawable.ic_alarm else R.drawable.ic_stat), context.mainExecutor,
            ) { }
        }

        fun refresh(context: Context) {
            runCatching { requestListeningState(context, ComponentName(context, BatteryTile::class.java)) }
        }
    }
}

/** Turns the charge alarm on and off without opening the app. */
class AlarmTile : TileService() {
    override fun onStartListening() = render()

    override fun onClick() {
        val app = application as App
        app.scope.launch {
            val s = app.settings.updateData { it.copy(alarmOn = !it.alarmOn) }
            if (!s.alarmOn) app.notifications.clearChargeAlerts()
            app.monitor.poke()
            withContext(Dispatchers.Main) { render() }
        }
    }

    private fun render() {
        val app = application as App
        app.scope.launch {
            val s = app.settings.data.first()
            withContext(Dispatchers.Main) {
                val c = ContextCompat.getContextForLanguage(this@AlarmTile)
                val t = qsTile ?: return@withContext
                t.icon = Icon.createWithResource(this@AlarmTile, R.drawable.ic_alarm)
                t.state = if (s.alarmOn) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                t.label = c.getString(R.string.alarm_title)
                if (Build.VERSION.SDK_INT >= 29) t.subtitle = if (s.alarmOn) Fmt(c, s.tempUnit).pct(s.target) else null
                t.updateTile()
            }
        }
    }
}
