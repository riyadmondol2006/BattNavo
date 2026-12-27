package com.riyadm.BattNavo.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import com.riyadm.BattNavo.core.AlertConfig
import com.riyadm.BattNavo.core.CurrentSign
import com.riyadm.BattNavo.core.CurrentUnit
import com.riyadm.BattNavo.core.HealthRules
import com.riyadm.BattNavo.core.OsUpdate
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream

enum class ThemeMode { SYSTEM, LIGHT, DARK, AMOLED }
enum class TempUnit { AUTO, CELSIUS, FAHRENHEIT }
enum class IconStyle { RING, PERCENT, CURRENT, POWER, TEMPERATURE, TIME_LEFT, POWER_TEMPERATURE, PERCENT_POWER }
enum class MeasureMode { AUTO, COUNTER, CURRENT }
enum class Metric { CURRENT, POWER, TEMPERATURE, VOLTAGE, LEVEL, TIME_LEFT, CPU }
enum class BackupEvery { DAILY, WEEKLY }
enum class WidgetBackground { SOLID, GLASS, NONE }

@Serializable
data class WidgetStyle(
    val background: WidgetBackground = WidgetBackground.SOLID,
    val metrics: List<Metric> = listOf(Metric.POWER, Metric.CURRENT, Metric.TEMPERATURE),
)

