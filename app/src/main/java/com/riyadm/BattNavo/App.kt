package com.riyadm.BattNavo

import android.app.Application
import androidx.datastore.core.DataStore
import com.riyadm.BattNavo.data.Backup
import com.riyadm.BattNavo.data.BatteryDb
import com.riyadm.BattNavo.data.Settings
import com.riyadm.BattNavo.data.settingsStore
import com.riyadm.BattNavo.monitor.BatteryReader
import com.riyadm.BattNavo.monitor.Log
import com.riyadm.BattNavo.monitor.Monitor
import com.riyadm.BattNavo.monitor.Notifications
import com.riyadm.BattNavo.monitor.WatchdogWorker
import com.riyadm.BattNavo.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings: DataStore<Settings> by lazy { settingsStore(this, CoroutineScope(SupervisorJob() + Dispatchers.IO)) }
    val db by lazy { BatteryDb.open(this) }
    val dao by lazy { db.dao() }
    val reader by lazy { BatteryReader(this) }
    val monitor by lazy { Monitor(this) }
    val notifications by lazy { Notifications(this) }
    val backup by lazy { Backup(this, db) }
    val updater by lazy { Updater(this) }

    override fun onCreate() {
        super.onCreate()
        notifications.createChannels()
        scope.launch {
            settings.data.collect { Log.verbose = it.verboseLog }
        }
        WatchdogWorker.schedule(this)
        Updater.schedule(this)
    }
}
