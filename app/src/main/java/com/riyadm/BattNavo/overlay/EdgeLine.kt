package com.riyadm.BattNavo.overlay

import android.app.Service
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.riyadm.BattNavo.data.Settings
import com.riyadm.BattNavo.monitor.Live
import com.riyadm.BattNavo.monitor.Log

/** A thin line along the top edge whose length is the battery level. */
class EdgeLine(private val service: Service) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private var view: LineView? = null

    fun update(l: Live, s: Settings) {
        if (!s.edgeLine || !l.now.screenOn || !Overlay.allowed(service)) return remove()
        val v = view ?: attach() ?: return
        v.show(
            l.now.level / 100f,
            when {
                l.now.charging -> Color.rgb(0x3F, 0xC4, 0x7C)
                l.now.level <= 15 -> Color.rgb(0xFF, 0x5A, 0x4F)
                l.now.level <= 30 -> Color.rgb(0xFF, 0xA0, 0x3C)
                else -> Color.rgb(0x4F, 0xC3, 0xBA)
            },
        )
    }

    private fun attach(): LineView? {
        val v = LineView(service)
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, (3 * service.resources.displayMetrics.density).toInt(), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP
            alpha = 0.8f
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        return try {
            wm.addView(v, p)
            view = v
            v
        } catch (e: WindowManager.BadTokenException) {
            Log.w("Edge line was refused", e)
            null
        }
    }

    fun remove() {
        view?.let { runCatching { wm.removeView(it) } }
        view = null
    }

    private class LineView(context: Context) : View(context) {
        private val paint = Paint()
        private var fraction = -1f

        fun show(f: Float, color: Int) {
            if (f == fraction && paint.color == color) return
            fraction = f
            paint.color = color
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawRect(0f, 0f, width * fraction, height.toFloat(), paint)
        }
    }
}
