package com.riyadm.BattNavo.monitor

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.riyadm.BattNavo.core.BatteryStatsParser
import com.riyadm.BattNavo.core.SystemStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Android's own battery statistics. Reading them needs the DUMP permission, which only adb can grant. */
object SystemStatsReader {
    /** Both have to be granted as permissions; the usage access switch in Android's settings is not enough here. */
    fun granted(context: Context) = listOf(Manifest.permission.DUMP, Manifest.permission.PACKAGE_USAGE_STATS)
        .all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    suspend fun read(context: Context): SystemStats? = withContext(Dispatchers.IO) {
        if (!granted(context)) return@withContext null
        try {
            val p = ProcessBuilder("dumpsys", "batterystats", "--charged").redirectErrorStream(true).start()
            try {
                p.inputStream.bufferedReader().useLines { lines ->
                    BatteryStatsParser.parse(lines) { uid ->
                        // Accounts of a work profile are off limits and answer with an exception.
                        runCatching { context.packageManager.getPackagesForUid(uid)?.toList() }.getOrNull().orEmpty()
                    }
                }
            } finally {
                p.destroy()
            }
        } catch (e: IOException) {
            Log.w("Could not read system statistics", e)
            null
        }
    }
}

data class Gadget(val name: String, val level: Int?)

/** Batteries of connected Bluetooth devices. Android tracks them but publishes no official way to ask. */
object Gadgets {
    fun allowed(context: Context) = Build.VERSION.SDK_INT < 31 ||
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun connected(context: Context): List<Gadget> {
        if (!allowed(context)) return emptyList()
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
        return try {
            adapter.bondedDevices.orEmpty().mapNotNull { d ->
                val level = hidden(d, "getBatteryLevel") as? Int
                val connected = hidden(d, "isConnected") as? Boolean
                val known = level?.takeIf { it in 0..100 }
                if (connected == true || connected == null && known != null) Gadget(d.name ?: d.address, known) else null
            }.sortedBy { it.name.lowercase() }
        } catch (e: SecurityException) {
            Log.w("Bluetooth access was withdrawn", e)
            emptyList()
        }
    }

    private fun hidden(d: BluetoothDevice, method: String): Any? = runCatching { BluetoothDevice::class.java.getMethod(method).invoke(d) }.getOrNull()
}
