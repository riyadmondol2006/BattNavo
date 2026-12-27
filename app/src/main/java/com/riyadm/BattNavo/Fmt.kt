package com.riyadm.BattNavo

import android.content.Context
import android.content.res.Resources
import android.text.format.DateUtils
import com.riyadm.BattNavo.core.Alert
import com.riyadm.BattNavo.data.TempUnit
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Formats measurements in the user's language and units. */
class Fmt(private val context: Context, private val tempUnit: TempUnit) {
    private val res: Resources = context.resources
    val locale: Locale = res.configuration.locales[0]
    private val rtl = res.configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL
    val fahrenheit = when (tempUnit) {
        TempUnit.CELSIUS -> false
        TempUnit.FAHRENHEIT -> true
        TempUnit.AUTO -> locale.country in setOf("US", "BS", "BZ", "KY", "LR", "PW", "FM", "MH")
    }
    private val none get() = res.getString(R.string.no_value)

    fun num(v: Double, digits: Int = 0): String = String.format(locale, "%,.${digits}f", if (abs(v) < 0.5 / Math.pow(10.0, digits.toDouble())) 0.0 else v).replace('-', '−')

    fun pct(v: Double?, digits: Int = 0) = if (v == null) none else res.getString(R.string.unit_percent, num(v, digits))
    fun pct(v: Int) = pct(v.toDouble())
    fun pctH(v: Double?) = if (v == null) none else res.getString(R.string.unit_percent_hour, num(v, 1))
    /** Latin units next to a number read left to right, also inside Arabic or Persian text. */
    private fun ltr(s: String) = if (rtl) "\u2066$s\u2069" else s

    fun ma(v: Double?) = if (v == null) none else ltr(res.getString(R.string.unit_ma, num(v)))
    fun mah(v: Double?) = if (v == null) none else ltr(res.getString(R.string.unit_mah, num(v)))
    fun mahFine(v: Double) = ltr(res.getString(R.string.unit_mah, num(v, if (v < 1) 2 else if (v < 10) 1 else 0)))
    fun watts(v: Double?) = if (v == null) none else ltr(res.getString(R.string.unit_w, num(v, if (abs(v) >= 10) 1 else 2)))
    fun volts(mv: Int) = if (mv <= 0) none else ltr(res.getString(R.string.unit_v, num(mv / 1000.0, 2)))
    fun cycles(v: Double) = res.getString(R.string.unit_cycles, num(v, 2))

    fun tempValue(c: Double) = if (fahrenheit) c * 9 / 5 + 32 else c
    fun temp(c: Double, digits: Int = 1) = ltr(res.getString(if (fahrenheit) R.string.unit_f else R.string.unit_c, num(tempValue(c), digits)))
    fun temp(c: Float) = temp(c.toDouble())

    fun duration(ms: Long?): String {
        if (ms == null || ms < 0) return none
        val m = (ms / 60_000.0).roundToInt()
        return when {
            m >= 48 * 60 -> res.getString(R.string.dur_dh, m / 1440, m % 1440 / 60)
            m >= 60 -> res.getString(R.string.dur_hm, m / 60, m % 60)
            else -> res.getString(R.string.dur_m, m)
        }
    }

    fun time(ms: Long): String = DateUtils.formatDateTime(context, ms, DateUtils.FORMAT_SHOW_TIME)
    fun dateTime(ms: Long): String = DateUtils.formatDateTime(
        context, ms, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY or DateUtils.FORMAT_NO_YEAR,
    )
    fun date(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
        .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
    /** Label on a time axis: the date says nothing when the whole chart covers a day or two. */
    fun moment(ms: Long, span: Long): String = if (span < 2 * 86_400_000L) time(ms) else date(ms)
    fun shortDate(ms: Long): String = DateUtils.formatDateTime(context, ms, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR)
    fun clock(minutes: Int): String {
        val start = java.time.LocalDate.now().atStartOfDay(ZoneId.systemDefault()).plusMinutes(minutes.toLong())
        return time(start.toInstant().toEpochMilli())
    }
}

val Alert.titleRes
    get() = when (this) {
        Alert.TARGET -> R.string.alert_target_title
        Alert.FULL -> R.string.alert_full_title
        Alert.HOT -> R.string.alert_hot_title
        Alert.LOW -> R.string.alert_low_title
        Alert.DRAIN -> R.string.alert_drain_title
        Alert.COLD -> R.string.alert_cold_title
    }
