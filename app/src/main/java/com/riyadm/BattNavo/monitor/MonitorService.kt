package com.riyadm.BattNavo.monitor

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.riyadm.BattNavo.App
import com.riyadm.BattNavo.core.Alert
import com.riyadm.BattNavo.data.Settings
import com.riyadm.BattNavo.overlay.EdgeLine
import com.riyadm.BattNavo.overlay.Overlay
import com.riyadm.BattNavo.tile.BatteryTile
import com.riyadm.BattNavo.widget.Widgets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class MonitorService : LifecycleService() {
    private val app get() = application as App
    private var loop: Job? = null
    private lateinit var overlay: Overlay
    private lateinit var edge: EdgeLine
    private lateinit var speaker: Speaker
    private val plug by lazy { SmartPlug(app) }
    private var wake: PowerManager.WakeLock? = null
    private var shownLevel = -1
    private var shownCharging: Boolean? = null
    private var notifiedAt = 0L
    private var widgetsAt = 0L

    private val events = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_SHUTDOWN) {
                app.scope.launch { app.monitor.flush(close = false) }
            } else app.monitor.poke()
        }
    }

    override fun onCreate() {
        super.onCreate()
        overlay = Overlay(this)
        edge = EdgeLine(this)
        speaker = Speaker(this)
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, Notifications.ID_STATUS, app.notifications.placeholder(), type)
        ContextCompat.registerReceiver(
            this, events,
            IntentFilter().apply {
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SHUTDOWN)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (loop?.isActive != true) {
            loop = lifecycleScope.launch(Dispatchers.Default) { app.monitor.run(::onTick) }
        } else app.monitor.poke()
        return Service.START_STICKY
    }

    private suspend fun onTick(live: Live, s: Settings, fired: List<Alert>) {
        val now = live.now
        val changed = now.level != shownLevel || now.charging != shownCharging
        val due = now.elapsedMs - notifiedAt >= if (now.screenOn) 9_500 else 60_000
        if (changed || due) {
            app.notifications.showStatus(live, s)
            notifiedAt = now.elapsedMs
        }
        fired.forEach {
            app.notifications.showAlert(it, live, s)
            if (s.broadcasts) app.monitor.broadcast("alert_" + it.name.lowercase())
            if (s.speakAlerts) speaker.say(it, live, s)
        }
        app.monitor.resolvedAlerts.forEach { app.notifications.clear(it) }
        if (app.monitor.watching) app.notifications.clear(Alert.DRAIN)
        plug.update(now, s, app.monitor.skipping)
        if (shownCharging == true && !now.charging) app.notifications.clearChargeAlerts()
        if (changed || now.screenOn && now.elapsedMs - widgetsAt >= 60_000) {
            Widgets.refresh(this)
            BatteryTile.refresh(this)
            widgetsAt = now.elapsedMs
        }
        if (s.broadcasts && shownCharging != null && shownCharging != now.charging) {
            app.monitor.broadcast(if (now.charging) "plugged" else "unplugged")
        }
        shownLevel = now.level
        shownCharging = now.charging
        holdWakeLock(now.charging && !live.full && !live.stalled && s.wakeWhileCharging && !s.useCounter)
        withContext(Dispatchers.Main) {
            overlay.update(live, s)
            edge.update(live, s)
        }
    }

    /** Without a hardware counter, current can only be integrated while the processor is awake. */
    private fun holdWakeLock(hold: Boolean) {
        val held = wake?.isHeld == true
        if (hold && !held) {
            wake = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BattNavo:charging")
                .apply { setReferenceCounted(false); acquire(8 * 3_600_000L) }
        } else if (!hold && held) wake?.release()
    }

    override fun onDestroy() {
        unregisterReceiver(events)
        holdWakeLock(false)
        overlay.remove()
        edge.remove()
        speaker.close()
        app.scope.launch {
            app.monitor.flush(close = false)
            Widgets.refresh(app)
            BatteryTile.refresh(app)
        }
        super.onDestroy()
    }

    companion object {
        /** Starts monitoring if allowed. Android may refuse from the background; the next chance will do. */
        fun start(context: Context): Boolean = try {
            ContextCompat.startForegroundService(context, Intent(context, MonitorService::class.java))
            true
        } catch (e: IllegalStateException) {
            Log.w("Android refused to start monitoring", e)
            false
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MonitorService::class.java))
        }
    }
}

/** Starts monitoring after a reboot or an app update. */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) return
        val pending = goAsync()
        val app = context.applicationContext as App
        app.scope.launch {
            try {
                val s = app.settings.data.first()
                if (s.onboarded && s.monitorOn) MonitorService.start(app)
            } finally {
                pending.finish()
            }
        }
    }
}

/** Brings monitoring back when a phone maker's task killer removed it. */
class WatchdogWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        val s = app.settings.data.first()
        if (s.onboarded && s.monitorOn && !app.monitor.running) MonitorService.start(app)
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "watchdog", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<WatchdogWorker>(30, TimeUnit.MINUTES).build(),
            )
        }
    }
}