@Serializable
data class Settings(
    val onboarded: Boolean = false,
    val monitorOn: Boolean = true,

    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
    val tempUnit: TempUnit = TempUnit.AUTO,

    val designMah: Int = 0,
    val designByUser: Boolean = false,
    val currentUnit: CurrentUnit? = null,
    val currentSign: CurrentSign = CurrentSign.STANDARD,
    /** Set when the user picked unit or direction by hand; detection then keeps its hands off. */
    val sensorByUser: Boolean = false,
    /** Sign of the raw reading seen on battery and on the charger: -1, 1, or 0 when not seen yet. */
    val signDraining: Int = 0,
    val signCharging: Int = 0,
    val sensorMissing: Boolean = false,
    val sensorUpdateMs: Long? = null,
    val calibratedSdk: Int = 0,
    val dualCell: Boolean = false,
    val seriesCells: Boolean = false,
    val measure: MeasureMode = MeasureMode.AUTO,
    val counterTrusted: Boolean? = null,
    val wakeWhileCharging: Boolean = true,

    val ignoreHigh: Boolean = true,
    val ignoreLow: Boolean = true,
    /** Smallest session that counts towards health, in percent. */
    val minSpan: Int = 15,
    /** When this phone went into service, if the user corrected the guess; 0 otherwise. */
    val inUseSince: Long = 0,

    val alarmOn: Boolean = true,
    val target: Int = 80,
    val repeatMin: Int = 0,
    val loudAlarm: Boolean = false,
    val quietOn: Boolean = false,
    val quietStart: Int = 23 * 60,
    val quietEnd: Int = 6 * 60,
    val fullOn: Boolean = false,
    val hotOn: Boolean = true,
    val hotC: Int = 43,
    val lowOn: Boolean = false,
    val low: Int = 20,
    val drainOn: Boolean = true,
    val coldOn: Boolean = false,
    val coldC: Int = 5,
    /** Seconds the loud alarm rings before it goes quiet; 0 means until it is dismissed. */
    val ringSeconds: Int = 0,
    val speakAlerts: Boolean = false,

    val plugOn: Boolean = false,
    val plugOffUrl: String = "",
    val plugOnUrl: String = "",
    val plugLow: Int = 30,
    val plugPost: Boolean = false,
    /** Marks of the network the plug was set up on; empty when that was not Wi-Fi. */
    val plugNetwork: String = "",

    val iconStyle: IconStyle = IconStyle.RING,
    val quietStatus: Boolean = false,
    val iconOnlyCharging: Boolean = false,
    val showOnLockscreen: Boolean = true,
    val notificationDetails: Boolean = true,
    val liveUpdate: Boolean = true,

    val overlayOn: Boolean = false,
    val overlayMetrics: Set<Metric> = setOf(Metric.CURRENT, Metric.TEMPERATURE),
    val overlayTextSp: Int = 12,
    val overlayOpacity: Int = 70,
    val overlayLocked: Boolean = false,
    val overlayX: Int = 24,
    val overlayY: Int = 120,
    val edgeLine: Boolean = false,
    val widgets: Map<Int, WidgetStyle> = emptyMap(),

    /** When the current battery was fitted; 0 for the original one. */
    val batterySince: Long = 0,
    val osFingerprint: String = "",
    val osUpdates: List<OsUpdate> = emptyList(),

    val trackApps: Boolean = true,
    val detectGaps: Boolean = true,
    val hiddenTips: Set<String> = emptySet(),
    val gapSeen: Long = 0,

    val checkUpdates: Boolean = true,
    val lastUpdateCheck: Long = 0,
    val skippedVersion: String = "",

    val backupUri: String = "",
    val backupEvery: BackupEvery = BackupEvery.DAILY,
    val backupUnmetered: Boolean = false,
    val backupSamples: Boolean = false,
    val lastBackup: Long = 0,

    val broadcasts: Boolean = false,
    val verboseLog: Boolean = false,
    val keepSamplesDays: Int = 90,
) {
    val alerts get() = AlertConfig(alarmOn, target, repeatMin, fullOn, hotOn, hotC, lowOn, low, drainOn, coldOn, coldC)
    val rules get() = HealthRules(designMah.toDouble(), minSpan, ignoreHigh, ignoreLow, batterySince)
    val useCounter get() = when (measure) {
        MeasureMode.AUTO -> counterTrusted == true
        MeasureMode.COUNTER -> true
        MeasureMode.CURRENT -> false
    }

    /** Keeps what belongs to this phone's sensor and set-up when settings come from a backup. */
    fun withDeviceValuesOf(o: Settings, samePhone: Boolean) = (if (samePhone) copy(
        // An older backup must not bring the previous battery back.
        batterySince = maxOf(batterySince, o.batterySince), osUpdates = (osUpdates + o.osUpdates).distinct().sortedBy { it.time }.takeLast(10),
    ) else copy(
        designMah = o.designMah, designByUser = o.designByUser, dualCell = o.dualCell, seriesCells = o.seriesCells, measure = o.measure, batterySince = o.batterySince, osUpdates = o.osUpdates, inUseSince = o.inUseSince,
    )).copy(
        onboarded = o.onboarded, monitorOn = o.monitorOn, currentUnit = o.currentUnit, currentSign = o.currentSign,
        sensorByUser = o.sensorByUser, signDraining = o.signDraining, signCharging = o.signCharging,
        sensorMissing = o.sensorMissing, sensorUpdateMs = o.sensorUpdateMs, calibratedSdk = o.calibratedSdk,
        counterTrusted = o.counterTrusted, backupUri = o.backupUri, lastBackup = o.lastBackup,
        plugOffUrl = o.plugOffUrl, plugOnUrl = o.plugOnUrl, plugOn = o.plugOn, plugNetwork = o.plugNetwork, widgets = o.widgets, osFingerprint = o.osFingerprint,
        overlayOn = o.overlayOn, lastUpdateCheck = o.lastUpdateCheck,
    )
}

val AppJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    coerceInputValues = true
}

private object SettingsSerializer : Serializer<Settings> {
    override val defaultValue = Settings()
    override suspend fun readFrom(input: InputStream): Settings = try {
        AppJson.decodeFromString(Settings.serializer(), input.readBytes().decodeToString())
    } catch (e: SerializationException) {
        throw CorruptionException("Unreadable settings", e)
    }
    override suspend fun writeTo(t: Settings, output: OutputStream) {
        output.write(AppJson.encodeToString(Settings.serializer(), t).encodeToByteArray())
    }
}

fun settingsStore(context: Context, scope: CoroutineScope): DataStore<Settings> = DataStoreFactory.create(
    serializer = SettingsSerializer,
    corruptionHandler = ReplaceFileCorruptionHandler { Settings() },
    scope = scope,
) { context.dataStoreFile("settings.json") }
