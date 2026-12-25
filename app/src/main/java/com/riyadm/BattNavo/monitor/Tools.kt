package com.riyadm.BattNavo.monitor

import android.app.ActivityManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.riyadm.BattNavo.App
import com.riyadm.BattNavo.BuildConfig
import com.riyadm.BattNavo.R
import com.riyadm.BattNavo.data.Settings
import java.io.IOException
import java.time.Instant

/** Copies the alarm chime into the shared Notifications folder so any app can pick it. */
fun exportChime(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < 29) return false
    val store = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "BattNavo chime.ogg")
        put(MediaStore.MediaColumns.MIME_TYPE, "audio/ogg")
        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_NOTIFICATIONS)
        put(MediaStore.Audio.AudioColumns.IS_NOTIFICATION, 1)
    }
    return try {
        val uri = context.contentResolver.insert(store, values) ?: return false
        context.contentResolver.openOutputStream(uri)?.use { out -> context.resources.openRawResource(R.raw.chime).use { it.copyTo(out) } } != null
    } catch (e: IOException) {
        Log.w("Could not save the chime", e)
        false
    }
}

/** Builds a plain-text report and opens the share sheet. Nothing is sent unless the user picks a target. */
fun shareDiagnostics(app: App, context: Context, s: Settings) {
    val l = app.monitor.live.value
    val text = buildString {
        appendLine("BattNavo ${BuildConfig.VERSION_NAME}")
        appendLine("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("Sensor: unit=${s.currentUnit} sign=${s.currentSign} missing=${s.sensorMissing} update=${s.sensorUpdateMs} ms")
        appendLine("Raw current: ${app.reader.rawCurrent()}  counter trusted=${s.counterTrusted}  mode=${s.measure}")
        appendLine("Design: ${s.designMah} mAh (profile ${app.reader.designCapacity()})  dual=${s.dualCell}  series=${s.seriesCells}")
        appendLine("Facts: ${app.reader.facts(s.dualCell)}")
        l?.let {
            appendLine("Now: ${it.now}")
            appendLine("Session: ${it.session}")
        }
        appendLine("Unrestricted: ${Monitor.isUnrestricted(app)}  usage access: ${AppUsageTracker.hasAccess(app)}")
        if (Build.VERSION.SDK_INT >= 30) {
            appendLine("Recent process exits:")
            app.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(app.packageName, 0, 8)
                .forEach { appendLine("  ${Instant.ofEpochMilli(it.timestamp)} reason=${it.reason} ${it.description.orEmpty()}") }
        }
        appendLine("Log:")
        append(Log.dump())
    }
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "BattNavo diagnostics").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, null))
}
