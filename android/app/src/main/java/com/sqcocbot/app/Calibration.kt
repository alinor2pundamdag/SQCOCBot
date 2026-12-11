package com.sqcocbot.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.util.Log
import android.view.MotionEvent
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Calibration packs (BLUEPRINT_V03 §7, Phase F3; mirror of
 * core/calibration.py).
 *
 * A pack is a per-device set of real-screen template crops under
 * templates/packs/<device-profile>/ plus a pack.json manifest
 * (version, device profile, entries{name,file,rect_norm,threshold,
 * scale,created,calibrated,source}). The wizard (Emulator page)
 * captures the current MediaProjection frame, the user drags a
 * rectangle over it ([CropOverlayView], normalized 0..1 coords),
 * test-matches, and saves here. TemplateLoader precedence: active
 * calibrated pack > templates/ override > mapping.json > basename.
 */

/** Normalized crop rectangle, 0..1 in both axes. */
data class NormRect(val x0: Float, val y0: Float, val x1: Float, val y1: Float) {
    fun toJson(): JSONArray = JSONArray().put(x0.toDouble()).put(y0.toDouble())
        .put(x1.toDouble()).put(y1.toDouble())

    companion object {
        fun fromJson(a: JSONArray?): NormRect? {
            if (a == null || a.length() < 4) return null
            return NormRect(a.optDouble(0).toFloat(), a.optDouble(1).toFloat(),
                a.optDouble(2).toFloat(), a.optDouble(3).toFloat())
        }
    }
}

/** One calibrated template entry from pack.json. */
data class PackEntry(
    val name: String,
    val file: String,
    val rectNorm: NormRect?,
    val threshold: Float = 0.8f,
    val scale: Float = 1f,
    val created: Double = 0.0,
    val calibrated: Boolean = true,
    val source: String = "calibration"
)

object Calibration {

    private const val TAG = "Calibration"
    const val PACK_VERSION = 1
    const val DEFAULT_THRESHOLD = 0.8f

    /** Pixel rect (any corner order) -> normalized rect clamped to frame. */
    fun normalizeRect(x0: Float, y0: Float, x1: Float, y1: Float, w: Int, h: Int): NormRect? {
        if (w <= 0 || h <= 0) return null
        val loX = minOf(x0, x1); val hiX = maxOf(x0, x1)
        val loY = minOf(y0, y1); val hiY = maxOf(y0, y1)
        val r = NormRect(
            (loX / w).coerceIn(0f, 1f), (loY / h).coerceIn(0f, 1f),
            (hiX / w).coerceIn(0f, 1f), (hiY / h).coerceIn(0f, 1f)
        )
        return if (r.x1 <= r.x0 || r.y1 <= r.y0) null else r
    }

    /**
     * Normalized rect -> pixel (x, y, w, h) clamped to the frame.
     * Rounding rule (F4, both sides): floor(x + 0.5) (half-up) — NOT
     * truncation (Float.toInt) and NOT Python round() (banker's);
     * the two old rules differed by 1px at .5 boundaries.
     */
    fun rectToPixels(r: NormRect, w: Int, h: Int): IntArray {
        fun halfUp(v: Float): Int = kotlin.math.floor(v + 0.5f).toInt()
        val x = halfUp(r.x0 * w).coerceIn(0, (w - 1).coerceAtLeast(0))
        val y = halfUp(r.y0 * h).coerceIn(0, (h - 1).coerceAtLeast(0))
        val x1 = halfUp(r.x1 * w).coerceIn(x + 1, w)
        val y1 = halfUp(r.y1 * h).coerceIn(y + 1, h)
        return intArrayOf(x, y, x1 - x, y1 - y)
    }

    fun cropBitmap(frame: Bitmap, r: NormRect): Bitmap? {
        val p = rectToPixels(r, frame.width, frame.height)
        return try {
            Bitmap.createBitmap(frame, p[0], p[1], p[2], p[3])
        } catch (t: Throwable) {
            Log.w(TAG, "crop failed: ${t.message}")
            null
        }
    }

    /** Stable pack directory name, e.g. honor200pro-2400x1080-440dpi. */
    fun deviceProfileName(model: String, w: Int, h: Int, dpi: Int): String {
        val slug = model.lowercase().map { if (it.isLetterOrDigit()) it else '-' }
            .joinToString("").trim('-').ifEmpty { "device" }
        // F4 DPI bucket rule (both sides): ((dpi + 20) / 40) * 40 —
        // half-up to the nearest 40 (260->280, 420->440, 440->440).
        // Python round() was banker's (420->400); integer formula wins.
        val bucket = if (dpi > 0) ((dpi + 20) / 40) * 40 else 0
        return "$slug-${w}x${h}-${bucket}dpi"
    }

