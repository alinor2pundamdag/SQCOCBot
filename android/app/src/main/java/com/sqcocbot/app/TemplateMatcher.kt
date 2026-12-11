package com.sqcocbot.app

import android.graphics.Bitmap
import kotlin.math.roundToInt
import org.opencv.android.OpenCVLoader
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

data class MatchResult(val found: Boolean, val x: Int, val y: Int, val score: Float)

/**
 * On-device template matching. Uses OpenCV TM_CCOEFF_NORMED when the
 * native lib loads; otherwise falls back to a pure-Kotlin NCC scan
 * (same algorithm as core/matcher.py). See docs/ARCHITECTURE.md.
 */
object TemplateMatcher {

    @Volatile
    private var cvReady: Boolean? = null

    private fun ensureCv(): Boolean {
        cvReady?.let { return it }
        val ok = try {
            OpenCVLoader.initLocal()
        } catch (t: Throwable) {
            false
        }
        cvReady = ok
        return ok
    }

    /**
     * Threshold rule (F5 wording alignment, both sides): a match is
     * FOUND iff best score >= threshold (inclusive — a score exactly
     * at the threshold passes). Mirrors core/matcher.py.
     */
    fun findTemplate(
        screen: Bitmap,
        template: Bitmap,
        threshold: Float = 0.8f,
        roi: android.graphics.Rect? = null,
        scales: FloatArray = floatArrayOf(1f)
    ): MatchResult {
        // Clamp ROI to screen bounds (mirrors core/matcher.py); createBitmap throws otherwise.
        var ox = 0
        var oy = 0
        val src = if (roi != null) {
            val x0 = roi.left.coerceAtLeast(0)
            val y0 = roi.top.coerceAtLeast(0)
            val x1 = (roi.left + roi.width()).coerceAtMost(screen.width)
            val y1 = (roi.top + roi.height()).coerceAtMost(screen.height)
            if (x1 <= x0 || y1 <= y0) return MatchResult(false, -1, -1, -1f)
            ox = x0; oy = y0
            Bitmap.createBitmap(screen, x0, y0, x1 - x0, y1 - y0)
        } else screen

        var best = MatchResult(false, -1, -1, -1f)
        for (scale in scales) {
            val tpl = if (scale == 1f) template else Bitmap.createScaledBitmap(
                template,
                (template.width * scale).roundToInt().coerceAtLeast(1),
                (template.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
            if (tpl.width > src.width || tpl.height > src.height) continue
            val r = if (ensureCv()) matchCv(src, tpl, threshold) else matchNcc(src, tpl, threshold)
            if (r.score > best.score) best = r
        }
        return if (best.score >= threshold && best.x >= 0) {
            MatchResult(true, best.x + ox, best.y + oy, best.score)
        } else {
            MatchResult(false, -1, -1, best.score)
        }
    }

    private fun bitmapToMat(bmp: Bitmap, gray: Boolean): Mat {
        val m = Mat(bmp.height, bmp.width, CvType.CV_8UC4)
        org.opencv.android.Utils.bitmapToMat(bmp, m)
        if (gray) {
            val g = Mat()
            Imgproc.cvtColor(m, g, Imgproc.COLOR_RGBA2GRAY)
            m.release()
            return g
        }
        return m
    }

    private fun matchCv(screen: Bitmap, template: Bitmap, threshold: Float): MatchResult {
        val s = bitmapToMat(screen, true)
        val t = bitmapToMat(template, true)
        return try {
            val res = Mat()
            Imgproc.matchTemplate(s, t, res, Imgproc.TM_CCOEFF_NORMED)
            val mmr = Core.minMaxLoc(res)
            res.release()
            MatchResult(mmr.maxVal >= threshold, mmr.maxLoc.x.toInt(), mmr.maxLoc.y.toInt(), mmr.maxVal.toFloat())
        } finally {
            s.release(); t.release()
        }
    }

    /** Pure-Kotlin normalized cross-correlation (fallback, no native deps). */
    private fun matchNcc(screen: Bitmap, template: Bitmap, threshold: Float): MatchResult {
        val sw = screen.width; val sh = screen.height
        val tw = template.width; val th = template.height
        val sPx = IntArray(sw * sh); screen.getPixels(sPx, 0, sw, 0, 0, sw, sh)
        val tPx = IntArray(tw * th); template.getPixels(tPx, 0, tw, 0, 0, tw, th)
        val s = FloatArray(sw * sh) { grayOf(sPx[it]) }
        val t = FloatArray(tw * th) { grayOf(tPx[it]) }
        val tMean = t.average().toFloat()
        val tc = FloatArray(t.size) { t[it] - tMean }
        val tNorm = kotlin.math.sqrt(tc.sumOf { (it * it).toDouble() }).toFloat()
        if (tNorm < 1e-6f) return MatchResult(false, -1, -1, -1f)

        var best = -2f; var bx = -1; var by = -1
        for (y in 0..sh - th) {
            for (x in 0..sw - tw) {
                var sum = 0.0; var sq = 0.0; var numer = 0.0
                for (dy in 0 until th) {
                    val sRow = (y + dy) * sw + x
                    val tRow = dy * tw
                    for (dx in 0 until tw) {
                        val v = s[sRow + dx].toDouble()
                        sum += v; sq += v * v
                        numer += (v - 0.0) * tc[tRow + dx]
                    }
                }
                val n = (tw * th).toDouble()
                val mean = sum / n
                numer = 0.0
                for (dy in 0 until th) {
                    val sRow = (y + dy) * sw + x
                    val tRow = dy * tw
                    for (dx in 0 until tw) {
                        numer += (s[sRow + dx] - mean) * tc[tRow + dx]
                    }
                }
                val variance = (sq - sum * sum / n).coerceAtLeast(0.0)
                val denom = tNorm * kotlin.math.sqrt(variance)
                val score = if (denom > 1e-6) (numer / denom).toFloat() else -1f
                if (score > best) { best = score; bx = x; by = y }
            }
        }
        return MatchResult(best >= threshold, bx, by, best)
    }

    private fun grayOf(argb: Int): Float {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (0.299f * r + 0.587f * g + 0.114f * b)
    }
}
