package com.gever.notepro

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Icons of the selection menu, drawn in code (our own simple line drawings on a 24 x 24 grid). */
enum class Glyph { STYLE, COPY, CUT, PASTE, DUPLICATE, LOCK, UNLOCK, DESELECT, DELETE, GROUP, UNGROUP, STICKER,
    MIRROR_H, MIRROR_V, FRONT, BACK, FORWARD, BACKWARD, TEXT, EDIT,
    // menus (UI round 1, 2026-12-12)
    IMAGE, CAMERA, PDF, FORMULA, NOTE, TEXTBOX, PAPER, SHAPES, ERASER, FINGER, TOOLBAR, PULSE, SETTINGS,
    FOLDER, FOLDER_NEW, STAR, MOVE, NEW_NOTE, PAGE_ADD, BOOKMARK, CLEAR, TEMPLATE, HAND, IMPORT }

class GlyphDrawable(private val g: Glyph, private val tint: Int) : Drawable() {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.7f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = tint
    }
    private val dash = Paint(line).apply { pathEffect = DashPathEffect(floatArrayOf(2f, 2f), 0f) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tint }
    private val p = Path()

    override fun draw(c: Canvas) {
        val b = bounds
        c.save(); c.translate(b.left.toFloat(), b.top.toFloat()); c.scale(b.width() / 24f, b.height() / 24f)
        when (g) {
            Glyph.STYLE -> {           // six-colour ring
                val cols = intArrayOf(0xFFE53935.toInt(), 0xFFFB8C00.toInt(), 0xFFFDD835.toInt(), 0xFF43A047.toInt(), 0xFF1E88E5.toInt(), 0xFF8E24AA.toInt())
                val r = RectF(3f, 3f, 21f, 21f)
                val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f }
                r.inset(2.5f, 2.5f)
                for (k in 0 until 6) { ring.color = cols[k]; c.drawArc(r, -90f + k * 60f, 61f, false, ring) }
                c.drawCircle(12f, 12f, 9.5f, line.apply { strokeWidth = 1.2f; color = 0x33000000 }); line.strokeWidth = 1.7f; line.color = tint
            }
            Glyph.COPY -> { behind(c, dash); rr(c, 9f, 3f, 20f, 16f, line) }
            Glyph.CUT -> {
                c.drawCircle(7f, 17f, 3f, line); c.drawCircle(17f, 17f, 3f, line)
                c.drawLine(9f, 15f, 17f, 3f, line); c.drawLine(15f, 15f, 7f, 3f, line)
            }
            Glyph.PASTE -> {
                rr(c, 5f, 5f, 19f, 21f, line); rr(c, 9f, 3f, 15f, 7f, line)
                c.drawLine(9f, 12f, 15f, 12f, line); c.drawLine(9f, 16f, 13.5f, 16f, line)
            }
            Glyph.DUPLICATE -> {
                behind(c, line); rr(c, 9f, 3f, 20f, 16f, line)
                c.drawLine(14.5f, 6.5f, 14.5f, 12.5f, line); c.drawLine(11.5f, 9.5f, 17.5f, 9.5f, line)
            }
            Glyph.LOCK, Glyph.UNLOCK -> {
                rr(c, 5f, 11f, 19f, 21f, line)
                p.reset()
                if (g == Glyph.LOCK) { p.moveTo(8f, 11f); p.lineTo(8f, 8f); p.cubicTo(8f, 2.5f, 16f, 2.5f, 16f, 8f); p.lineTo(16f, 11f) }
                else { p.moveTo(8f, 11f); p.lineTo(8f, 8f); p.cubicTo(8f, 2.5f, 16f, 2.5f, 16f, 7f) }
                c.drawPath(p, line); c.drawLine(12f, 15f, 12f, 17f, line)
            }
            Glyph.DESELECT -> { c.drawCircle(12f, 12f, 8.5f, line); c.drawLine(8f, 12f, 16f, 12f, line) }
            Glyph.DELETE -> {
                c.drawLine(4f, 6f, 20f, 6f, line); c.drawLine(9.5f, 6f, 10f, 3.5f, line); c.drawLine(10f, 3.5f, 14f, 3.5f, line); c.drawLine(14f, 3.5f, 14.5f, 6f, line)
                p.reset(); p.moveTo(6f, 6f); p.lineTo(7f, 20.5f); p.lineTo(17f, 20.5f); p.lineTo(18f, 6f); c.drawPath(p, line)
                c.drawLine(10f, 10f, 10f, 17f, line); c.drawLine(14f, 10f, 14f, 17f, line)
            }
            Glyph.GROUP, Glyph.UNGROUP -> {
                rr(c, 3f, 3f, 21f, 21f, if (g == Glyph.GROUP) line else dash)
                rr(c, 6.5f, 6.5f, 12.5f, 12.5f, line); rr(c, 11.5f, 11.5f, 17.5f, 17.5f, line)
            }
            Glyph.STICKER -> {
                p.reset(); p.moveTo(14f, 20f); p.lineTo(6f, 20f); p.quadTo(4f, 20f, 4f, 18f); p.lineTo(4f, 6f); p.quadTo(4f, 4f, 6f, 4f)
                p.lineTo(18f, 4f); p.quadTo(20f, 4f, 20f, 6f); p.lineTo(20f, 14f); p.close(); c.drawPath(p, line)
                p.reset(); p.moveTo(20f, 14f); p.lineTo(16f, 14f); p.quadTo(14f, 14f, 14f, 16f); p.lineTo(14f, 20f); c.drawPath(p, line)
                c.drawCircle(9.5f, 10f, 1.1f, fill); c.drawCircle(14.5f, 10f, 1.1f, fill)
            }
            Glyph.MIRROR_H, Glyph.MIRROR_V -> {
                if (g == Glyph.MIRROR_V) c.rotate(90f, 12f, 12f)
                c.drawLine(12f, 3f, 12f, 21f, dash)
                p.reset(); p.moveTo(9.5f, 7f); p.lineTo(9.5f, 18f); p.lineTo(3.5f, 18f); p.close(); c.drawPath(p, line)
                p.reset(); p.moveTo(14.5f, 7f); p.lineTo(14.5f, 18f); p.lineTo(20.5f, 18f); p.close(); c.drawPath(p, line)
            }
            Glyph.FRONT, Glyph.BACK, Glyph.FORWARD, Glyph.BACKWARD -> {
                // One layer; the arrow leaves it upwards (front / forward) or downwards; a bar = all the way.
                val up = g == Glyph.FRONT || g == Glyph.FORWARD
                val all = g == Glyph.FRONT || g == Glyph.BACK
                layer(c, if (up) 14f else 4f, line)
                val y0 = if (up) 11.5f else 12.5f; val y1 = if (up) (if (all) 4.5f else 3f) else (if (all) 19.5f else 21f)
                c.drawLine(12f, y0, 12f, y1, line)
                val hy = if (up) y1 + 3f else y1 - 3f
                c.drawLine(12f, y1, 9f, hy, line); c.drawLine(12f, y1, 15f, hy, line)
                if (all) { val by = if (up) 1.8f else 22.2f; c.drawLine(8f, by, 16f, by, line) }
            }
            Glyph.TEXT -> {
                c.drawLine(5f, 5f, 15f, 5f, line); c.drawLine(10f, 5f, 10f, 15f, line)
                p.reset(); p.moveTo(3f, 20f); p.cubicTo(6f, 16f, 8f, 23f, 11f, 19.5f); p.cubicTo(14f, 16f, 16f, 23f, 21f, 19f); c.drawPath(p, line)
            }
            Glyph.EDIT -> {
                p.reset(); p.moveTo(4f, 20f); p.lineTo(5f, 15.5f); p.lineTo(15.5f, 5f); p.lineTo(19f, 8.5f); p.lineTo(8.5f, 19f); p.close()
                c.drawPath(p, line); c.drawLine(13f, 7.5f, 16.5f, 11f, line)
            }
            Glyph.IMAGE -> {
                rr(c, 3f, 5f, 21f, 19f, line); c.drawCircle(8.5f, 9.5f, 1.6f, line)
                p.reset(); p.moveTo(3.5f, 17f); p.lineTo(9f, 12.5f); p.lineTo(13f, 15.5f); p.lineTo(16f, 13f); p.lineTo(20.5f, 16.5f); c.drawPath(p, line)
            }
            Glyph.CAMERA -> {
                p.reset(); p.moveTo(3f, 8.5f); p.quadTo(3f, 7f, 4.5f, 7f); p.lineTo(7.5f, 7f); p.lineTo(9f, 4.5f); p.lineTo(15f, 4.5f); p.lineTo(16.5f, 7f)
                p.lineTo(19.5f, 7f); p.quadTo(21f, 7f, 21f, 8.5f); p.lineTo(21f, 18f); p.quadTo(21f, 19.5f, 19.5f, 19.5f); p.lineTo(4.5f, 19.5f)
                p.quadTo(3f, 19.5f, 3f, 18f); p.close(); c.drawPath(p, line); c.drawCircle(12f, 13f, 3.6f, line)
            }
            Glyph.PDF, Glyph.IMPORT -> {
                p.reset(); p.moveTo(14f, 3f); p.lineTo(6.5f, 3f); p.quadTo(5f, 3f, 5f, 4.5f); p.lineTo(5f, 19.5f); p.quadTo(5f, 21f, 6.5f, 21f)
                p.lineTo(17.5f, 21f); p.quadTo(19f, 21f, 19f, 19.5f); p.lineTo(19f, 8f); p.close(); c.drawPath(p, line)
                p.reset(); p.moveTo(14f, 3f); p.lineTo(14f, 8f); p.lineTo(19f, 8f); c.drawPath(p, line)
                if (g == Glyph.PDF) { c.drawLine(8.5f, 12.5f, 15.5f, 12.5f, line); c.drawLine(8.5f, 16f, 13f, 16f, line) }
                else { c.drawLine(12f, 10.5f, 12f, 17.5f, line); c.drawLine(9f, 14.5f, 12f, 17.5f, line); c.drawLine(15f, 14.5f, 12f, 17.5f, line) }
            }
            Glyph.FORMULA -> {
                p.reset(); p.moveTo(3f, 13f); p.lineTo(5.5f, 12f); p.lineTo(8f, 19f); p.lineTo(11.5f, 5f); p.lineTo(21f, 5f); c.drawPath(p, line)
                c.drawLine(13.5f, 10f, 19f, 17f, line); c.drawLine(19f, 10f, 13.5f, 17f, line)
            }
            Glyph.NOTE -> {
                p.reset(); p.moveTo(4f, 4f); p.lineTo(20f, 4f); p.lineTo(20f, 15f); p.lineTo(15f, 20f); p.lineTo(4f, 20f); p.close(); c.drawPath(p, line)
                p.reset(); p.moveTo(20f, 15f); p.lineTo(15f, 15f); p.lineTo(15f, 20f); c.drawPath(p, line)
                c.drawLine(7.5f, 9f, 16.5f, 9f, line); c.drawLine(7.5f, 12.5f, 12.5f, 12.5f, line)
            }
            Glyph.TEXTBOX -> {
                rr(c, 3f, 4f, 21f, 20f, dash)
                c.drawLine(7.5f, 8f, 16.5f, 8f, line); c.drawLine(12f, 8f, 12f, 16.5f, line)
            }
            Glyph.PAPER, Glyph.TEMPLATE -> {
                rr(c, 5f, 3f, 19f, 21f, line)
                if (g == Glyph.PAPER) for (y in intArrayOf(8, 12, 16)) c.drawLine(8f, y.toFloat(), 16f, y.toFloat(), line)
                else { rr(c, 8f, 6.5f, 16f, 11.5f, line); c.drawLine(8f, 15f, 16f, 15f, line); c.drawLine(8f, 18f, 13f, 18f, line) }
            }
            Glyph.SHAPES -> {
                c.drawCircle(8f, 8f, 4.5f, line); rr(c, 12.5f, 12.5f, 20.5f, 20.5f, line)
                p.reset(); p.moveTo(4f, 20.5f); p.lineTo(7.5f, 14f); p.lineTo(11f, 20.5f); p.close(); c.drawPath(p, line)
            }
            Glyph.ERASER -> {
                p.reset(); p.moveTo(9f, 20f); p.lineTo(4.5f, 15.5f); p.quadTo(3.5f, 14.5f, 4.5f, 13.5f); p.lineTo(13.5f, 4.5f); p.quadTo(14.5f, 3.5f, 15.5f, 4.5f)
                p.lineTo(20f, 9f); p.quadTo(21f, 10f, 20f, 11f); p.lineTo(11f, 20f); p.close(); c.drawPath(p, line)
                c.drawLine(8.5f, 9.5f, 15f, 16f, line); c.drawLine(9f, 20f, 20f, 20f, line)
            }
            Glyph.FINGER, Glyph.HAND -> {
                p.reset(); p.moveTo(9f, 21f); p.lineTo(5.5f, 15.5f); p.quadTo(4.5f, 13.5f, 6.5f, 13.5f); p.lineTo(9f, 15.5f); p.lineTo(9f, 5f)
                p.quadTo(9f, 3f, 11f, 3f); p.quadTo(13f, 3f, 13f, 5f); p.lineTo(13f, 11f); p.lineTo(17.5f, 11.8f); p.quadTo(19.5f, 12.3f, 19.2f, 14.5f)
                p.lineTo(18.5f, 21f); c.drawPath(p, line)
            }
            Glyph.TOOLBAR -> {
                rr(c, 3f, 4f, 21f, 9f, line); rr(c, 3f, 11f, 21f, 20f, dash)
                c.drawCircle(7f, 6.5f, 0.9f, fill); c.drawCircle(11f, 6.5f, 0.9f, fill); c.drawCircle(15f, 6.5f, 0.9f, fill)
            }
            Glyph.PULSE -> {
                p.reset(); p.moveTo(3f, 12f); p.lineTo(7f, 12f); p.lineTo(9.5f, 6f); p.lineTo(13.5f, 18f); p.lineTo(16f, 12f); p.lineTo(21f, 12f); c.drawPath(p, line)
            }
            Glyph.SETTINGS -> {
                c.drawCircle(12f, 12f, 3f, line)
                for (k in 0 until 8) {
                    val a = Math.toRadians(k * 45.0); val cs = Math.cos(a).toFloat(); val sn = Math.sin(a).toFloat()
                    c.drawLine(12f + cs * 6f, 12f + sn * 6f, 12f + cs * 8.8f, 12f + sn * 8.8f, line)
                }
                c.drawCircle(12f, 12f, 6f, line)
            }
            Glyph.FOLDER, Glyph.FOLDER_NEW, Glyph.MOVE -> {
                p.reset(); p.moveTo(3f, 7f); p.quadTo(3f, 5f, 5f, 5f); p.lineTo(9.5f, 5f); p.lineTo(11.5f, 7.5f); p.lineTo(19f, 7.5f)
                p.quadTo(21f, 7.5f, 21f, 9.5f); p.lineTo(21f, 17.5f); p.quadTo(21f, 19.5f, 19f, 19.5f); p.lineTo(5f, 19.5f); p.quadTo(3f, 19.5f, 3f, 17.5f); p.close()
                c.drawPath(p, line)
                if (g == Glyph.FOLDER_NEW) { c.drawLine(12f, 10.5f, 12f, 16.5f, line); c.drawLine(9f, 13.5f, 15f, 13.5f, line) }
                if (g == Glyph.MOVE) { c.drawLine(8.5f, 13.5f, 15.5f, 13.5f, line); c.drawLine(12.5f, 10.5f, 15.5f, 13.5f, line); c.drawLine(12.5f, 16.5f, 15.5f, 13.5f, line) }
            }
            Glyph.STAR -> {
                p.reset()
                for (k in 0 until 10) {
                    val r = if (k % 2 == 0) 9f else 4f; val a = Math.toRadians(-90.0 + k * 36.0)
                    val x = 12f + r * Math.cos(a).toFloat(); val y = 12.8f + r * Math.sin(a).toFloat()
                    if (k == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                p.close(); c.drawPath(p, line)
            }
            Glyph.NEW_NOTE, Glyph.PAGE_ADD -> {
                p.reset(); p.moveTo(13f, 3f); p.lineTo(6.5f, 3f); p.quadTo(5f, 3f, 5f, 4.5f); p.lineTo(5f, 19.5f); p.quadTo(5f, 21f, 6.5f, 21f)
                p.lineTo(17.5f, 21f); p.quadTo(19f, 21f, 19f, 19.5f); p.lineTo(19f, 9f); p.close(); c.drawPath(p, line)
                c.drawLine(12f, 11f, 12f, 17f, line); c.drawLine(9f, 14f, 15f, 14f, line)
            }
            Glyph.BOOKMARK -> {
                p.reset(); p.moveTo(6f, 3.5f); p.lineTo(18f, 3.5f); p.lineTo(18f, 20.5f); p.lineTo(12f, 16f); p.lineTo(6f, 20.5f); p.close(); c.drawPath(p, line)
            }
            Glyph.CLEAR -> {
                rr(c, 5f, 3f, 19f, 21f, line); c.drawLine(9f, 9f, 15f, 15f, line); c.drawLine(15f, 9f, 9f, 15f, line)
            }
        }
        c.restore()
    }

    /** A flat layer (a rhombus seen from the side) centred at height y. */
    private fun layer(c: Canvas, y: Float, paint: Paint) {
        p.reset(); p.moveTo(3f, y + 2.5f); p.lineTo(12f, y - 1.5f); p.lineTo(21f, y + 2.5f); p.lineTo(12f, y + 6.5f); p.close(); c.drawPath(p, paint)
    }

    /** The back sheet of copy / duplicate: only the part not hidden by the front sheet (9,3)-(20,16). */
    private fun behind(c: Canvas, paint: Paint) {
        p.reset(); p.moveTo(9f, 7f); p.lineTo(6.2f, 7f); p.quadTo(4f, 7f, 4f, 9.2f); p.lineTo(4f, 17.8f); p.quadTo(4f, 20f, 6.2f, 20f)
        p.lineTo(12.8f, 20f); p.quadTo(15f, 20f, 15f, 17.8f); p.lineTo(15f, 16f); c.drawPath(p, paint)
    }

    private fun rr(c: Canvas, l: Float, t: Float, r: Float, b: Float, paint: Paint) = c.drawRoundRect(l, t, r, b, 2.2f, 2.2f, paint)

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** One row of the side menu. [sub] = the rows of a flyout ("עוד ‹"). */
class SideRow(val glyph: Glyph?, val label: String, val danger: Boolean = false, val sub: List<SideRow>? = null,
              val onClick: ((View) -> Unit)? = null)

/**
 * The floating menu beside a selection (layout like Notability's: a column of icon + label rows next to the
 * selection, "עוד" opens a second column beside it). Our own look: white card, NotePro colours.
 */
class SideMenu(private val act: Activity, private val root: FrameLayout, private val topLimit: () -> Int) {
    private val d = act.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val main = column()
    private val sub = column()
    private var anchor = RectF()
    private var openSub: SideRow? = null

    init {
        root.addView(main, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.LEFT))
        root.addView(sub, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.LEFT))
    }

    val isShowing get() = main.visibility == View.VISIBLE

    private fun column() = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply { setColor(CARD); cornerRadius = R_MENU * d; setStroke(1, LINE) }
        elevation = ELEV_FLOAT * d; setPadding(0, dp(6), 0, dp(6)); visibility = View.GONE
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    /** Shows [rows] beside the screen rect [r] (the selection). */
    fun show(r: RectF, rows: List<SideRow>) {
        anchor = RectF(r)
        openSub = null; sub.visibility = View.GONE
        fill(main, rows)
        main.visibility = View.VISIBLE
        place()
    }

    fun hide() { main.visibility = View.GONE; sub.visibility = View.GONE; openSub = null }

    private fun fill(col: LinearLayout, rows: List<SideRow>) {
        col.removeAllViews()
        for (row in rows) col.addView(rowView(row), LinearLayout.LayoutParams(-1, dp(46)))
    }

    private fun rowView(row: SideRow): View = LinearLayout(act).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPadding(dp(16), 0, dp(14), 0); minimumWidth = dp(196)
        background = pressable(act, 0f)
        val tint = if (row.danger) DANGER else INK
        if (row.glyph != null) addView(ImageView(act).apply { setImageDrawable(GlyphDrawable(row.glyph, tint)) }, LinearLayout.LayoutParams(dp(24), dp(24)))
        addView(TextView(act).apply {
            text = row.label; textSize = 15.5f; setTextColor(if (row.sub != null) SUB else tint)
            setPaddingRelative(if (row.glyph != null) dp(14) else 0, 0, dp(12), 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (row.sub != null) addView(TextView(act).apply { text = "‹"; textSize = 22f; setTextColor(SUB) })
        setOnClickListener { v -> if (row.sub != null) toggleSub(row) else row.onClick?.invoke(v) }
    }

    private fun toggleSub(row: SideRow) {
        if (openSub === row) { openSub = null; sub.visibility = View.GONE; return }
        openSub = row
        fill(sub, row.sub ?: return)
        sub.visibility = View.VISIBLE
        place()
    }

    /** Beside the selection where there is room (left side first: the menu reads right to left), top-aligned. */
    private fun place() {
        val gap = dp(14); val edge = dp(8)
        main.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val w = main.measuredWidth; val h = main.measuredHeight
        val rw = root.width; val rh = root.height
        val leftRoom = anchor.left - gap - edge; val rightRoom = rw - anchor.right - gap - edge
        val onLeft = when { leftRoom >= w -> true; rightRoom >= w -> false; else -> leftRoom > rightRoom }
        val x = if (onLeft) anchor.left - gap - w else anchor.right + gap
        val top = topLimit().toFloat() + edge
        val y = anchor.top.coerceIn(top, (rh - h - edge).toFloat().coerceAtLeast(top))
        main.translationX = x.coerceIn(edge.toFloat(), (rw - w - edge).toFloat().coerceAtLeast(edge.toFloat()))
        main.translationY = y
        if (sub.visibility != View.VISIBLE) return
        // The flyout goes on the outer side of the menu (away from the selection) when it fits, level with "עוד".
        sub.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val sw = sub.measuredWidth; val sh = sub.measuredHeight
        val mx = main.translationX
        val outerFits = if (onLeft) mx - dp(6) - sw >= edge else mx + w + dp(6) + sw <= rw - edge
        val sx = when {
            outerFits && onLeft || !outerFits && !onLeft && mx - dp(6) - sw >= edge -> mx - dp(6) - sw
            else -> mx + w + dp(6)
        }
        val moreY = main.translationY + h - dp(52)
        sub.translationX = sx.coerceIn(edge.toFloat(), (rw - sw - edge).toFloat().coerceAtLeast(edge.toFloat()))
        sub.translationY = (moreY - sh / 2f).coerceIn(top, (rh - sh - edge).toFloat().coerceAtLeast(top))
    }
}

/**
 * The writing tools' own icons (UI round 2, 2026-12-12): each tool drawn as the real object, leaning 45° with its tip
 * down-left like a pen in the hand. Own line drawings on a 24 x 24 grid; [tint] = slate, or the accent when chosen.
 */
enum class ToolIcon { PEN, FOUNTAIN, PENCIL, HIGHLIGHTER, ERASER }

class ToolIconDrawable(private val kind: ToolIcon, private val tint: Int, private val sizePx: Int = 24) : Drawable() {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.6f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = tint
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tint }
    private val p = Path()

    override fun draw(c: Canvas) {
        val b = bounds
        c.save(); c.translate(b.left.toFloat(), b.top.toFloat()); c.scale(b.width() / 24f, b.height() / 24f)
        c.rotate(45f, 12f, 12f)            // upright drawing below, turned so the tip points down-left
        when (kind) {
            ToolIcon.PEN -> {               // ballpoint: slim barrel, cone, ball; clip on the cap
                c.drawRoundRect(9.6f, 1.5f, 14.4f, 15.5f, 1.6f, 1.6f, line)
                c.drawLine(9.6f, 5f, 14.4f, 5f, line)
                c.drawLine(14.4f, 2.5f, 15.6f, 3.2f, line); c.drawLine(15.6f, 3.2f, 15.6f, 8f, line)
                p.reset(); p.moveTo(9.6f, 15.5f); p.lineTo(12f, 21f); p.lineTo(14.4f, 15.5f); c.drawPath(p, line)
                c.drawCircle(12f, 21.6f, 0.9f, fill)
            }
            ToolIcon.FOUNTAIN -> {          // barrel, then a pointed nib with its slit and breather hole
                c.drawRoundRect(9.4f, 1.5f, 14.6f, 11f, 1.8f, 1.8f, line)
                c.drawLine(9.4f, 9f, 14.6f, 9f, line)
                p.reset(); p.moveTo(9.4f, 11f); p.cubicTo(9f, 15f, 11f, 18.5f, 12f, 22.5f); p.cubicTo(13f, 18.5f, 15f, 15f, 14.6f, 11f)
                c.drawPath(p, line)
                c.drawCircle(12f, 14.6f, 0.9f, fill); c.drawLine(12f, 15.6f, 12f, 21f, line)
            }
            ToolIcon.PENCIL -> {            // flat-sided body, sharpened wood, filled lead
                c.drawRect(9.4f, 1.5f, 14.6f, 15f, line)
                c.drawLine(12f, 1.5f, 12f, 15f, line)
                c.drawLine(9.4f, 4f, 14.6f, 4f, line)
                p.reset(); p.moveTo(9.4f, 15f); p.lineTo(12f, 22f); p.lineTo(14.6f, 15f); c.drawPath(p, line)
                p.reset(); p.moveTo(11.1f, 19.6f); p.lineTo(12f, 22f); p.lineTo(12.9f, 19.6f); p.close(); c.drawPath(p, fill)
            }
            ToolIcon.HIGHLIGHTER -> {       // wide body, collar, a chisel tip cut at a slant
                c.drawRoundRect(8.2f, 1.5f, 15.8f, 12.5f, 2f, 2f, line)
                p.reset(); p.moveTo(8.2f, 12.5f); p.lineTo(9.4f, 15.5f); p.lineTo(14.6f, 15.5f); p.lineTo(15.8f, 12.5f); c.drawPath(p, line)
                p.reset(); p.moveTo(9.8f, 15.5f); p.lineTo(9.8f, 19.5f); p.lineTo(14.2f, 22f); p.lineTo(14.2f, 15.5f); p.close(); c.drawPath(p, fill)
            }
            ToolIcon.ERASER -> {            // a block eraser with its paper sleeve
                c.drawRoundRect(8f, 2f, 16f, 21.5f, 2.2f, 2.2f, line)
                c.drawRect(8f, 2f, 16f, 13f, line)
                c.drawLine(8f, 6f, 16f, 6f, line)
            }
        }
        c.restore()
    }

    override fun getIntrinsicWidth() = sizePx
    override fun getIntrinsicHeight() = sizePx
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
