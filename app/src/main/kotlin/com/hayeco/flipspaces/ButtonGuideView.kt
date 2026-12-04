package com.hayeco.flipspaces

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import android.view.Gravity
import android.widget.FrameLayout
import com.hayeco.flipspaces.core.Look
import com.hayeco.flipspaces.core.pointer.ButtonGuide

/**
 * 1.6.38 (Mike, 28 Nov 2026: "a helpful visual guide on their trackpad screen just showing what each button does"): the
 * trackpad dimmed, each of its buttons left lit in a ring with a short label over it ([ButtonGuide] places them), a line
 * about the pad itself and Got it. A tap anywhere closes it, as Got it does. [PadScreen] gives it the buttons' boxes.
 */
internal class ButtonGuideView(context: Context, private val onDone: () -> Unit) : FrameLayout(context) {
    /** A button to explain: its box in this view's pixels, and what it does. */
    data class Target(val rect: RectF, val text: String)

    private var targets: List<Target> = emptyList()
    private var placed: List<ButtonGuide.Placed> = emptyList()
    private val texts = ArrayList<StaticLayout>()

    /**
     * Seen on the emulator in a Flip 7's portrait layout: Curve and Lock sit right over the bar's Home, and six labels do
     * not fit over that crowded bottom without covering a button or each other. Then each lit button gets a number, and
     * the labels are a numbered list in the pad's empty middle ([legend]); landscape keeps its labels over the buttons.
     */
    private var legend = false
    private val numbers = ArrayList<Int>()
    private var legendBox = RectF()
    private val legendRows = ArrayList<Pair<Float, StaticLayout>>()
    private fun dp(v: Float) = context.dpf(v)

    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12.5f, resources.displayMetrics)
        typeface = com.hayeco.flipspaces.ui.LookType.regular
    }
    private val scrim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xEB000000.toInt() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
        color = Look.ACCENT
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
        color = Look.ACCENT
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Look.ACCENT }
    private val card = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Look.GLASS_RAISED or 0xFF000000.toInt() }
    private val cardEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = 0x33FFFFFF
    }
    private val holes = Path().apply { fillType = Path.FillType.EVEN_ODD }
    private val badgeText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF0B0F14.toInt()
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
        typeface = com.hayeco.flipspaces.ui.LookType.medium
        textAlign = Paint.Align.CENTER
    }
    private val legendText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 15f, resources.displayMetrics)
        typeface = com.hayeco.flipspaces.ui.LookType.regular
    }
    private val badgeR get() = dp(11f)

    private val padLine = context.padText(context.getString(R.string.pad_guide_pad), 17f, 0xFFFFFFFF.toInt(), bold = true).apply {
        gravity = Gravity.CENTER
    }
    private val gotIt = context.padText(context.getString(R.string.pad_guide_got_it), 15f, 0xFF222222.toInt(), bold = true).apply {
        gravity = Gravity.CENTER
        setBackgroundResource(R.drawable.bg_pad_button_light)
        setPadding(context.dp(28f), 0, context.dp(28f), 0)
        setOnClickListener { onDone() }
    }

    init {
        setWillNotDraw(false)
        isClickable = true
        setOnClickListener { onDone() }
        addView(padLine, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(gotIt, LayoutParams(LayoutParams.WRAP_CONTENT, context.dp(46f)))
    }

    /** The buttons to explain, in this view's pixels. */
    fun show(targets: List<Target>) {
        // Called on each of the trackpad's layouts: the same buttons again lay nothing out again.
        if (targets == this.targets) return
        this.targets = targets
        requestLayout()
        invalidate()
    }

    private val hole = dp(4f)
    private val padH = dp(10f)
    private val padV = dp(7f)

    private fun layoutFor(i: Int, w: Float): StaticLayout =
        StaticLayout.Builder.obtain(targets[i].text, 0, targets[i].text.length, labelPaint, (w - 2 * padH).toInt().coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .build()

    private fun longestWord(): Float =
        targets.flatMap { it.text.split(' ', ' ') }.maxOfOrNull { labelPaint.measureText(it) } ?: 0f

    /**
     * Each button's ring, [hole] outside it, but where two rings would meet (the bar's segments touch) each stops halfway
     * between, with a small gap, so no two overlap.
     */
    private fun rings(): List<RectF> {
        val out = targets.map { RectF(it.rect).apply { inset(-hole, -hole) } }
        val gap = dp(3f)
        for (i in out.indices) for (j in out.indices) {
            if (i == j) continue
            val a = out[i]
            val o = targets[j].rect
            val sameRow = a.top < o.bottom && o.top < a.bottom
            if (!sameRow) continue
            if (o.left >= targets[i].rect.right && a.right > o.left - gap) a.right = (targets[i].rect.right + o.left) / 2f - gap / 2f
            if (o.right <= targets[i].rect.left && a.left < o.right + gap) a.left = (o.right + targets[i].rect.left) / 2f + gap / 2f
        }
        return out
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = (r - l).toFloat()
        val h = (b - t).toFloat()
        val heights = HashMap<Pair<Int, Float>, Float>()
        val boxes = targets.map { ButtonGuide.Box(it.rect.left - hole, it.rect.top - hole, it.rect.right + hole, it.rect.bottom + hole) }
        placed = ButtonGuide.place(
            buttons = boxes,
            preferred = boxes.map { ButtonGuide.labelWidth(it.width, dp(100f), dp(150f), dp(8f)) },
            // Never narrower than the longest word (a narrow label broke "windows" in two on the Flip 7 in portrait).
            minWidth = maxOf(dp(64f), longestWord() + 2 * padH + dp(4f)),
            heightFor = { i, lw -> heights.getOrPut(i to lw) { layoutFor(i, lw).height + 2 * padV } },
            screenWidth = w,
            screenHeight = h,
            minTop = dp(12f),
            gap = dp(12f),
            margin = dp(8f),
        )
        texts.clear()
        placed.forEachIndexed { i, p -> texts += layoutFor(i, p.label.width) }
        // Labels over the buttons only where every one is clear of every button and of each other.
        val labelBoxes = placed.map { it.label }
        legend = labelBoxes.withIndex().any { (i, lb) ->
            boxes.any { it.overlaps(lb) } || labelBoxes.withIndex().any { (j, o) -> j != i && o.overlaps(lb) } ||
                lb.left < 0f || lb.right > w || lb.top < 0f || lb.bottom > h
        }
        // Numbered from the top, then left to right, as the list reads.
        val order = targets.indices.sortedWith(compareBy({ (targets[it].rect.top / dp(24f)).toInt() }, { targets[it].rect.left }))
        numbers.clear()
        repeat(targets.size) { numbers += 0 }
        order.forEachIndexed { n, i -> numbers[i] = n + 1 }
        // The pad's line and Got it, centred in the widest clear band between what is at the top and the labels below.
        padLine.measure(MeasureSpec.makeMeasureSpec(minOf(w - dp(48f), dp(340f)).toInt(), MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        gotIt.measure(MeasureSpec.makeMeasureSpec(w.toInt(), MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(context.dp(46f), MeasureSpec.EXACTLY))
        var blockH = padLine.measuredHeight + dp(18f) + gotIt.measuredHeight
        legendRows.clear()
        if (legend) {
            val lw = minOf(w - dp(48f), dp(360f))
            val textW = (lw - 2 * dp(16f) - 2 * badgeR - dp(12f)).toInt().coerceAtLeast(1)
            var y = dp(14f)
            for (i in order) {
                val sl = StaticLayout.Builder.obtain(targets[i].text, 0, targets[i].text.length, legendText, textW).setIncludePad(false).build()
                legendRows += y to sl
                y += maxOf(sl.height.toFloat(), 2 * badgeR) + dp(10f)
            }
            val lh = y + dp(4f)
            legendBox = RectF(0f, 0f, lw, lh)
            blockH += lh + dp(22f)
        }
        val things = boxes + (if (legend) emptyList() else placed.map { it.label })
        val upper = things.filter { (it.top + it.bottom) / 2f < h / 2f }.maxOfOrNull { it.bottom } ?: 0f
        val lower = things.filter { (it.top + it.bottom) / 2f >= h / 2f }.minOfOrNull { it.top } ?: h
        val bandTop = maxOf(upper, dp(56f))
        var top = (bandTop + (lower - bandTop - blockH) / 2f).coerceAtLeast(bandTop).toInt()
        if (legend) {
            legendBox.offsetTo((w - legendBox.width()) / 2f, top.toFloat())
            top += (legendBox.height() + dp(22f)).toInt()
        }
        val lineW = padLine.measuredWidth
        padLine.layout(((w - lineW) / 2f).toInt(), top, ((w + lineW) / 2f).toInt(), top + padLine.measuredHeight)
        val gotTop = top + padLine.measuredHeight + dp(18f).toInt()
        val gotW = maxOf(gotIt.measuredWidth, context.dp(140f))
        // Measured again at the width it is laid out at, so its text is centred in it.
        gotIt.measure(MeasureSpec.makeMeasureSpec(gotW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(context.dp(46f), MeasureSpec.EXACTLY))
        gotIt.layout(((w - gotW) / 2f).toInt(), gotTop, ((w + gotW) / 2f).toInt(), gotTop + gotIt.measuredHeight)
    }

    override fun onDraw(canvas: Canvas) {
        val radius = dp(14f)
        holes.reset()
        holes.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        val rects = rings()
        for (rc in rects) holes.addRoundRect(rc, radius, radius, Path.Direction.CW)
        canvas.drawPath(holes, scrim)
        for (rc in rects) canvas.drawRoundRect(rc, radius, radius, ring)
        if (legend) {
            // A number on each lit button's corner, and the list with the same numbers.
            for ((i, rc) in rects.withIndex()) badge(canvas, rc.left + badgeR * 0.6f, rc.top + badgeR * 0.6f, numbers.getOrElse(i) { 0 })
            val box = legendBox
            canvas.drawRoundRect(box, dp(16f), dp(16f), card)
            canvas.drawRoundRect(box, dp(16f), dp(16f), cardEdge)
            for ((n, row) in legendRows.withIndex()) {
                val (y, sl) = row
                val rowH = maxOf(sl.height.toFloat(), 2 * badgeR)
                badge(canvas, box.left + dp(16f) + badgeR, box.top + y + rowH / 2f, n + 1)
                canvas.save()
                canvas.translate(box.left + dp(16f) + 2 * badgeR + dp(12f), box.top + y + (rowH - sl.height) / 2f)
                sl.draw(canvas)
                canvas.restore()
            }
            return
        }
        for ((i, p) in placed.withIndex()) {
            val rc = rects.getOrNull(i) ?: continue
            val (from, to) = if (p.above) p.label.bottom to rc.top else p.label.top to rc.bottom
            canvas.drawLine(p.lineX, from, p.lineX, to, line)
            canvas.drawCircle(p.lineX, to, dp(3f), dot)
        }
        val labelRadius = dp(12f)
        for ((i, p) in placed.withIndex()) {
            val text = texts.getOrNull(i) ?: continue
            val box = RectF(p.label.left, p.label.top, p.label.right, p.label.bottom)
            canvas.drawRoundRect(box, labelRadius, labelRadius, card)
            canvas.drawRoundRect(box, labelRadius, labelRadius, cardEdge)
            canvas.save()
            canvas.translate(box.left + padH, box.top + (box.height() - text.height) / 2f)
            text.draw(canvas)
            canvas.restore()
        }
    }

    private fun badge(canvas: Canvas, cx: Float, cy: Float, n: Int) {
        canvas.drawCircle(cx, cy, badgeR, dot)
        val fm = badgeText.fontMetrics
        canvas.drawText(n.toString(), cx, cy - (fm.ascent + fm.descent) / 2f, badgeText)
    }
}
