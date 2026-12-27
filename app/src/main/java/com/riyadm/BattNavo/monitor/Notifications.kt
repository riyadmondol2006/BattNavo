package com.riyadm.BattNavo.monitor

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.AudioAttributes
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import com.riyadm.BattNavo.App
import com.riyadm.BattNavo.Fmt
import com.riyadm.BattNavo.MainActivity
import com.riyadm.BattNavo.R
import com.riyadm.BattNavo.core.Alert
import com.riyadm.BattNavo.core.AlertEngine
import com.riyadm.BattNavo.core.Predictor
import com.riyadm.BattNavo.data.IconStyle
import com.riyadm.BattNavo.data.Settings
import com.riyadm.BattNavo.titleRes
import com.riyadm.BattNavo.update.Release
import java.time.LocalTime
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class Notifications(private val app: App) {
    private val nm = NotificationManagerCompat.from(app)
    private val density = app.resources.displayMetrics.density

    /** The app's own language setting, which services do not inherit before Android 13. */
    private val context: Context get() = ContextCompat.getContextForLanguage(app)

    fun createChannels() {
        val c = context
        fun channel(id: String, name: Int, importance: Int, setup: NotificationChannel.() -> Unit = {}) =
            NotificationChannel(id, c.getString(name), importance).apply(setup)

        // By name: channels keep this address forever, while resource numbers change between builds.
        val chime = "${ContentResolver.SCHEME_ANDROID_RESOURCE}://${app.packageName}/raw/chime".toUri()
        fun sound(usage: Int) = AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        nm.createNotificationChannels(
            listOf(
                channel(CH_STATUS, R.string.channel_status, NotificationManager.IMPORTANCE_LOW) { setShowBadge(false) },
                channel(CH_STATUS_MIN, R.string.channel_status_min, NotificationManager.IMPORTANCE_MIN) { setShowBadge(false) },
                channel(CH_CHARGE, R.string.channel_charge, NotificationManager.IMPORTANCE_HIGH) {
                    setSound(chime, sound(AudioAttributes.USAGE_NOTIFICATION))
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 180, 120, 180)
                },
                channel(CH_CHARGE_LOUD, R.string.channel_charge_loud, NotificationManager.IMPORTANCE_HIGH) {
                    setSound(chime, sound(AudioAttributes.USAGE_ALARM))
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 400, 200, 400)
                    setBypassDnd(true)
                },
                channel(CH_CHARGE_QUIET, R.string.channel_charge_quiet, NotificationManager.IMPORTANCE_LOW),
                channel(CH_WARN, R.string.channel_warnings, NotificationManager.IMPORTANCE_HIGH),
                channel(CH_UPDATE, R.string.channel_updates, NotificationManager.IMPORTANCE_LOW),
            ),
        )
    }

    fun allowed(): Boolean = nm.areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < 33 || app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    private fun open(route: String? = null, code: Int = 0): PendingIntent = PendingIntent.getActivity(
        app, code,
        Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra(MainActivity.EXTRA_ROUTE, route),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun placeholder(): Notification = NotificationCompat.Builder(app, CH_STATUS)
        .setSmallIcon(R.drawable.ic_stat)
        .setContentTitle(context.getString(R.string.status_starting))
        .setOngoing(true)
        .setContentIntent(open())
        .build()

    @Suppress("MissingPermission")
    private fun post(id: Int, n: Notification) {
        // The foreground service notification may be updated without the permission; Android just hides it.
        if (allowed() || id == ID_STATUS) runCatching { nm.notify(id, n) }.onFailure { Log.w("Could not post notification", it) }
    }

    fun showStatus(l: Live, s: Settings) = post(ID_STATUS, status(l, s))

    private fun status(l: Live, s: Settings): Notification {
        val c = context
        val f = Fmt(c, s.tempUnit)
        val now = l.now
        val session = l.session
        val target = if (s.alarmOn && now.level < s.target) s.target else 100
        val left = when {
            l.full || l.held -> null
            now.charging -> Predictor.charge(session, now.level, target, l.smoothMa, now.screenOn, l.capacityMah).mixedMs
            else -> l.profile.remainingMs(now.level, l.profile.mixedPctH)
        }
        val title = when {
            l.full -> c.getString(R.string.status_full)
            now.charging && left != null -> c.getString(R.string.status_charging, f.pct(now.level), f.duration(left), f.pct(target))
            l.held -> f.pct(now.level) + " · " + c.getString(R.string.state_held)
            now.charging -> c.getString(R.string.status_charging_plain, f.pct(now.level))
            else -> c.getString(R.string.status_discharging, f.pct(now.level), f.duration(left))
        }
        val line = listOfNotNull(now.currentMa?.let { f.ma(it) }, now.powerW?.let { f.watts(abs(it)) }, f.temp(now.tempC)).joinToString("  ·  ")
        val b = NotificationCompat.Builder(app, if (s.quietStatus || s.iconOnlyCharging && !now.charging) CH_STATUS_MIN else CH_STATUS)
            .setSmallIcon(icon(l, s, f))
            .setContentTitle(title)
            .setContentText(line)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(if (s.showOnLockscreen) NotificationCompat.VISIBILITY_PUBLIC else NotificationCompat.VISIBILITY_SECRET)
            .setContentIntent(open(if (now.charging) "charge" else "usage", if (now.charging) 1 else 2))
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        if (Build.VERSION.SDK_INT >= 36 && s.liveUpdate && now.charging && !l.full && !l.held) {
            // A charge has a start and an end, which is exactly what Android's live updates are for.
            b.setStyle(
                NotificationCompat.ProgressStyle()
                    .setProgress(now.level)
                    .setProgressSegments(
                        listOf(
                            NotificationCompat.ProgressStyle.Segment(target.coerceIn(1, 100)).setColor(ACCENT),
                            NotificationCompat.ProgressStyle.Segment((100 - target).coerceAtLeast(1)).setColor(Color.GRAY),
                        ),
                    ),
            )
            b.setRequestPromotedOngoing(true)
            b.setShortCriticalText(if (now.powerW != null) f.watts(abs(now.powerW!!)) else f.pct(now.level))
        } else if (s.notificationDetails) {
            val rates = if (now.charging) {
                c.getString(R.string.status_detail_charge, f.pct(session.levelDelta), f.mah(session.totalMah), f.duration(session.spanMs))
            } else {
                c.getString(
                    R.string.status_detail_use, f.pctH(rate(session.onPct, session.onMs)), f.pctH(rate(session.offPct, session.offMs)),
                    f.pct(session.sleepShare * 100),
                )
            }
            b.setStyle(NotificationCompat.BigTextStyle().bigText("$line\n$rates"))
        }
        return b.build()
    }

    private fun rate(pct: Double, ms: Long) = if (ms > 300_000) pct / (ms / 3_600_000.0) else null

    fun showAlert(a: Alert, l: Live, s: Settings) {
        val c = context
        val f = Fmt(c, s.tempUnit)
        val charge = a == Alert.TARGET || a == Alert.FULL
        val minute = LocalTime.now().let { it.hour * 60 + it.minute }
        val quiet = s.quietOn && AlertEngine.inQuietHours(minute, s.quietStart, s.quietEnd)
        val loud = charge && s.loudAlarm && !quiet
        val channel = when {
            quiet -> CH_CHARGE_QUIET
            loud -> CH_CHARGE_LOUD
            charge -> CH_CHARGE
            else -> CH_WARN
        }
        val text = when (a) {
            Alert.TARGET -> c.getString(R.string.alert_target_text, f.pct(l.now.level))
            Alert.FULL -> c.getString(R.string.alert_full_text)
            Alert.HOT -> c.getString(R.string.alert_hot_text, f.temp(l.now.tempC))
            Alert.LOW -> c.getString(R.string.alert_low_text, f.pct(l.now.level))
            Alert.DRAIN -> c.getString(R.string.alert_drain_text)
            Alert.COLD -> c.getString(R.string.alert_cold_text, f.temp(l.now.tempC))
        }
        val b = NotificationCompat.Builder(app, channel)
            .setSmallIcon(R.drawable.ic_stat)
            .setColor(ACCENT)
            .setContentTitle(c.getString(a.titleRes))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setCategory(if (loud) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(open(if (charge) "charge" else "usage", 10 + a.ordinal))
        if (a == Alert.TARGET) {
            val skip = PendingIntent.getBroadcast(
                app, 0, Intent(app, SkipAlarmReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            b.addAction(0, c.getString(R.string.alert_snooze, f.duration(SNOOZE_MIN * 60_000L)), PendingIntent.getBroadcast(
                app, 1, Intent(app, SkipAlarmReceiver::class.java).putExtra(SkipAlarmReceiver.SNOOZE, true), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ))
            b.addAction(0, c.getString(R.string.alert_target_skip), skip)
        }
        val n = b.build()
        // Keep ringing until the charger is pulled or the notification is dismissed.
        if (loud) n.flags = n.flags or Notification.FLAG_INSISTENT
        val id = ID_ALERT + a.ordinal
        nm.cancel(id)
        post(id, n)
        ringing.remove(id)?.cancel()
        if (loud && s.ringSeconds > 0) ringing[id] = app.scope.launch {
            delay(s.ringSeconds * 1000L)
            // Still there means nobody reacted: stop the noise but keep the message.
            if (nm.activeNotifications.any { it.id == id }) {
                nm.cancel(id)
                post(id, b.setChannelId(CH_CHARGE_QUIET).build())
            }
        }
    }

    fun clear(a: Alert) = nm.cancel(ID_ALERT + a.ordinal)

    fun clearChargeAlerts() {
        nm.cancel(ID_ALERT + Alert.TARGET.ordinal)
        nm.cancel(ID_ALERT + Alert.FULL.ordinal)
    }

    fun showUpdate(r: Release) {
        val c = context
        post(
            ID_UPDATE,
            NotificationCompat.Builder(app, CH_UPDATE)
                .setSmallIcon(R.drawable.ic_stat)
                .setColor(ACCENT)
                .setContentTitle(c.getString(R.string.update_available_title, r.version))
                .setContentText(c.getString(R.string.update_available_text))
                .setAutoCancel(true)
                .setContentIntent(open("update", 30))
                .build(),
        )
    }

    private val ringing = ConcurrentHashMap<Int, Job>()
    private var iconKey = ""
    private var iconCache: IconCompat? = null

    private fun icon(l: Live, s: Settings, f: Fmt): IconCompat {
        val now = l.now
        fun watts() = now.powerW?.let { w -> f.num(abs(w), if (abs(w) < 10) 1 else 0) + "W" }
        fun degrees() = f.tempValue(now.tempC.toDouble()).roundToInt().toString() + "°"
        val (value, unit) = when (s.iconStyle) {
            IconStyle.RING -> "" to ""
            IconStyle.PERCENT -> now.level.toString() to ""
            IconStyle.CURRENT -> now.currentMa?.let { ma ->
                val a = abs(ma)
                if (a >= 1000) f.num(a / 1000, 1) to "A" else f.num(a) to "mA"
            } ?: (now.level.toString() to "%")
            IconStyle.POWER -> now.powerW?.let { w -> f.num(abs(w), if (abs(w) < 10) 1 else 0) to "W" } ?: (now.level.toString() to "%")
            IconStyle.TEMPERATURE -> degrees() to ""
            IconStyle.POWER_TEMPERATURE -> (watts() ?: "${now.level}%") to degrees()
            IconStyle.PERCENT_POWER -> now.level.toString() to (watts() ?: degrees())
            IconStyle.TIME_LEFT -> {
                val ms = if (l.full || l.held) null else if (now.charging) Predictor.charge(l.session, now.level, 100, l.smoothMa, now.screenOn, l.capacityMah).mixedMs
                else l.profile.remainingMs(now.level, l.profile.mixedPctH)
                val min = ms?.let { (it / 60_000).toInt() }
                if (min == null) now.level.toString() to "%" else if (min >= 60) (min / 60).toString() to "h" else min.toString() to "min"
            }
        }
        val key = "${s.iconStyle}|$value|$unit|${if (s.iconStyle == IconStyle.RING) "${now.level}${now.charging}" else ""}"
        if (key != iconKey || iconCache == null) {
            iconKey = key
            iconCache = IconCompat.createWithBitmap(if (s.iconStyle == IconStyle.RING) ring(now.level, now.charging) else text(value, unit, s.iconStyle == IconStyle.POWER_TEMPERATURE || s.iconStyle == IconStyle.PERCENT_POWER))
        }
        return iconCache!!
    }

    private fun ring(level: Int, charging: Boolean): Bitmap {
        val px = (24 * density).roundToInt()
        val bmp = createBitmap(px, px)
        val cv = Canvas(bmp)
        val w = px * 0.12f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = w; strokeCap = Paint.Cap.ROUND }
        val box = RectF(w, w, px - w, px - w)
        p.alpha = 90
        cv.drawOval(box, p)
        p.alpha = 255
        cv.drawArc(box, -90f, 360f * level / 100, false, p)
        p.style = Paint.Style.FILL
        val mid = px / 2f
        if (charging) {
            val bolt = android.graphics.Path().apply {
                moveTo(mid + px * 0.06f, px * 0.25f); lineTo(mid - px * 0.15f, px * 0.54f); lineTo(mid - px * 0.01f, px * 0.54f)
                lineTo(mid - px * 0.06f, px * 0.75f); lineTo(mid + px * 0.15f, px * 0.46f); lineTo(mid + px * 0.01f, px * 0.46f); close()
            }
            cv.drawPath(bolt, p)
        } else cv.drawCircle(mid, mid, px * 0.1f, p)
        return bmp
    }

    /** [even] gives both lines the same weight, for icons that show two values. */
    private fun text(value: String, unit: String, even: Boolean): Bitmap {
        val px = (24 * density).roundToInt()
        val bmp = createBitmap(px, px)
        val cv = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        }
        fun fit(t: String, maxH: Float): Float {
            p.textSize = maxH
            val w = p.measureText(t)
            if (w > px) p.textSize = maxH * px / w
            return p.textSize
        }
        if (unit.isEmpty()) {
            fit(value, px * 0.95f)
            cv.drawText(value, px / 2f, px / 2f - (p.ascent() + p.descent()) / 2, p)
        } else {
            fit(value, px * if (even) 0.6f else 0.66f)
            cv.drawText(value, px / 2f, px * if (even) 0.47f else 0.53f, p)
            fit(unit, px * if (even) 0.6f else 0.48f)
            cv.drawText(unit, px / 2f, px * 0.97f, p)
        }
        return bmp
    }

    companion object {
        const val CH_STATUS = "status"
        const val CH_STATUS_MIN = "status_min"
        const val CH_CHARGE = "charge_alarm"
        const val CH_CHARGE_LOUD = "charge_alarm_loud"
        const val CH_CHARGE_QUIET = "charge_alarm_quiet"
        const val CH_WARN = "warnings"
        const val CH_UPDATE = "updates"
        const val ID_STATUS = 1
        const val SNOOZE_MIN = 10
        private const val ID_ALERT = 100
        private const val ID_UPDATE = 200
        private const val ACCENT = 0xFF0A6463.toInt()
    }
}

/** The buttons on the charge alarm: ask again later, or not at all during this charge. */
class SkipAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as App
        if (intent.getBooleanExtra(SNOOZE, false)) app.monitor.snoozeAlarm(Notifications.SNOOZE_MIN) else app.monitor.skipAlarmThisCharge()
        app.notifications.clearChargeAlerts()
    }

    companion object {
        const val SNOOZE = "snooze"
    }
}
