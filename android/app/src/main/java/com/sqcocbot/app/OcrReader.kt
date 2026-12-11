package com.sqcocbot.app

import android.graphics.Bitmap
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit

/**
 * On-device OCR (BLUEPRINT_V03 §6, Phase F3; mirror of core/ocr.py).
 *
 * ML Kit Text Recognition v2 (com.google.mlkit:text-recognition:16.0.0,
 * bundled Latin model): runs fully on-device, no network calls, no
 * tessdata downloads, no native .so of our own. Honest caveat: the
 * artifact resolves via Google Play Services at install time in the
 * Actions Gradle build; recognition itself needs no network and no
 * Play Services model download (bundled model). If ML Kit is absent
 * at runtime (e.g. stub build), every read returns null/empty and
 * steps fall back to template-first/guess-last with logging.
 *
 * Parsers mirror core/ocr.py exactly (amounts with k/M suffixes,
 * mm:ss / h:mm:ss timers, percents, count pairs) so the Python unit
 * tests define the expected behavior on both sides.
 */
object OcrReader {

    private const val TAG = "OcrReader"
    private const val TIMEOUT_S = 10L

    @Volatile
    private var recognizer: com.google.mlkit.vision.text.TextRecognizer? = null

    @Volatile
    private var warnedUnavailable = false

    /** One recognized text block/line with normalized bounds (0..1). */
    data class OcrLine(
        val text: String,
        val x0: Float = 0f, val y0: Float = 0f,
        val x1: Float = 1f, val y1: Float = 1f
    )

    private fun recognizer(): com.google.mlkit.vision.text.TextRecognizer? {
        recognizer?.let { return it }
        return try {
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                .also { recognizer = it }
        } catch (t: Throwable) {
            if (!warnedUnavailable) {
                warnedUnavailable = true
                Log.w(TAG, "ML Kit OCR unavailable (${t.message}); OCR reads disabled")
            }
            null
        }
    }

    fun available(): Boolean = recognizer() != null

    /**
     * Recognize [frame] (optionally cropped to [rectNorm] first).
     * Blocking with a timeout: steps run on the loop thread, so a
     * bounded wait is acceptable; on timeout/failure returns empty.
     * Bounds are normalized to the full frame.
     */
    fun readLines(frame: Bitmap, rectNorm: NormRect? = null): List<OcrLine> {
        val rec = recognizer() ?: return emptyList()
        val src = if (rectNorm != null) {
            Calibration.cropBitmap(frame, rectNorm) ?: return emptyList()
        } else frame
        val ox = if (rectNorm != null) rectNorm.x0 else 0f
        val oy = if (rectNorm != null) rectNorm.y0 else 0f
        val sx = if (rectNorm != null) (rectNorm.x1 - rectNorm.x0) else 1f
        val sy = if (rectNorm != null) (rectNorm.y1 - rectNorm.y0) else 1f
        return try {
            val image = InputImage.fromBitmap(src, 0)
            val result = Tasks.await(rec.process(image), TIMEOUT_S, TimeUnit.SECONDS)
            val lines = mutableListOf<OcrLine>()
            for (block in result.textBlocks) {
                for (line in block.lines) {
                    val b = line.boundingBox
                    val (lx0, ly0, lx1, ly1) = if (b != null && src.width > 0 && src.height > 0) {
                        listOf(
                            b.left.toFloat() / src.width, b.top.toFloat() / src.height,
                            b.right.toFloat() / src.width, b.bottom.toFloat() / src.height
                        )
                    } else listOf(0f, 0f, 1f, 1f)
                    lines += OcrLine(
                        line.text,
                        ox + lx0 * sx, oy + ly0 * sy,
                        ox + lx1 * sx, oy + ly1 * sy
                    )
                }
            }
            lines
        } catch (t: Throwable) {
            Log.w(TAG, "OCR failed: ${t.message}")
            emptyList()
        }
    }

    fun readAmount(frame: Bitmap, rectNorm: NormRect? = null): Int? =
        firstAmount(readLines(frame, rectNorm))