    fun currentProfile(context: Context): String {
        val m = context.resources.displayMetrics
        return deviceProfileName(Build.MODEL ?: "device", m.widthPixels, m.heightPixels, m.densityDpi)
    }

    fun packDir(context: Context, profile: String): File =
        File(File(context.filesDir, "templates/packs"), profile)

    /** Load pack.json entries from [dir]; empty when absent/unreadable. */
    fun loadPack(dir: File): Map<String, PackEntry> {
        val mf = File(dir, "pack.json")
        if (!mf.isFile) return emptyMap()
        return try {
            val doc = JSONObject(mf.readText())
            val arr = doc.optJSONArray("entries") ?: JSONArray()
            val out = mutableMapOf<String, PackEntry>()
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                val name = e.optString("name")
                if (name.isEmpty()) continue
                out[name] = PackEntry(
                    name = name,
                    file = e.optString("file"),
                    rectNorm = NormRect.fromJson(e.optJSONArray("rect_norm")),
                    threshold = e.optDouble("threshold", DEFAULT_THRESHOLD.toDouble()).toFloat(),
                    scale = e.optDouble("scale", 1.0).toFloat(),
                    created = e.optDouble("created", 0.0),
                    calibrated = e.optBoolean("calibrated", true),
                    source = e.optString("source", "calibration")
                )
            }
            out
        } catch (t: Throwable) {
            Log.w(TAG, "pack.json unreadable in $dir: ${t.message}")
            emptyMap()
        }
    }

    /**
     * Save one calibrated crop into [dir]: writes <name>.webp (PNG
     * fallback) and merges the entry into pack.json. Returns the entry.
     */
    fun saveEntry(
        dir: File, profile: String, name: String, crop: Bitmap, rect: NormRect,
        threshold: Float = DEFAULT_THRESHOLD, scale: Float = 1f,
        device: Map<String, Any?> = emptyMap()
    ): PackEntry {
        dir.mkdirs()
        val fname = "$name.webp"
        val out = File(dir, fname)
        val ok = try {
            // WEBP_LOSSY needs API 30; WEBP (deprecated alias) works 26+.
            @Suppress("DEPRECATION")
            FileOutputStream(out).use { crop.compress(Bitmap.CompressFormat.WEBP, 90, it) }
        } catch (t: Throwable) {
            Log.w(TAG, "webp save failed, trying png: ${t.message}")
            false
        }
        val file = if (ok) fname else {
            val png = "$name.png"
            FileOutputStream(File(dir, png)).use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
            png
        }
        val entry = PackEntry(
            name = name, file = file, rectNorm = rect, threshold = threshold,
            scale = scale, created = System.currentTimeMillis() / 1000.0,
            calibrated = true, source = "calibration"
        )
        val entries = loadPack(dir).toMutableMap()
        entries[name] = entry
        val doc = JSONObject()
            .put("version", PACK_VERSION)
            .put("profile", profile)
            .put("device", JSONObject(device))
        val arr = JSONArray()
        for (e in entries.values.sortedBy { it.name }) {
            arr.put(JSONObject()
                .put("name", e.name).put("file", e.file)
                .put("rect_norm", e.rectNorm?.toJson() ?: JSONArray())
                .put("threshold", e.threshold.toDouble())
                .put("scale", e.scale.toDouble())
                .put("created", e.created)
                .put("calibrated", e.calibrated)
                .put("source", e.source))
        }
        doc.put("entries", arr)
        File(dir, "pack.json").writeText(doc.toString(2))
        Log.i(TAG, "calibrated $name -> $file (pack $profile)")
        return entry
    }

    /** Wizard test-match: matcher on the current frame (mirror of
     *  core/calibration.py::test_match). */
    fun testMatch(frame: Bitmap, template: Bitmap, threshold: Float): MatchResult =
        TemplateMatcher.findTemplate(frame, template, threshold)

    // ---- F6 zip export/import (BLUEPRINT_V03 §7 step 7) ----------------
    // Flat zip: pack.json + entry images at the archive root. Import
    // validates the manifest fully in memory BEFORE writing anything
    // (version, entries, bare filenames, rects, thresholds, sizes,
    // no traversal) — mirror of core/calibration.py import_pack_zip.

    const val MAX_PACK_ENTRIES = 512
    const val MAX_PACK_BYTES: Long = 64L * 1024 * 1024 // 64 MiB

    /** Entry file must be a bare .webp/.png filename (no dirs). */
    private fun safePackFilename(name: String): String {
        val base = File(name).name
        require(base == name && base.isNotEmpty() && base != "." && base != "..") {
            "unsafe pack entry file: $name"
        }
        require(base.endsWith(".webp", ignoreCase = true) ||
            base.endsWith(".png", ignoreCase = true)) {
            "unsupported pack entry file: $name"
        }
        return base
    }

    /** Validate a parsed pack.json; returns entries. Throws on any
     *  structural problem (mirror of validate_pack_manifest). */
    fun validatePackManifest(doc: JSONObject): List<PackEntry> {
        require(doc.optInt("version", 0) == PACK_VERSION) {
            "unsupported pack version: ${doc.optInt("version", 0)}"
        }
        val arr = doc.optJSONArray("entries")
            ?: throw IllegalArgumentException("pack manifest has no entries")
        require(arr.length() in 1..MAX_PACK_ENTRIES) {
            "pack entry count out of range: ${arr.length()}"
        }
        val out = mutableListOf<PackEntry>()
        val seen = mutableSetOf<String>()
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i)
                ?: throw IllegalArgumentException("pack entry is not an object")
            val name = e.optString("name")
            require(name.isNotEmpty() && '/' !in name && '\\' !in name) {
                "unsafe pack entry name: $name"
            }
            require(seen.add(name)) { "duplicate pack entry: $name" }
            val fname = safePackFilename(e.optString("file"))
            val rect = NormRect.fromJson(e.optJSONArray("rect_norm"))
                ?: throw IllegalArgumentException("bad rect_norm for entry $name")
            require(rect.x0 >= 0f && rect.x0 < rect.x1 && rect.x1 <= 1f &&
                rect.y0 >= 0f && rect.y0 < rect.y1 && rect.y1 <= 1f) {
                "degenerate rect_norm for entry $name"
            }
            val thr = e.optDouble("threshold", DEFAULT_THRESHOLD.toDouble())
            require(thr > 0.0 && thr <= 1.0) { "bad threshold for entry $name" }
            out += PackEntry(
                name = name, file = fname, rectNorm = rect,
                threshold = thr.toFloat(),
                scale = e.optDouble("scale", 1.0).toFloat(),
                created = e.optDouble("created", 0.0),
                calibrated = e.optBoolean("calibrated", true),
                source = e.optString("source", "calibration")
            )
        }
        return out
    }

    /** Write the pack at [dir] (manifest + entry images) as a flat zip. */
    fun exportPackZip(dir: File, out: File): File {
        val entries = loadPack(dir)
        require(entries.isNotEmpty()) { "pack is empty: $dir" }
        out.parentFile?.mkdirs()
        ZipOutputStream(FileOutputStream(out)).use { zos ->
            zos.putNextEntry(ZipEntry("pack.json"))
            File(dir, "pack.json").inputStream().use { it.copyTo(zos) }
            zos.closeEntry()
            for (e in entries.values) {
                val src = File(dir, e.file)
                require(src.isFile) { "pack entry image missing: ${e.file}" }
                zos.putNextEntry(ZipEntry(e.file))
                src.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
        return out
    }

    /**
     * Validate + install a pack zip into packsRoot/<profile>/.
     * Returns the installed profile name. Throws on any validation
     * failure; nothing is written unless the whole zip validates.
     */
    fun importPackZip(zip: File, packsRoot: File): String {
        ZipFile(zip).use { zf ->
            val infos = zf.entries().toList()
            require(infos.any { it.name == "pack.json" }) {
                "pack zip has no pack.json manifest"
            }
            require(infos.size <= MAX_PACK_ENTRIES + 1) {
                "pack zip has too many files: ${infos.size}"
            }
            require(infos.sumOf { it.size } <= MAX_PACK_BYTES) {
                "pack zip too large"
            }
            for (info in infos) {
                require(!info.name.startsWith("/") && !info.name.startsWith("\\") &&
                    ".." !in info.name.split('/')) {
                    "unsafe path in pack zip: ${info.name}"
                }
            }
            val doc = JSONObject(
                zf.getInputStream(zf.getEntry("pack.json")).readBytes()
                    .toString(Charsets.UTF_8))
            val entries = validatePackManifest(doc)
            val profile = doc.optString("profile").trim()
            require(profile.isNotEmpty() && '/' !in profile && '\\' !in profile &&
                profile != "." && profile != "..") {
                "unsafe pack profile: $profile"
            }
            val names = infos.map { it.name }.toSet()
            val blobs = mutableMapOf<String, ByteArray>()
            for (e in entries) {
                require(e.file in names) { "pack zip missing entry image: ${e.file}" }
                blobs[e.file] = zf.getInputStream(zf.getEntry(e.file)).readBytes()
            }
            val root = File(packsRoot, profile)
            root.mkdirs()
            for ((fname, data) in blobs) File(root, fname).writeBytes(data)
            // Re-write a normalized manifest (sorted entries, same shape
            // as saveEntry) so the installed pack is canonical.
            val arr = JSONArray()
            for (e in entries.sortedBy { it.name }) {
                arr.put(JSONObject()
                    .put("name", e.name).put("file", e.file)
                    .put("rect_norm", e.rectNorm?.toJson() ?: JSONArray())
                    .put("threshold", e.threshold.toDouble())
                    .put("scale", e.scale.toDouble())
                    .put("created", e.created)
                    .put("calibrated", e.calibrated)
                    .put("source", e.source))
            }
            val outDoc = JSONObject()
                .put("version", PACK_VERSION)
                .put("profile", profile)
                .put("device", doc.optJSONObject("device") ?: JSONObject())
                .put("entries", arr)
            File(root, "pack.json").writeText(outDoc.toString(2))
            Log.i(TAG, "imported pack $profile (${entries.size} entries)")
            return profile
        }
    }
}

/** Set while the user drags a crop rect; MainActivity swipe guard reads
 *  it (BLUEPRINT §3: swipe disabled while calibration crop is active). */
object CropTouchState {
    @Volatile
    var active: Boolean = false
}

/**
 * Screenshot preview + drag-rectangle selector for the wizard.
 * Shows the captured frame scaled to fit; a touch drag draws a rect
 * (stored normalized 0..1 against the *frame*, not the view).
 */
class CropOverlayView(context: Context) : View(context) {

    var frame: Bitmap? = null
        private set

    /** Current selection in frame-normalized coords; null = none yet. */
    var rectNorm: NormRect? = null
        private set

    private var startX = 0f
    private var startY = 0f
    private var curX = 0f
    private var curY = 0f
    private var dragging = false

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = android.graphics.Color.rgb(242, 182, 50)
    }
    private val dimPaint = Paint().apply {
        color = android.graphics.Color.argb(110, 0, 0, 0)
    }

    fun setFrame(bmp: Bitmap?) {
        frame = bmp
        rectNorm = null
        dragging = false
        invalidate()
    }

    /** Map a view point to frame-normalized coords (fit-center scale). */
    private fun viewToNorm(vx: Float, vy: Float): Pair<Float, Float>? {
        val bmp = frame ?: return null
        val scale = minOf(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
        if (scale <= 0f) return null
        val ox = (width - bmp.width * scale) / 2f
        val oy = (height - bmp.height * scale) / 2f
        val nx = ((vx - ox) / (bmp.width * scale)).coerceIn(0f, 1f)
        val ny = ((vy - oy) / (bmp.height * scale)).coerceIn(0f, 1f)
        return nx to ny
    }

    private fun normToViewRect(r: NormRect): RectF {
        val bmp = frame ?: return RectF()
        val scale = minOf(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
        val ox = (width - bmp.width * scale) / 2f
        val oy = (height - bmp.height * scale) / 2f
        return RectF(
            ox + r.x0 * bmp.width * scale, oy + r.y0 * bmp.height * scale,
            ox + r.x1 * bmp.width * scale, oy + r.y1 * bmp.height * scale
        )
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val p = viewToNorm(ev.x, ev.y) ?: return false
                startX = p.first; startY = p.second
                curX = p.first; curY = p.second
                dragging = true
                CropTouchState.active = true
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) return false
                val p = viewToNorm(ev.x, ev.y) ?: return true
                curX = p.first; curY = p.second
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                CropTouchState.active = false
                if (dragging) {
                    dragging = false
                    val bmp = frame
                    rectNorm = if (bmp != null) {
                        Calibration.normalizeRect(
                            startX * bmp.width, startY * bmp.height,
                            curX * bmp.width, curY * bmp.height,
                            bmp.width, bmp.height
                        )
                    } else null
                    invalidate()
                }
                return true
            }
        }
        return super.onTouchEvent(ev)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = frame ?: return
        val scale = minOf(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
        if (scale <= 0f) return
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val ox = (width - dw) / 2f
        val oy = (height - dh) / 2f
        canvas.drawBitmap(bmp, null, RectF(ox, oy, ox + dw, oy + dh), null)
        val live = if (dragging) {
            NormRect(minOf(startX, curX), minOf(startY, curY),
                maxOf(startX, curX), maxOf(startY, curY))
        } else rectNorm
        if (live != null && live.x1 > live.x0 && live.y1 > live.y0) {
            val vr = normToViewRect(live)
            canvas.drawRect(0f, 0f, width.toFloat(), vr.top, dimPaint)
            canvas.drawRect(0f, vr.bottom, width.toFloat(), height.toFloat(), dimPaint)
            canvas.drawRect(0f, vr.top, vr.left, vr.bottom, dimPaint)
            canvas.drawRect(vr.right, vr.top, width.toFloat(), vr.bottom, dimPaint)
            canvas.drawRect(vr, paint)
        }
    }
}
