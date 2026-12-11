package com.sqcocbot.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.sqcocbot.app.R

/**
 * F1 custom views (BLUEPRINT_V03 §2 components). Colors resolve from the
 * active sq* theme attrs, so all three themes work without code changes.
 */

/** Circular progress ring with the percent drawn in the middle by the
 *  host (bind a TextView over it, or use [ProgressRing.setProgress]). */
class ProgressRing @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var progress: Int = 0
        set(value) {
            field = value.coerceIn(0, 100)
            invalidate()
        }

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }

    init {
        val ta = context.obtainStyledAttributes(attrs, R.styleable.ProgressRing)
        progress = ta.getInt(R.styleable.ProgressRing_ringProgress, 0)
        val ring = ta.getColor(
            R.styleable.ProgressRing_ringColor,
            resolveAttr(context, R.attr.sqAccent)
        )
        ta.recycle()
        arcPaint.color = ring
        trackPaint.color = resolveAttr(context, R.attr.sqBorder)
        labelPaint.color = resolveAttr(context, R.attr.sqText)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val stroke = minOf(width, height) * 0.09f
        trackPaint.strokeWidth = stroke
        arcPaint.strokeWidth = stroke
        labelPaint.textSize = minOf(width, height) * 0.22f
        val inset = stroke / 2f + 2f
        val box = RectF(inset, inset, width - inset, height - inset)
        canvas.drawArc(box, 0f, 360f, false, trackPaint)
        if (progress > 0) {
            canvas.drawArc(box, -90f, progress * 3.6f, false, arcPaint)
        }
        val label = "$progress%"
        val baseline = height / 2f - (labelPaint.descent() + labelPaint.ascent()) / 2f
        canvas.drawText(label, width / 2f, baseline, labelPaint)
    }

    private fun resolveAttr(ctx: Context, attr: Int): Int {
        val tv = android.util.TypedValue()
        ctx.theme.resolveAttribute(attr, tv, true)
        return tv.data
    }
}

/** Horizontal resource bar (gold/elixir/dark/BB colors via resColor attr
 *  or the sqRes* theme attrs). Chunk is drawn proportionally. */
class ResourceBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var progress: Int = 0
        set(value) {
            field = value.coerceIn(0, 100)
            invalidate()
        }

    var resColor: Int = 0
        set(value) {
            field = value
            invalidate()
        }

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val chunkPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        val ta = context.obtainStyledAttributes(attrs, R.styleable.ResourceBar)
        progress = ta.getInt(R.styleable.ResourceBar_resProgress, 0)
        resColor = ta.getColor(
            R.styleable.ResourceBar_resColor,
            resolveAttr(context, R.attr.sqResGold)
        )
        ta.recycle()
        trackPaint.color = resolveAttr(context, R.attr.sqPanel2)
        chunkPaint.color = resColor
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val radius = height / 2f
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, trackPaint)
        if (progress > 0) {
            chunkPaint.color = resColor
            val w = width * progress / 100f
            canvas.drawRoundRect(0f, 0f, w, height.toFloat(), radius, radius, chunkPaint)
        }
    }

    private fun resolveAttr(ctx: Context, attr: Int): Int {
        val tv = android.util.TypedValue()
        ctx.theme.resolveAttribute(attr, tv, true)
        return tv.data
    }
}