    fun readDuration(frame: Bitmap, rectNorm: NormRect? = null): Int? =
        firstDuration(readLines(frame, rectNorm))

    fun readPercent(frame: Bitmap, rectNorm: NormRect? = null): Float? =
        firstPercent(readLines(frame, rectNorm))

    fun readCountPair(frame: Bitmap, rectNorm: NormRect? = null): Pair<Int, Int>? =
        firstCountPair(readLines(frame, rectNorm))

    // ---- pure parsers (mirror core/ocr.py) -------------------------------

    private val amountRe = Regex("""(\d[\d.,]*)\s*([kKmMbB])?""")
    private val clockRe = Regex("""(\d+):(\d{1,2})(?::(\d{1,2}))?""")
    private val durRe = Regex("""(?:(\d+)\s*h)?\s*(?:(\d+)\s*m)?\s*(?:(\d+)\s*s)?""", RegexOption.IGNORE_CASE)
    private val percentRe = Regex("""(\d+(?:[.,]\d+)?)\s*%""")
    private val pairRe = Regex("""(\d+)\s*/\s*(\d+)""")

    fun parseAmount(text: String?): Int? {
        if (text == null) return null
        val m = amountRe.find(text) ?: return null
        var num = m.groupValues[1].replace(" ", "")
        val mult = when (m.groupValues[2].lowercase()) {
            "k" -> 1_000L; "m" -> 1_000_000L; "b" -> 1_000_000_000L; else -> 1L
        }
        try {
            if (num.contains(",") && num.contains(".")) {
                num = if (num.lastIndexOf(",") > num.lastIndexOf("."))
                    num.replace(".", "").replace(",", ".")
                else num.replace(",", "")
            } else if (num.contains(",")) {
                val parts = num.split(",")
                num = if (parts.size == 2 && parts[1].length != 3)
                    num.replace(",", ".") else num.replace(",", "")
            }
            return kotlin.math.round(num.toDouble() * mult).toInt()
        } catch (_: Exception) {
            return null
        }
    }

    fun parseDuration(text: String?): Int? {
        if (text == null) return null
        val s = text.trim()
        clockRe.find(s)?.let { m ->
            val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt()
            val c = m.groupValues.getOrNull(3)?.toIntOrNull()
            return if (c != null) a * 3600 + b * 60 + c else a * 60 + b
        }
        val m = durRe.find(s.lowercase()) ?: return null
        val groups = listOf(1, 2, 3).map { m.groupValues.getOrNull(it) }
        // F4 alignment: no duration token at all -> null; a present-but-
        // zero duration ("0h") is a real reading -> 0 on BOTH sides
        // (Python returns 0; Kotlin previously returned null).
        if (groups.all { it.isNullOrEmpty() }) return null
        val (h, mi, sec) = groups.map { it?.toIntOrNull() ?: 0 }
        return h * 3600 + mi * 60 + sec
    }

    fun parsePercent(text: String?): Float? {
        if (text == null) return null
        val m = percentRe.find(text) ?: return null
        return m.groupValues[1].replace(",", ".").toFloatOrNull()
    }

    fun parseCountPair(text: String?): Pair<Int, Int>? {
        if (text == null) return null
        val m = pairRe.find(text) ?: return null
        return m.groupValues[1].toInt() to m.groupValues[2].toInt()
    }

    fun firstAmount(lines: List<OcrLine>): Int? =
        lines.firstNotNullOfOrNull { parseAmount(it.text) }

    fun firstDuration(lines: List<OcrLine>): Int? =
        lines.firstNotNullOfOrNull { parseDuration(it.text) }

    fun firstPercent(lines: List<OcrLine>): Float? =
        lines.firstNotNullOfOrNull { parsePercent(it.text) }

    fun firstCountPair(lines: List<OcrLine>): Pair<Int, Int>? =
        lines.firstNotNullOfOrNull { parseCountPair(it.text) }
}
