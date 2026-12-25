package com.riyadm.BattNavo.monitor

import android.content.Context
import android.media.AudioAttributes
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import androidx.core.content.ContextCompat
import com.riyadm.BattNavo.App
import com.riyadm.BattNavo.Fmt
import com.riyadm.BattNavo.core.Alert
import com.riyadm.BattNavo.core.AlertEngine
import com.riyadm.BattNavo.core.PlugCommand
import com.riyadm.BattNavo.core.PlugRules
import com.riyadm.BattNavo.core.Snapshot
import com.riyadm.BattNavo.data.Settings
import com.riyadm.BattNavo.titleRes
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.MalformedURLException
import java.net.URL
import java.net.URLDecoder
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Switches a smart plug by calling an address the user entered, which is the only way to stop charging without root. */
class SmartPlug(private val app: App) {
    private var lastOff = 0L
    private var lastOn = 0L
    private var charging: Boolean? = null
    @Volatile private var failures = 0

    fun update(now: Snapshot, s: Settings, skip: Boolean) {
        if (!s.plugOn) return
        if (charging != now.charging) {
            charging = now.charging
            failures = 0
        }
        if (failures >= MAX_FAILURES) return
        val command = PlugRules.decide(now, s.target, s.plugLow, lastOff, lastOn, skip) ?: return
        val url = if (command == PlugCommand.OFF) s.plugOffUrl else s.plugOnUrl
        if (url.isBlank() || !atHome(app, s.plugNetwork, url)) return
        if (command == PlugCommand.OFF) lastOff = now.elapsedMs else lastOn = now.elapsedMs
        app.scope.launch {
            val ok = call(url, s.plugPost)
            if (ok) failures = 0 else failures++
            Log.i("Smart plug $command at ${now.level}%: " + if (ok) "done" else "no answer")
        }
    }

    companion object {
        private const val MAX_FAILURES = 5

        /**
         * Recognises the network without its name, which Android treats as location data. The same private
         * address means a different device in a hotel, and it must not receive the plug's password.
         */
        fun network(context: Context): String {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val n = cm.activeNetwork ?: return ""
            val caps = cm.getNetworkCapabilities(n) ?: return ""
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return ""
            val p = cm.getLinkProperties(n) ?: return ""
            val gateways = p.routes.filter { it.isDefaultRoute }.mapNotNull { it.gateway?.hostAddress }.filter { !it.contains(':') }.sorted()
            val prefixes = p.linkAddresses.filter { it.address is Inet4Address }.map { it.prefixLength }.sorted()
            val dns = p.dnsServers.filter { it is Inet4Address }.mapNotNull { it.hostAddress }.sorted()
            return listOf(gateways, prefixes, dns, listOfNotNull(p.domains)).joinToString("|") { it.joinToString(",") }
        }

        /** Addresses at home need the home network. Public ones may be called from anywhere if they were set up on mobile data. */
        fun atHome(context: Context, saved: String, url: String): Boolean {
            val here = network(context)
            if (saved.isNotEmpty()) return here == saved
            return !isPrivate(url)
        }

        fun isPrivate(url: String): Boolean {
            val host = try { URL(url.trim()).host.lowercase() } catch (_: MalformedURLException) { return true }
            val v4 = host.split('.').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 4 && host.count { c -> c == '.' } == 3 }
            return when {
                v4 != null -> v4[0] == 10 || v4[0] == 127 || v4[0] == 192 && v4[1] == 168 || v4[0] == 172 && v4[1] in 16..31 || v4[0] == 169 && v4[1] == 254
                host.startsWith("[") -> true
                else -> !host.contains('.') || host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home") || host.endsWith(".internal") || host.endsWith(".home.arpa")
            }
        }

        fun valid(url: String) = url.isBlank() || try {
            URL(url.trim()).let { it.protocol in setOf("http", "https") && it.host.isNotBlank() }
        } catch (_: MalformedURLException) {
            false
        }

        /** Android 17 hides devices on the home network behind a permission. */
        const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
        fun canReachHome(context: Context) = Build.VERSION.SDK_INT < 37 ||
            context.checkSelfPermission(LOCAL_NETWORK) == android.content.pm.PackageManager.PERMISSION_GRANTED

        suspend fun call(address: String, post: Boolean): Boolean = withContext(Dispatchers.IO) {
            try {
                val url = URL(address.trim())
                val c = url.openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 8_000
                    c.readTimeout = 8_000
                    c.setRequestProperty("User-Agent", "BattNavo")
                    // Many plugs expect http://user:password@address, which Java does not apply by itself.
                    url.userInfo?.let {
                        val plain = URLDecoder.decode(it.replace("+", "%2B"), "UTF-8")
                        c.setRequestProperty("Authorization", "Basic " + Base64.encodeToString(plain.toByteArray(), Base64.NO_WRAP))
                    }
                    if (post) {
                        c.requestMethod = "POST"
                        c.doOutput = true
                        c.outputStream.use { }
                    }
                    c.responseCode in 200..299
                } finally {
                    c.disconnect()
                }
            } catch (e: IOException) {
                // The address can hold a password, so only the kind of failure is logged.
                Log.w("Smart plug call failed: ${e.javaClass.simpleName}")
                false
            } catch (e: SecurityException) {
                Log.w("Smart plug call was not allowed: ${e.javaClass.simpleName}")
                false
            } catch (e: IllegalArgumentException) {
                Log.w("Smart plug address is not usable: ${e.javaClass.simpleName}")
                false
            }
        }
    }
}

/** Reads alerts aloud. The speech engine lives only as long as it talks, so it cannot go stale between alerts. */
class Speaker(private val context: Context) {
    private var tts: TextToSpeech? = null

    @Synchronized
    fun say(a: Alert, l: Live, s: Settings) {
        val minute = LocalTime.now().let { it.hour * 60 + it.minute }
        if (s.quietOn && AlertEngine.inQuietHours(minute, s.quietStart, s.quietEnd)) return
        val c = ContextCompat.getContextForLanguage(context)
        val f = Fmt(c, s.tempUnit)
        val text = c.getString(a.titleRes) + ". " + if (a == Alert.HOT || a == Alert.COLD) f.temp(l.now.tempC.toDouble(), 0) else f.pct(l.now.level)
        close()
        lateinit var engine: TextToSpeech
        engine = TextToSpeech(context) { status ->
            if (status != TextToSpeech.SUCCESS) {
                Log.w("No speech engine available")
                return@TextToSpeech finish(engine)
            }
            engine.setLanguage(f.locale)
            engine.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) = finish(engine)
                @Deprecated("Required by the base class") override fun onError(id: String?) = finish(engine)
            })
            if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "alert") != TextToSpeech.SUCCESS) finish(engine)
        }
        tts = engine
    }

    @Synchronized
    private fun finish(engine: TextToSpeech) {
        engine.shutdown()
        if (tts === engine) tts = null
    }

    @Synchronized
    fun close() {
        tts?.shutdown()
        tts = null
    }
}
