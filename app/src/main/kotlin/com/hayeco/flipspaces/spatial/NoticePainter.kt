package com.hayeco.flipspaces.spatial

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.hayeco.flipspaces.core.Look
import com.hayeco.flipspaces.core.spatial.NoteRow
import com.hayeco.flipspaces.ui.LookType

/**
 * 1.6.17: one phone notification as a glass card in the Space: the app's round icon at the left, its name above the
 * notification's title, and the text under it in up to two lines. Painted with Android's Canvas into a
 * [CardTexture]; the same tokens as the Control Center's glass ([Look]).
 */
internal object NoticePainter {
    const val W = 1024
    const val H = 256

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconRect = android.graphics.Rect()

    private fun white(alpha: Float) = Color.argb((alpha * 255).toInt().coerceIn(0, 255), 255, 255, 255)

    /** Draws [row] filling the [W] by [H] card; [icon] is the app's round icon (null draws its initial). */
    fun paint(c: Canvas, row: NoteRow, icon: Bitmap?) {
        // The glass body, a soft light falling from the top, and the hairline rim, as the Control Center has them.
        val card = RectF(3f, 3f, W - 3f, H - 3f)
        fill.shader = LinearGradient(
            0f, 0f, 0f, H.toFloat(),
            Look.alpha(Look.GLASS_RAISED or 0xFF000000.toInt(), 0.95f),
            Look.alpha(Look.GLASS or 0xFF000000.toInt(), 0.95f),
            Shader.TileMode.CLAMP,
        )
        c.drawRoundRect(card, 46f, 46f, fill)
        fill.shader = null
        stroke.color = Look.RIM_FOCUS
        stroke.strokeWidth = 2.5f
        c.drawRoundRect(card, 46f, 46f, stroke)

        val iconSize = 96f
        val ix = 44f
        val iy = (H - iconSize) / 2f
        if (icon != null) {
            val r = RectF(ix, iy, ix + iconSize, iy + iconSize)
            c.drawBitmap(icon, null, r, iconPaint)
        } else {
            // No icon yet: a round badge with the app's initial, in the brand blue.
            fill.color = Look.ACCENT_DEEP
            c.drawCircle(ix + iconSize / 2f, iy + iconSize / 2f, iconSize / 2f, fill)
            text.typeface = LookType.medium
            text.textSize = 44f
            text.color = 0xFFFFFFFF.toInt()
            text.textAlign = Paint.Align.CENTER
            val initial = row.app.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
            c.drawText(initial, ix + iconSize / 2f, iy + iconSize / 2f + 16f, text)
            text.textAlign = Paint.Align.LEFT
        }

        val left = ix + iconSize + 32f
        val right = W - 40f
        text.typeface = LookType.regular
        text.textSize = 22f
        text.color = Look.INK_2
        text.letterSpacing = 0.06f
        c.drawText(oneLine(text, row.app.uppercase(), right - left), left, 74f, text)
        text.letterSpacing = 0f

        val title = if (row.title.isBlank()) row.app else row.title
        text.typeface = LookType.medium
        text.textSize = 33f
        text.color = Look.INK
        c.drawText(oneLine(text, title, right - left), left, 120f, text)

        if (row.text.isNotBlank()) {
            text.typeface = LookType.regular
            text.textSize = 25f
            text.color = white(0.78f)
            val lines = wrap(text, row.text, right - left, 2)
            var baseline = 162f
            for (l in lines) {
                c.drawText(l, left, baseline, text)
                baseline += 36f
            }
        }
    }

    /** [s] cut to fit [maxW], with an ellipsis when it had to be cut. */
    private fun oneLine(p: Paint, s: String, maxW: Float): String {
        if (p.measureText(s) <= maxW) return s
        val n = p.breakText(s, true, maxW - p.measureText("\u2026"), null)
        return s.substring(0, n.coerceAtLeast(0)) + "\u2026"
    }

    /** [s] broken into at most [maxLines] lines of [maxW]; the last line is ellipsized when text is left over. */
    private fun wrap(p: Paint, s: String, maxW: Float, maxLines: Int): List<String> {
        val out = ArrayList<String>(maxLines)
        var rest = s.replace('\n', ' ')
        while (rest.isNotEmpty() && out.size < maxLines) {
            val n = p.breakText(rest, true, maxW, null)
            if (n >= rest.length) {
                out += rest
                rest = ""
            } else if (out.size == maxLines - 1) {
                out += oneLine(p, rest, maxW)
                rest = ""
            } else {
                // Prefer ending the line at a space, if one is near the break.
                val space = rest.lastIndexOf(' ', n)
                val cut = if (space > (n * 0.6f).toInt()) space else n
                out += rest.substring(0, cut).trim()
                rest = rest.substring(cut).trim()
            }
        }
        return out
    }
}
