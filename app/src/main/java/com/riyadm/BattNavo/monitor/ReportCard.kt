package com.riyadm.BattNavo.monitor

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.createBitmap
import com.riyadm.BattNavo.Fmt
import com.riyadm.BattNavo.R
import com.riyadm.BattNavo.core.HealthSummary
import com.riyadm.BattNavo.core.UsageProfile
import com.riyadm.BattNavo.data.Settings
import java.io.File
import java.io.IOException

/** Draws a picture with the key figures, for warranty claims and forum threads. */
object ReportCard {
    private const val W = 1080
    private const val H = 1350

    fun share(context: Context, f: Fmt, h: HealthSummary, p: UsageProfile?, cycles: Int?, s: Settings): Boolean = try {
        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        val file = File(dir, "battnavo-report.png")
        file.outputStream().use { draw(context, f, h, p, cycles, s).compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri(null, uri)
        context.startActivity(Intent.createChooser(send, null))
        true
    } catch (e: IOException) {
        Log.w("Could not create the report", e)
        false
    }

    private fun draw(c: Context, f: Fmt, h: HealthSummary, p: UsageProfile?, cycles: Int?, s: Settings): Bitmap {
        val bmp = createBitmap(W, H)
        val cv = Canvas(bmp)
        val bold = ResourcesCompat.getFont(c, R.font.barlow_semibold)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, W.toFloat(), H.toFloat(), 0xFF0E5F5D.toInt(), 0xFF062A2C.toInt(), Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, W.toFloat(), H.toFloat(), paint)
        paint.shader = null
        fun fit(t: String, size: Float, max: Float) {
            paint.textSize = size
            val w = paint.measureText(t)
            if (w > max) paint.textSize = size * max / w
        }
        fun write(t: String, x: Float, y: Float, size: Float, color: Long, strong: Boolean = false, max: Float = W - 160f) {
            paint.color = color.toInt()
            paint.typeface = if (strong) bold else null
            fit(t, size, max)
            cv.drawText(t, x, y, paint)
        }
        write("BattNavo", 80f, 130f, 52f, 0xFFA9DCD5, true)
        write("${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}  ·  Android ${Build.VERSION.RELEASE}", 80f, 190f, 36f, 0xFFB9D3D0)
        write(c.getString(R.string.health_title), 80f, 330f, 44f, 0xFFDDEFED)
        write(h.percent?.let { f.pct(it.coerceAtMost(100.0)) } ?: f.mah(h.capacityMah), 72f, 560f, 230f, 0xFFFFFFFF, true)
        val box = RectF(80f, 610f, W - 80f, 634f)
        paint.color = 0x33FFFFFF
        cv.drawRoundRect(box, 12f, 12f, paint)
        paint.color = 0xFFFF7A3D.toInt()
        val part = ((h.percent ?: 0.0) / 100).coerceIn(0.0, 1.0).toFloat()
        cv.drawPath(Path().apply { addRoundRect(RectF(box.left, box.top, box.left + box.width() * part, box.bottom), 12f, 12f, Path.Direction.CW) }, paint)
        write(c.getString(if (h.provisional) R.string.health_provisional else R.string.health_range, f.mah(h.lowMah), f.mah(h.highMah)), 80f, 700f, 36f, 0xFFDDEFED)
        val rows = listOfNotNull(
            c.getString(R.string.estimated) to f.mah(h.capacityMah),
            (c.getString(R.string.design) to f.mah(s.designMah.toDouble())).takeIf { s.designMah > 0 },
            c.resources.getQuantityString(R.plurals.charges, h.sessionsUsed, h.sessionsUsed) to f.mah(h.chargedMah),
            cycles?.let { c.getString(R.string.cycle_count) to f.num(it.toDouble()) },
            p?.takeIf { !it.rough }?.let { c.getString(R.string.screen_on) to f.pctH(it.onPctH) },
            p?.takeIf { !it.rough }?.let { c.getString(R.string.screen_off) to f.pctH(it.offPctH) },
        )
        rows.forEachIndexed { i, (label, value) ->
            val y = 810f + i * 78f
            write(label, 80f, y, 40f, 0xFFB9D3D0, max = 520f)
            paint.typeface = bold
            fit(value, 46f, 400f)
            paint.color = 0xFFFFFFFF.toInt()
            cv.drawText(value, W - 80f - paint.measureText(value), y, paint)
        }
        write(f.date(System.currentTimeMillis()) + "  ·  github.com/riyadmondol2006/BattNavo", 80f, H - 60f, 30f, 0xFF8FB3AF)
        return bmp
    }
}
