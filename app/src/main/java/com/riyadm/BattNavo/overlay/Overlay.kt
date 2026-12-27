package com.riyadm.BattNavo.overlay

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings as SystemSettings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.riyadm.BattNavo.App
import com.riyadm.BattNavo.Fmt
import com.riyadm.BattNavo.core.Predictor
import com.riyadm.BattNavo.data.Metric
import com.riyadm.BattNavo.data.Settings
import com.riyadm.BattNavo.monitor.Live
import com.riyadm.BattNavo.monitor.Log
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

/** The floating meter. Touch it only from the main thread. */
class Overlay(private val service: Service) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private val density = service.resources.displayMetrics.density
    private var view: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var locked = false
    private var dragging = false

    fun update(live: Live, s: Settings) {
        if (!s.overlayOn || !live.now.screenOn || !SystemSettings.canDrawOverlays(service)) {
            remove()
            return
        }
        val v = view ?: attach(s) ?: return
        val p = params ?: return
        if (locked != s.overlayLocked) {
            locked = s.overlayLocked
            p.flags = flags(locked)
            p.alpha = alpha(locked)
            wm.updateViewLayout(v, p)
        }
        // A spot chosen in portrait can lie outside the screen in landscape.
        val (w, h) = screen()
        val x = s.overlayX.coerceIn(0, maxOf(0, w - v.width))
        val y = s.overlayY.coerceIn(0, maxOf(0, h - v.height))
        if (!dragging && (p.x != x || p.y != y)) {
            p.x = x
            p.y = y
            wm.updateViewLayout(v, p)
        }
        v.textSize = s.overlayTextSp.toFloat()
        (v.background as GradientDrawable).setColor(Color.argb(s.overlayOpacity * 255 / 100, 12, 20, 20))
        v.text = text(live, s)
    }

    private fun text(l: Live, s: Settings): String {
        val f = Fmt(ContextCompat.getContextForLanguage(service), s.tempUnit)
        val now = l.now
        return Metric.entries.filter { it in s.overlayMetrics }.map { m ->
            when (m) {
                Metric.CURRENT -> f.ma(now.currentMa)
                Metric.POWER -> f.watts(now.powerW?.let { abs(it) })
                Metric.TEMPERATURE -> f.temp(now.tempC)
                Metric.VOLTAGE -> f.volts(now.voltageMv)
                Metric.LEVEL -> f.pct(now.level)
                Metric.TIME_LEFT -> f.duration(
                    if (l.full || l.held) null
                    else if (now.charging) Predictor.charge(l.session, now.level, 100, l.smoothMa, true, l.capacityMah).mixedMs
                    else l.profile.remainingMs(now.level, l.profile.onPctH),
                )
                Metric.CPU -> Cpu.summary(f)
            }
        }.joinToString("\n")
    }

    private fun flags(locked: Boolean) = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
        if (locked) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0

    /** Android 12+ blocks touches that pass through anything more opaque than this. */
    private fun alpha(locked: Boolean) = if (locked) 0.8f else 1f

    @SuppressLint("ClickableViewAccessibility")
    private fun attach(s: Settings): TextView? {
        val pad = (8 * density).toInt()
        val v = TextView(service).apply {
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            fontFeatureSettings = "tnum"
            setPadding(pad, pad / 2, pad, pad / 2)
            background = GradientDrawable().apply { cornerRadius = 10 * density }
        }
        locked = s.overlayLocked
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags(locked), PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or @Suppress("RtlHardcoded") Gravity.LEFT
            x = s.overlayX
            y = s.overlayY
            alpha = alpha(locked)
        }
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = true
                    downX = e.rawX; downY = e.rawY; startX = p.x; startY = p.y
                }
                MotionEvent.ACTION_MOVE -> {
                    val b = screen()
                    p.x = (startX + (e.rawX - downX).toInt()).coerceIn(0, maxOf(0, b.first - v.width))
                    p.y = (startY + (e.rawY - downY).toInt()).coerceIn(0, maxOf(0, b.second - v.height))
                    wm.updateViewLayout(v, p)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val app = service.application as App
                    val (x, y) = p.x to p.y
                    app.scope.launch {
                        app.settings.updateData { it.copy(overlayX = x, overlayY = y) }
                        dragging = false
                    }
                }
            }
            true
        }
        return try {
            wm.addView(v, p)
            view = v
            params = p
            v
        } catch (e: WindowManager.BadTokenException) {
            Log.w("Floating meter was refused", e)
            null
        }
    }

    private fun screen(): Pair<Int, Int> {
        val m = service.resources.displayMetrics
        return m.widthPixels to m.heightPixels
    }

    fun remove() {
        view?.let { runCatching { wm.removeView(it) } }
        view = null
        params = null
    }

    companion object {
        fun allowed(context: Context) = SystemSettings.canDrawOverlays(context)
    }
}

/** Core clock speeds. Android no longer lets apps read load per core, but frequency is still public. */
object Cpu {
    private val cores = Runtime.getRuntime().availableProcessors()

    private fun read(core: Int, file: String): Long? =
        runCatching { File("/sys/devices/system/cpu/cpu$core/cpufreq/$file").readText().trim().toLong() }.getOrNull()

    /** Current and top speed in MHz for every core that reports them. */
    fun speeds(): List<Pair<Int, Int>> = (0 until cores).mapNotNull { c ->
        val now = read(c, "scaling_cur_freq")?.takeIf { it >= 1000 } ?: return@mapNotNull null
        val max = read(c, "cpuinfo_max_freq") ?: now
        (now / 1000).toInt() to (max / 1000).toInt()
    }

    fun summary(f: Fmt): String {
        val s = speeds()
        if (s.isEmpty()) return "CPU –"
        val load = s.sumOf { it.first.toDouble() } / s.sumOf { it.second.toDouble() }.coerceAtLeast(1.0) * 100
        return "CPU " + f.num(s.maxOf { it.first } / 1000.0, 1) + " GHz · " + f.pct(load)
    }
}
