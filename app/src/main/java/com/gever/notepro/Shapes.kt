package com.gever.notepro

import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private const val TAU = (2 * PI).toFloat()
private const val HALF_PI = (PI / 2).toFloat()
private fun deg(d: Float) = d * PI.toFloat() / 180f
/** Each side of an arrow head leaves the line at this angle. */
private val ARROW_HALF_ANGLE = deg(28f)

/** Angle a moved onto the nearest multiple of [step] (+ [offset]) when it is within [tol]. */
private fun snapAngle(a: Float, step: Float, tol: Float, offset: Float = 0f): Float {
    val k = ((a - offset) / step).roundToInt()
    val target = offset + k * step
    return if (abs(a - target) <= tol) target else a
}

/** Points along a polyline / polygon, about [step] apart; closed outlines end on their first point. */
private fun densify(v: FloatArray, closed: Boolean, step: Float): FloatArray {
    val n = v.size / 2
    val out = ArrayList<Float>(n * 8)
    val segs = if (closed) n else n - 1
    for (i in 0 until segs) {
        val ax = v[2 * i]; val ay = v[2 * i + 1]
        val j = (i + 1) % n
        val bx = v[2 * j]; val by = v[2 * j + 1]
        val len = hypot(bx - ax, by - ay)
        val parts = max(1, (len / step).toInt())
        for (k in 0 until parts) { val f = k / parts.toFloat(); out += ax + (bx - ax) * f; out += ay + (by - ay) * f }
    }
    if (closed) { out += v[0]; out += v[1]; if (n > 1) { out += v[0] + (v[2] - v[0]) * 0.02f; out += v[1] + (v[3] - v[1]) * 0.02f } }
    else { out += v[2 * (n - 1)]; out += v[2 * (n - 1) + 1] }
    return out.toFloatArray()
}

private fun rotatePts(p: FloatArray, a: Float, cx: Float, cy: Float) {
    val c = cos(a); val s = sin(a)
    var i = 0
    while (i < p.size) {
        val x = p[i] - cx; val y = p[i + 1] - cy
        p[i] = cx + x * c - y * s; p[i + 1] = cy + x * s + y * c
        i += 2
    }
}

private fun centroid(p: FloatArray): FloatArray {
    var x = 0f; var y = 0f; val n = p.size / 2
    for (i in 0 until n) { x += p[2 * i]; y += p[2 * i + 1] }
    return floatArrayOf(x / n, y / n)
}

/**
 * Geometry of a snapped shape, kept beside its ink stroke so it can still be edited later.
 * All coordinates are page units.
 */
sealed class Shape {
    /** Stable id, so connectors can find the shapes they join (saved as "id"). */
    var id: Long = newId()
    abstract val name: String
    abstract val closed: Boolean
    /** The special variant (circle, square, regular polygon): guide lines are drawn solid. */
    open val perfect: Boolean get() = false
    open val rotatable: Boolean get() = true
    abstract fun copy(): Shape
    /** Dense outline used to build the ink stroke. */
    abstract fun outline(step: Float): FloatArray
    /** Edit handles, x,y pairs. */
    abstract fun handles(): FloatArray
    abstract fun moveHandle(i: Int, x: Float, y: Float)
    /** Scale by k around (ax, ay), then move by (dx, dy). */
    abstract fun transform(ax: Float, ay: Float, k: Float, dx: Float, dy: Float)
    abstract fun rotate(a: Float, cx: Float, cy: Float)
    /** Mirror image across the vertical line x = [c] ([horizontal]) or the horizontal line y = [c]. */
    abstract fun mirror(c: Float, horizontal: Boolean)
    abstract fun center(): FloatArray
    abstract fun toJson(): JSONObject
    fun translate(dx: Float, dy: Float) = transform(0f, 0f, 1f, dx, dy)
    /**
     * A copy stretched by [kx] / [ky] around (ax, ay), then moved by (dx, dy) (the selection's side handles).
     * Null when this shape cannot stay itself (e.g. a turned ellipse squashed sideways): it then stays plain ink.
     */
    open fun stretched(ax: Float, ay: Float, kx: Float, ky: Float, dx: Float, dy: Float): Shape? =
        if (abs(kx - ky) < 1e-4f) copy().also { it.transform(ax, ay, kx, dx, dy) } else null
    /** Points other things snap to. */
    open fun keyPoints(): FloatArray = handles() + center()
    /** Guide lines shown while editing (x1,y1,x2,y2 groups): ellipse axes, rectangle diagonals. */
    open fun indicators(): FloatArray = FloatArray(0)
    /** Straight edges, for "parallel to" guides (x1,y1,x2,y2 groups). */
    open fun edges(): FloatArray = FloatArray(0)

    fun bounds(): RectF {
        val o = outline(10f); val r = RectF(o[0], o[1], o[0], o[1])
        var i = 0
        while (i < o.size) { r.union(o[i], o[i + 1]); i += 2 }
        return r
    }

    companion object {
        private var lastId = 0L
        /** Unique enough: time based, strictly increasing within a run. */
        fun newId(): Long { val t = System.currentTimeMillis() * 1000; lastId = if (t > lastId) t else lastId + 1; return lastId }

        fun fromJson(o: JSONObject): Shape? = runCatching {
            val a = o.getJSONArray("p"); val p = FloatArray(a.length()) { a.getDouble(it).toFloat() }
            when (o.getString("t")) {
                "line" -> LineShape.fromJson(o, p)
                "ellipse" -> EllipseShape(p[0], p[1], p[2], p[3], p[4])
                "rect" -> RectShape(p[0], p[1], p[2], p[3], p[4])
                "regular" -> RegularShape(o.getInt("n"), p[0], p[1], p[2], p[3])
                "poly" -> PolyShape(p, o.getBoolean("c"), o.optString("name", ""))
                "wave" -> WaveShape(p[0], p[1], p[2], p[3], p[4], p[5])
                else -> null
            }?.also { if (o.has("id")) it.id = o.getLong("id") }
        }.getOrNull()

        internal fun json(t: String, p: FloatArray) = JSONObject().put("t", t).put("p", JSONArray().apply { for (v in p) put(v.toDouble()) })
    }
}

/** Line ends of the line / arrow tool (lessons 2026-12, like Notability's endpoints). */
object LineEnd { const val NONE = 0; const val ARROW = 1; const val TRIANGLE = 2; const val CIRCLE = 3; const val DIAMOND = 4 }
/** Line kinds: straight, elbow (90° connector with rounded corners), curved (bent by the middle handle). */
object LineKind { const val STRAIGHT = 0; const val ELBOW = 1; const val CURVED = 2 }

/**
 * A line from (x1, y1) to (x2, y2): straight, elbow or curved, with an optional mark at each end (open arrow,
 * filled triangle, circle, diamond) [head] long. Handles: start, end, middle (bends a straight line into a curve,
 * slides the middle part of an elbow). A connector also remembers the shapes it joins ([fromId], [toId]).
 */
class LineShape(
    var x1: Float, var y1: Float, var x2: Float, var y2: Float, head0: Float = 0f,
    var kind: Int = LineKind.STRAIGHT, var startEnd: Int = LineEnd.NONE, var endEnd: Int = if (head0 > 0f) LineEnd.ARROW else LineEnd.NONE,
) : Shape() {
    /** Size of the end marks. 0 = automatic (from the length). */
    var head = head0
    /**
     * The middle handle, free (owner, 2026-12-08, like Notability): [midU] along start->end (0..1) and [midV] sideways,
     * both as fractions of the length, so it follows when the ends move. CURVED: the curve passes through it and runs
     * parallel to start->end there. ELBOW: it places the middle part (dragged past the ends it makes a U).
     */
    var midU = 0.5f
    var midV = 0f
    /** Pen width, so filled ends are filled densely. Not saved. */
    var fillWidth = 3f
    /** Connector: ids of the shapes at its ends and their sides (0 right, 1 bottom, 2 left, 3 top), or 0 / -1. */
    var fromId = 0L; var fromSide = -1; var toId = 0L; var toSide = -1

    override val name get() = when {
        startEnd != LineEnd.NONE || endEnd != LineEnd.NONE -> "חץ"
        kind == LineKind.ELBOW -> "קו מרפקי"
        kind == LineKind.CURVED -> "קו מעוגל"
        abs(y1 - y2) < 0.01f -> "קו אופקי"; abs(x1 - x2) < 0.01f -> "קו אנכי"; else -> "קו ישר"
    }
    override val closed get() = false
    override val rotatable get() = false
    override fun copy() = LineShape(x1, y1, x2, y2, head, kind, startEnd, endEnd).also {
        it.midU = midU; it.midV = midV; it.fillWidth = fillWidth
        it.fromId = fromId; it.fromSide = fromSide; it.toId = toId; it.toSide = toSide; it.id = id
    }

    private fun len() = hypot(x2 - x1, y2 - y1).coerceAtLeast(1e-3f)
    /** The end marks' size: as set, but never more than 40% of the line. */
    fun headSize(): Float { val l = len(); val h = if (head > 0f) head else (0.12f * l).coerceIn(18f, 50f); return min(h, 0.4f * l) }

    /** A connector leaves its shape's side straight out: right / left side = horizontal first. */
    private fun elbowHorizontal() = when {
        fromSide in 0..3 -> fromSide % 2 == 0
        toSide in 0..3 -> toSide % 2 == 0
        else -> abs(x2 - x1) >= abs(y2 - y1)
    }

    /** The middle handle's point (page units). */
    fun midPoint(): FloatArray {
        val l = len(); val nx = -(y2 - y1) / l; val ny = (x2 - x1) / l
        return floatArrayOf(x1 + midU * (x2 - x1) + nx * midV * l, y1 + midU * (y2 - y1) + ny * midV * l)
    }

    /** ELBOW route through the middle point: true = across-down-across (H-V-H), false = down-across-down. */
    private fun elbowHVH(m: FloatArray): Boolean {
        val horizontalFirst = elbowHorizontal()
        return if (horizontalFirst) m[1] >= min(y1, y2) - 1f && m[1] <= max(y1, y2) + 1f
               else !(m[0] >= min(x1, x2) - 1f && m[0] <= max(x1, x2) + 1f)
    }

    /** The line itself as a polyline (no end marks). */
    fun path(): FloatArray = when (kind) {
        LineKind.CURVED -> {
            // A natural spline through start, middle handle and end (two cubic pieces): at the handle it runs parallel
            // to start->end; the ends bend freely, so a handle near one end gives Notability's lopsided arc.
            val m = midPoint()
            val tx = (x2 - x1) / 2; val ty = (y2 - y1) / 2
            val t1x = (3 * (m[0] - x1) - tx) / 2; val t1y = (3 * (m[1] - y1) - ty) / 2
            val t2x = (3 * (x2 - m[0]) - tx) / 2; val t2y = (3 * (y2 - m[1]) - ty) / 2
            val n = 24; val out = FloatArray(2 * (2 * n + 1))
            fun cubic(k: Int, ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float, dx: Float, dy: Float, first: Boolean) {
                for (i in (if (first) 0 else 1)..n) {
                    val t = i / n.toFloat(); val u = 1 - t
                    val a = u * u * u; val b = 3 * u * u * t; val c = 3 * u * t * t; val d = t * t * t
                    out[2 * (k + i)] = a * ax + b * bx + c * cx + d * dx; out[2 * (k + i) + 1] = a * ay + b * by + c * cy + d * dy
                }
            }
            cubic(0, x1, y1, x1 + t1x / 3, y1 + t1y / 3, m[0] - tx / 3, m[1] - ty / 3, m[0], m[1], true)
            cubic(n, m[0], m[1], m[0] + tx / 3, m[1] + ty / 3, x2 - t2x / 3, y2 - t2y / 3, x2, y2, false)
            out
        }
        LineKind.ELBOW -> {
            val m = midPoint()
            val pts = if (elbowHVH(m)) floatArrayOf(x1, y1, m[0], y1, m[0], y2, x2, y2)
                      else floatArrayOf(x1, y1, x1, m[1], x2, m[1], x2, y2)
            roundCorners(pts, 14f)
        }
        else -> floatArrayOf(x1, y1, x2, y2)
    }

    override fun outline(step: Float): FloatArray {
        val p = path()
        val h = headSize()
        val out = ArrayList<Float>()
        // Start mark first (it ends where the line starts), then the line, then the end mark: one continuous stroke.
        if (startEnd != LineEnd.NONE) {
            val ux = p[0] - p[2]; val uy = p[1] - p[3]; val ul = hypot(ux, uy).coerceAtLeast(1e-3f)
            for (v in endMark(startEnd, p[0], p[1], ux / ul, uy / ul, h)) out += v
        }
        for (v in p) out += v
        if (endEnd != LineEnd.NONE) {
            val n = p.size
            val ux = p[n - 2] - p[n - 4]; val uy = p[n - 1] - p[n - 3]; val ul = hypot(ux, uy).coerceAtLeast(1e-3f)
            for (v in endMark(endEnd, p[n - 2], p[n - 1], ux / ul, uy / ul, h)) out += v
        }
        return densify(out.toFloatArray(), false, step)
    }

    /** A mark at tip (tx, ty) pointing along (ux, uy), traced from the tip and back to it. */
    private fun endMark(type: Int, tx: Float, ty: Float, ux: Float, uy: Float, h: Float): FloatArray {
        val c = cos(ARROW_HALF_ANGLE); val s = sin(ARROW_HALF_ANGLE)
        val bx = -ux; val by = -uy                 // back toward the line
        val b1x = tx + h * (bx * c - by * s); val b1y = ty + h * (bx * s + by * c)
        val b2x = tx + h * (bx * c + by * s); val b2y = ty + h * (-bx * s + by * c)
        val step = max(fillWidth * 0.7f, 1f)
        return when (type) {
            LineEnd.ARROW -> floatArrayOf(tx, ty, b1x, b1y, tx, ty, b2x, b2y, tx, ty)
            LineEnd.TRIANGLE -> fillPolygon(floatArrayOf(tx, ty, b1x, b1y, b2x, b2y), step)
            LineEnd.DIAMOND -> {
                val px = -uy; val py = ux; val w = 0.32f * h
                fillPolygon(floatArrayOf(tx, ty, tx + bx * h / 2 + px * w, ty + by * h / 2 + py * w, tx + bx * h, ty + by * h,
                    tx + bx * h / 2 - px * w, ty + by * h / 2 - py * w), step)
            }
            LineEnd.CIRCLE -> {
                val r = 0.3f * h; val cx = tx + bx * r; val cy = ty + by * r     // the circle touches the tip
                val out = ArrayList<Float>(); out += tx; out += ty
                var rr = r
                while (rr > 0f) {
                    val n = 28
                    for (i in 0..n) { val a = atan2(ty - cy, tx - cx) + TAU * i / n; out += cx + rr * cos(a); out += cy + rr * sin(a) }
                    rr -= step
                }
                out += cx; out += cy; out += tx; out += ty
                out.toFloatArray()
            }
            else -> floatArrayOf(tx, ty)
        }
    }

    override fun handles(): FloatArray { val m = mid(); return floatArrayOf(x1, y1, x2, y2, m[0], m[1]) }

    /** Where the middle handle shows: on the curve / on the elbow's middle part. */
    fun mid(): FloatArray {
        val m = midPoint()
        if (kind != LineKind.ELBOW) return m
        return if (elbowHVH(m)) floatArrayOf(m[0], (y1 + y2) / 2) else floatArrayOf((x1 + x2) / 2, m[1])
    }

    override fun moveHandle(i: Int, x: Float, y: Float) {
        when (i) {
            0 -> { x1 = x; y1 = y }
            1 -> { x2 = x; y2 = y }
            else -> {
                val l = len(); val dx = (x2 - x1) / l; val dy = (y2 - y1) / l
                midU = ((x - x1) * dx + (y - y1) * dy) / l
                midV = ((x - x1) * -dy + (y - y1) * dx) / l
                if (kind != LineKind.ELBOW) {
                    if (abs(midV) < 0.02f) { midV = 0f; midU = 0.5f; kind = LineKind.STRAIGHT } else kind = LineKind.CURVED
                }
            }
        }
    }
    override fun transform(ax: Float, ay: Float, k: Float, dx: Float, dy: Float) {
        x1 = ax + (x1 - ax) * k + dx; y1 = ay + (y1 - ay) * k + dy; x2 = ax + (x2 - ax) * k + dx; y2 = ay + (y2 - ay) * k + dy
        head *= k
    }
    override fun stretched(ax: Float, ay: Float, kx: Float, ky: Float, dx: Float, dy: Float): Shape = (copy() as LineShape).also {
        it.x1 = ax + (x1 - ax) * kx + dx; it.y1 = ay + (y1 - ay) * ky + dy; it.x2 = ax + (x2 - ax) * kx + dx; it.y2 = ay + (y2 - ay) * ky + dy
        it.head = head * sqrt(abs(kx * ky))
    }
    override fun rotate(a: Float, cx: Float, cy: Float) { val p = floatArrayOf(x1, y1, x2, y2); rotatePts(p, a, cx, cy); x1 = p[0]; y1 = p[1]; x2 = p[2]; y2 = p[3] }
    override fun center() = floatArrayOf((x1 + x2) / 2, (y1 + y2) / 2)
    override fun mirror(c: Float, horizontal: Boolean) {
        if (horizontal) { x1 = 2 * c - x1; x2 = 2 * c - x2 } else { y1 = 2 * c - y1; y2 = 2 * c - y2 }
        midV = -midV
        fun m(side: Int) = if (side < 0) side else if (horizontal) (if (side % 2 == 0) (side + 2) % 4 else side) else (if (side % 2 == 1) (side + 2) % 4 else side)
        fromSide = m(fromSide); toSide = m(toSide)
    }
    override fun keyPoints() = floatArrayOf(x1, y1, x2, y2) + center()
    override fun edges() = if (kind == LineKind.STRAIGHT) floatArrayOf(x1, y1, x2, y2) else FloatArray(0)
    override fun toJson(): JSONObject = json("line", floatArrayOf(x1, y1, x2, y2, head)).apply {
        if (kind != LineKind.STRAIGHT) put("k", kind)
        if (midU != 0.5f) put("mu", midU.toDouble())
        if (midV != 0f) put("mv", midV.toDouble())
        put("se", startEnd); put("ee", endEnd)
        if (fromId != 0L) { put("a", fromId); put("as", fromSide) }
        if (toId != 0L) { put("b", toId); put("bs", toSide) }
        put("id", id)
    }

    companion object {
        fun fromJson(o: JSONObject, p: FloatArray): LineShape {
            val head = if (p.size > 4) p[4] else 0f
            // Before the line tool, a head meant an open arrow at the end.
            val l = LineShape(p[0], p[1], p[2], p[3], head, o.optInt("k", 0), o.optInt("se", 0),
                o.optInt("ee", if (head > 0f) LineEnd.ARROW else LineEnd.NONE))
            l.midV = o.optDouble("mv", o.optDouble("bend", 0.0)).toFloat()
            l.midU = o.optDouble("mu", 0.5).toFloat()
            l.fromId = o.optLong("a", 0L); l.fromSide = o.optInt("as", -1); l.toId = o.optLong("b", 0L); l.toSide = o.optInt("bs", -1)
            return l
        }
    }
}

/** Polyline with its corners rounded by radius [r] (each corner replaced by a small quadratic curve). */
private fun roundCorners(v: FloatArray, r: Float): FloatArray {
    val n = v.size / 2
    if (n < 3) return v
    val out = ArrayList<Float>(); out += v[0]; out += v[1]
    for (i in 1 until n - 1) {
        val px = v[2 * i - 2]; val py = v[2 * i - 1]; val cx = v[2 * i]; val cy = v[2 * i + 1]; val nx = v[2 * i + 2]; val ny = v[2 * i + 3]
        val l1 = hypot(cx - px, cy - py); val l2 = hypot(nx - cx, ny - cy)
        val rr = min(r, min(l1, l2) / 2)
        if (rr < 0.5f) { out += cx; out += cy; continue }
        val ax = cx + (px - cx) / l1 * rr; val ay = cy + (py - cy) / l1 * rr
        val bx = cx + (nx - cx) / l2 * rr; val by = cy + (ny - cy) / l2 * rr
        for (k in 0..6) { val t = k / 6f; val a = (1 - t) * (1 - t); val b = 2 * (1 - t) * t; val c = t * t
            out += a * ax + b * cx + c * bx; out += a * ay + b * cy + c * by }
    }
    out += v[2 * n - 2]; out += v[2 * n - 1]
    return out.toFloatArray()
}

/** Fills a polygon with one continuous pen path: shrinking rings toward its centre, starting and ending at vertex 0. */
private fun fillPolygon(v: FloatArray, step: Float): FloatArray {
    val n = v.size / 2; val c = centroid(v)
    var maxR = 0f; for (i in 0 until n) maxR = max(maxR, hypot(v[2 * i] - c[0], v[2 * i + 1] - c[1]))
    val rings = max(1, (maxR / step).toInt())
    val out = ArrayList<Float>()
    for (r in 0 until rings) {
        val k = 1f - r / rings.toFloat()
        for (i in 0..n) { val j = i % n; out += c[0] + (v[2 * j] - c[0]) * k; out += c[1] + (v[2 * j + 1] - c[1]) * k }
    }
    out += c[0]; out += c[1]; out += v[0]; out += v[1]
    return out.toFloatArray()
}

class EllipseShape(var cx: Float, var cy: Float, var rx: Float, var ry: Float, var rot: Float) : Shape() {
    override val name get() = if (perfect) "עיגול" else "אליפסה"
    override val closed get() = true
    override val perfect get() = abs(rx - ry) < 0.01f * max(rx, ry) + 0.01f
    override fun copy() = EllipseShape(cx, cy, rx, ry, rot).also { it.id = id }
    override fun outline(step: Float): FloatArray {
        val per = (PI * (3 * (rx + ry) - sqrt((3 * rx + ry) * (rx + 3 * ry)))).toFloat()
        val n = (per / step).toInt().coerceIn(48, 400)
        val c = cos(rot); val s = sin(rot)
        val out = FloatArray((n + 2) * 2)
        for (i in 0..n + 1) {
            val t = TAU * i / n
            val x = cos(t) * rx; val y = sin(t) * ry
            out[2 * i] = cx + x * c - y * s; out[2 * i + 1] = cy + x * s + y * c
        }
        return out
    }
    override fun handles(): FloatArray {
        val c = cos(rot); val s = sin(rot)
        return floatArrayOf(cx + rx * c, cy + rx * s, cx - rx * c, cy - rx * s, cx - ry * s, cy + ry * c, cx + ry * s, cy - ry * c)
    }
    override fun moveHandle(i: Int, x: Float, y: Float) {
        var vx = x - cx; var vy = y - cy
        if (i == 1 || i == 3) { vx = -vx; vy = -vy }
        val len = hypot(vx, vy).coerceAtLeast(3f)
        if (i < 2) { rx = len; rot = atan2(vy, vx) } else { ry = len; rot = atan2(vy, vx) - HALF_PI }
        // Close to a circle: become exactly one (the guide lines turn solid).
        if (abs(rx - ry) < 0.1f * max(rx, ry)) { if (i < 2) rx = ry else ry = rx }
        rot = snapAngle(rot, HALF_PI, deg(6f))
    }
    override fun transform(ax: Float, ay: Float, k: Float, dx: Float, dy: Float) { cx = ax + (cx - ax) * k + dx; cy = ay + (cy - ay) * k + dy; rx *= k; ry *= k }
    override fun stretched(ax: Float, ay: Float, kx: Float, ky: Float, dx: Float, dy: Float): Shape? {
        val c = abs(cos(rot)); if (c > 0.02f && c < 0.9998f) return super.stretched(ax, ay, kx, ky, dx, dy)
        val upright = c >= 0.9998f
        return EllipseShape(ax + (cx - ax) * kx + dx, ay + (cy - ay) * ky + dy, rx * (if (upright) kx else ky), ry * (if (upright) ky else kx), rot).also { it.id = id }
    }
    override fun rotate(a: Float, cx: Float, cy: Float) { val p = floatArrayOf(this.cx, this.cy); rotatePts(p, a, cx, cy); this.cx = p[0]; this.cy = p[1]; rot += a }
    override fun mirror(c: Float, horizontal: Boolean) { if (horizontal) cx = 2 * c - cx else cy = 2 * c - cy; rot = -rot }
    override fun center() = floatArrayOf(cx, cy)
    override fun indicators(): FloatArray { val h = handles(); return floatArrayOf(h[0], h[1], h[2], h[3], h[4], h[5], h[6], h[7]) }
    override fun toJson() = json("ellipse", floatArrayOf(cx, cy, rx, ry, rot)).put("id", id)
}

class RectShape(var cx: Float, var cy: Float, var w: Float, var h: Float, var rot: Float) : Shape() {
    override val name get() = if (perfect) "ריבוע" else "מלבן"
    override val closed get() = true
    override val perfect get() = abs(w - h) < 0.01f * max(w, h) + 0.01f
    override fun copy() = RectShape(cx, cy, w, h, rot).also { it.id = id }
    private fun pt(lx: Float, ly: Float, out: FloatArray, i: Int) {
        val c = cos(rot); val s = sin(rot); out[2 * i] = cx + lx * c - ly * s; out[2 * i + 1] = cy + lx * s + ly * c
    }
    fun corners() = FloatArray(8).also { pt(-w / 2, -h / 2, it, 0); pt(w / 2, -h / 2, it, 1); pt(w / 2, h / 2, it, 2); pt(-w / 2, h / 2, it, 3) }
    override fun outline(step: Float) = densify(corners(), true, step)
    override fun handles() = FloatArray(16).also {
        pt(-w / 2, -h / 2, it, 0); pt(w / 2, -h / 2, it, 1); pt(w / 2, h / 2, it, 2); pt(-w / 2, h / 2, it, 3)
        pt(0f, -h / 2, it, 4); pt(w / 2, 0f, it, 5); pt(0f, h / 2, it, 6); pt(-w / 2, 0f, it, 7)
    }
    override fun moveHandle(i: Int, x: Float, y: Float) {
        val ux = cos(rot); val uy = sin(rot)        // local x axis
        val vx = -sin(rot); val vy = cos(rot)       // local y axis
        if (i < 4) {
            val c = corners(); val o = (i + 2) % 4
            val ox = c[2 * o]; val oy = c[2 * o + 1]
            var a = (x - ox) * ux + (y - oy) * uy
            var b = (x - ox) * vx + (y - oy) * vy
            if (abs(abs(a) - abs(b)) < 0.1f * max(abs(a), abs(b))) { val m = (abs(a) + abs(b)) / 2; a = if (a < 0) -m else m; b = if (b < 0) -m else m }
            if (abs(a) < 3f) a = if (a < 0) -3f else 3f
            if (abs(b) < 3f) b = if (b < 0) -3f else 3f
            w = abs(a); h = abs(b)
            cx = ox + ux * a / 2 + vx * b / 2; cy = oy + uy * a / 2 + vy * b / 2
        } else {
            when (i - 4) {
                0, 2 -> {   // top / bottom edge: change the height
                    val sign = if (i == 4) 1f else -1f
                    val ox = cx + vx * h / 2 * sign; val oy = cy + vy * h / 2 * sign
                    var b = (x - ox) * vx + (y - oy) * vy
                    if (abs(abs(b) - w) < 0.1f * max(abs(b), w)) b = if (b < 0) -w else w
                    if (abs(b) < 3f) b = if (b < 0) -3f else 3f
                    h = abs(b); cx = ox + vx * b / 2; cy = oy + vy * b / 2
                }
                else -> {   // right / left edge: change the width
                    val sign = if (i == 5) -1f else 1f
                    val ox = cx + ux * w / 2 * sign; val oy = cy + uy * w / 2 * sign
                    var a = (x - ox) * ux + (y - oy) * uy
                    if (abs(abs(a) - h) < 0.1f * max(abs(a), h)) a = if (a < 0) -h else h
                    if (abs(a) < 3f) a = if (a < 0) -3f else 3f
                    w = abs(a); cx = ox + ux * a / 2; cy = oy + uy * a / 2
                }
            }
        }
    }
    override fun transform(ax: Float, ay: Float, k: Float, dx: Float, dy: Float) { cx = ax + (cx - ax) * k + dx; cy = ay + (cy - ay) * k + dy; w *= k; h *= k }
    override fun stretched(ax: Float, ay: Float, kx: Float, ky: Float, dx: Float, dy: Float): Shape? {
        val c = abs(cos(rot)); if (c > 0.02f && c < 0.9998f) return super.stretched(ax, ay, kx, ky, dx, dy)
        val upright = c >= 0.9998f
        return RectShape(ax + (cx - ax) * kx + dx, ay + (cy - ay) * ky + dy, w * (if (upright) kx else ky), h * (if (upright) ky else kx), rot).also { it.id = id }
    }
    override fun rotate(a: Float, cx: Float, cy: Float) { val p = floatArrayOf(this.cx, this.cy); rotatePts(p, a, cx, cy); this.cx = p[0]; this.cy = p[1]; rot += a }
    override fun mirror(c: Float, horizontal: Boolean) { if (horizontal) cx = 2 * c - cx else cy = 2 * c - cy; rot = -rot }
    override fun center() = floatArrayOf(cx, cy)
    override fun indicators(): FloatArray { val c = corners(); return floatArrayOf(c[0], c[1], c[4], c[5], c[2], c[3], c[6], c[7]) }
    override fun edges(): FloatArray { val c = corners(); return floatArrayOf(c[0], c[1], c[2], c[3], c[2], c[3], c[4], c[5], c[4], c[5], c[6], c[7], c[6], c[7], c[0], c[1]) }
    override fun toJson() = json("rect", floatArrayOf(cx, cy, w, h, rot)).put("id", id)
}

class RegularShape(val n: Int, var cx: Float, var cy: Float, var r: Float, var rot: Float) : Shape() {
    override val name get() = when (n) { 3 -> "משולש שווה צלעות"; 5 -> "מחומש משוכלל"; 6 -> "משושה משוכלל"; 7 -> "משובע משוכלל"; 8 -> "מתומן משוכלל"; else -> "מצולע משוכלל" }
    override val closed get() = true
    override val perfect get() = true
    override fun copy() = RegularShape(n, cx, cy, r, rot).also { it.id = id }
    fun vertices() = FloatArray(2 * n) { k -> val i = k / 2; val a = rot + TAU * i / n; if (k % 2 == 0) cx + r * cos(a) else cy + r * sin(a) }
    override fun outline(step: Float) = densify(vertices(), true, step)
    override fun handles() = vertices()
    override fun moveHandle(i: Int, x: Float, y: Float) {
        r = hypot(x - cx, y - cy).coerceAtLeast(3f)
        val a = atan2(y - cy, x - cx) - TAU * i / n
        // Snap to "pointing up" or "flat on top" orientations.
        val step = TAU / n
        val up = snapAngle(a, step, deg(4f), -HALF_PI)
        rot = if (up != a) up else snapAngle(a, step, deg(4f), -HALF_PI + step / 2)
    }
    override fun transform(ax: Float, ay: Float, k: Float, dx: Float, dy: Float) { cx = ax + (cx - ax) * k + dx; cy = ay + (cy - ay) * k + dy; r *= k }
    /** Squashed, a regular polygon becomes a free polygon with the same corners. */
    override fun stretched(ax: Float, ay: Float, kx: Float, ky: Float, dx: Float, dy: Float): Shape =
        PolyShape(vertices(), true, "").also { it.id = id }.stretched(ax, ay, kx, ky, dx, dy)
    override fun rotate(a: Float, cx: Float, cy: Float) { val p = floatArrayOf(this.cx, this.cy); rotatePts(p, a, cx, cy); this.cx = p[0]; this.cy = p[1]; rot += a }
    override fun mirror(c: Float, horizontal: Boolean) { if (horizontal) { cx = 2 * c - cx; rot = PI.toFloat() - rot } else { cy = 2 * c - cy; rot = -rot } }
    override fun center() = floatArrayOf(cx, cy)
    override fun edges(): FloatArray { val v = vertices(); return FloatArray(4 * n) { k -> val e = k / 4; val j = if (k % 4 < 2) e else (e + 1) % n; v[2 * j + k % 2] } }
    override fun toJson() = json("regular", floatArrayOf(cx, cy, r, rot)).put("n", n).put("id", id)
}

/** Any polygon or polyline; vertices move freely. */
class PolyShape(var pts: FloatArray, override val closed: Boolean, private var label: String) : Shape() {
    override val name get() = label.ifEmpty { generic() }
    private fun generic() = if (!closed) "קו שבור" else when (pts.size / 2) { 3 -> "משולש"; 4 -> "מרובע"; else -> "מצולע" }
    override fun copy() = PolyShape(pts.copyOf(), closed, label).also { it.id = id }
    override fun outline(step: Float) = densify(pts, closed, step)
    override fun handles() = pts.copyOf()
    override fun moveHandle(i: Int, x: Float, y: Float) { pts[2 * i] = x; pts[2 * i + 1] = y; label = "" }
    override fun transform(ax: Float, ay: Float, k: Float, dx: Float, dy: Float) {
        var i = 0
        while (i < pts.size) { pts[i] = ax + (pts[i] - ax) * k + dx; pts[i + 1] = ay + (pts[i + 1] - ay) * k + dy; i += 2 }
    }
    override fun stretched(ax: Float, ay: Float, kx: Float, ky: Float, dx: Float, dy: Float): Shape = (copy() as PolyShape).also {
        var i = 0
        while (i < it.pts.size) { it.pts[i] = ax + (it.pts[i] - ax) * kx + dx; it.pts[i + 1] = ay + (it.pts[i + 1] - ay) * ky + dy; i += 2 }
    }
    override fun rotate(a: Float, cx: Float, cy: Float) = rotatePts(pts, a, cx, cy)
    override fun mirror(c: Float, horizontal: Boolean) { var i = if (horizontal) 0 else 1; while (i < pts.size) { pts[i] = 2 * c - pts[i]; i += 2 } }
    override fun center() = centroid(pts)
    override fun edges(): FloatArray {
        val n = pts.size / 2; val segs = if (closed) n else n - 1
        return FloatArray(4 * segs) { k -> val e = k / 4; val j = if (k % 4 < 2) e else (e + 1) % n; pts[2 * j + k % 2] }
    }
    override fun toJson() = json("poly", pts).put("c", closed).put("name", label).put("id", id)
}

/**
 * A wave (owner, 2026-12-12 #7): [cycles] sine periods from (x1, y1) to (x2, y2), [amp] page units to the left
 * of the direction of travel (negative = first bulge to the right). Handles: start, end, the first crest (height),
 * the last crest (more / fewer waves).
 */
class WaveShape(var x1: Float, var y1: Float, var x2: Float, var y2: Float, var amp: Float, var cycles: Float) : Shape() {
    override val name get() = "גל"
    override val closed get() = false
    override fun copy() = WaveShape(x1, y1, x2, y2, amp, cycles).also { it.id = id }
    private fun len() = hypot(x2 - x1, y2 - y1).coerceAtLeast(1e-3f)
    /** Point at fraction t of the way, shifted sideways by the sine. */
    private fun at(t: Float): FloatArray {
        val l = len(); val ux = (x2 - x1) / l; val uy = (y2 - y1) / l
        val off = amp * kotlin.math.sin(2.0 * Math.PI * cycles * t).toFloat()
        return floatArrayOf(x1 + (x2 - x1) * t + uy * off, y1 + (y2 - y1) * t - ux * off)
    }
    override fun outline(step: Float): FloatArray {
        val n = ((len() + abs(amp) * 4 * cycles) / step.coerceAtLeast(0.5f)).toInt().coerceIn(16, 2000)
        val o = FloatArray(2 * (n + 1))
        for (k in 0..n) { val q = at(k.toFloat() / n); o[2 * k] = q[0]; o[2 * k + 1] = q[1] }
        return o
    }
    override fun handles(): FloatArray {
        val c = at(0.25f / cycles); val e = at(1f - 0.25f / cycles)
        return floatArrayOf(x1, y1, x2, y2, c[0], c[1], e[0], e[1])
    }
    override fun moveHandle(i: Int, x: Float, y: Float) {
        when (i) {
            0 -> { x1 = x; y1 = y }
            1 -> { x2 = x; y2 = y }
            2 -> { val l = len(); val ux = (x2 - x1) / l; val uy = (y2 - y1) / l
                amp = (x - x1) * uy - (y - y1) * ux }            // sideways distance from the axis
            3 -> { val l = len(); val ux = (x2 - x1) / l; val uy = (y2 - y1) / l
                val along = ((x - x1) * ux + (y - y1) * uy) / l    // where the last crest is dragged to, 0..1
                val half = ((1f - along).coerceAtLeast(0.02f))     // = 0.25 / cycles
                cycles = (0.25f / half).coerceIn(0.5f, 40f).let { (it * 2).roundToInt() / 2f }.coerceAtLeast(0.5f) }
        }
    }
    override fun transform(ax: Float, ay: Float, k: Float, dx: Float, dy: Float) {
        x1 = ax + (x1 - ax) * k + dx; y1 = ay + (y1 - ay) * k + dy; x2 = ax + (x2 - ax) * k + dx; y2 = ay + (y2 - ay) * k + dy; amp *= k
    }
    override fun rotate(a: Float, cx: Float, cy: Float) { val q = floatArrayOf(x1, y1, x2, y2); rotatePts(q, a, cx, cy); x1 = q[0]; y1 = q[1]; x2 = q[2]; y2 = q[3] }
    override fun mirror(c: Float, horizontal: Boolean) {
        if (horizontal) { x1 = 2 * c - x1; x2 = 2 * c - x2 } else { y1 = 2 * c - y1; y2 = 2 * c - y2 }
        amp = -amp
    }
    override fun center() = floatArrayOf((x1 + x2) / 2, (y1 + y2) / 2)
    override fun toJson() = json("wave", floatArrayOf(x1, y1, x2, y2, amp, cycles)).put("id", id)
}

// ======================================================================================
// Recognition: a hand-drawn stroke -> the shape it most likely is, preferring the "perfect"
// variant (circle, square, equilateral / isosceles / right triangle, regular polygon ...) when close.
// ======================================================================================

object ShapeRecognizer {
    /** [raw]: x,y pairs in page units. [u]: page units per dp at the current zoom. */
    fun recognize(raw: FloatArray, u: Float): Shape? {
        if (raw.size < 12) return null
        var minX = raw[0]; var maxX = raw[0]; var minY = raw[1]; var maxY = raw[1]
        var i = 0
        while (i < raw.size) { minX = min(minX, raw[i]); maxX = max(maxX, raw[i]); minY = min(minY, raw[i + 1]); maxY = max(maxY, raw[i + 1]); i += 2 }
        val diag = hypot(maxX - minX, maxY - minY)
        if (diag < 18 * u) return null
        val len = pathLength(raw)
        // Dense enough that a corner is not cut off (a coarse resample shaved the corners of thin boxes).
        val p = resample(raw, (len / (3 * u)).toInt().coerceIn(96, 600))
        arrow(p, len, u)?.let { return it }
        val gap = hypot(p[0] - p[p.size - 2], p[1] - p[p.size - 1])
        // Closed shapes drawn loosely (owner, 2026-12-12 #7): the end ran on past the start, or stopped a bit short
        // of it after passing close by. Cut the stroke where it came back nearest to its start.
        if (len > 2.2f * diag) {
            val n = p.size / 2; var best = -1; var bd = Float.MAX_VALUE
            for (k in (n * 0.6f).toInt() until n) { val dd = hypot(p[2 * k] - p[0], p[2 * k + 1] - p[1]); if (dd < bd) { bd = dd; best = k } }
            if (best in 1 until n - 2 && bd < gap - 6 * u && bd < max(0.08f * len, 12 * u)) {
                val q = p.copyOf(2 * (best + 1))
                closedShape(q, pathLength(q), diag, u)?.let { return it }
            }
        }
        if (gap < max(0.25f * len, 10 * u) && len > 1.8f * diag) return closedShape(p, len, diag, u)
        return openShape(p, len, diag, u)
    }

    // ---------------- open strokes: line or polyline ----------------
    private fun openShape(p: FloatArray, len: Float, diag: Float, u: Float): Shape? {
        val n = p.size / 2
        val x0 = p[0]; val y0 = p[1]; val x1 = p[2 * n - 2]; val y1 = p[2 * n - 1]
        val chord = hypot(x1 - x0, y1 - y0)
        if (chord < 16 * u) return null
        var maxDev = 0f
        for (k in 0 until n) maxDev = max(maxDev, distToLine(p[2 * k], p[2 * k + 1], x0, y0, x1, y1))
        // A zigzag (a spring, a resistor) crosses its chord again and again: never flatten it into a line.
        val zig = crossings(p, x0, y0, x1, y1, max(0.015f * chord, 3 * u)) >= 3
        if (!zig && maxDev <= max(0.06f * chord, 5 * u)) return snapLine(LineShape(x0, y0, x1, y1))
        // A broken line (straight sides) first; if it is not one, a round wiggle may be a wave; an arc stays freehand.
        return brokenLine(p, len, diag, u, zig) ?: wave(p, u)
    }

    private fun brokenLine(p: FloatArray, len: Float, diag: Float, u: Float, zig: Boolean): Shape? {
        val n = p.size / 2
        val idx = mutableListOf(0); dp(p, 0, n - 1, if (zig) max(0.02f * len, 3 * u) else max(0.045f * len, 4 * u), idx); idx += n - 1
        var v = idx.sorted().flatMap { listOf(p[2 * it], p[2 * it + 1]) }.toFloatArray()
        v = mergeStraight(v, false, 160f)
        val segs = v.size / 2 - 1
        if (segs !in 2..(if (zig) 16 else 8)) return null
        for (k in 0 until segs) if (hypot(v[2 * k + 2] - v[2 * k], v[2 * k + 3] - v[2 * k + 1]) < 12 * u) return null
        if (meanDistToPoly(p, v, false) / diag > 0.025f) return null
        if (!segmentsStraight(p, v, false, 0.06f, u)) return null
        return PolyShape(v, false, "קו שבור")
    }

    /**
     * A wave (owner, 2026-12-12 #7): the stroke goes one way along its chord, swings to both sides at least three
     * times with about the same height, and is round, not a zigzag. Fitted as a sine with a whole number of half waves.
     */
    internal fun wave(p: FloatArray, u: Float): WaveShape? {
        val n = p.size / 2
        val x0 = p[0]; val y0 = p[1]; val x1 = p[2 * n - 2]; val y1 = p[2 * n - 1]
        val l = hypot(x1 - x0, y1 - y0); if (l < 30 * u) return null
        val ux = (x1 - x0) / l; val uy = (y1 - y0) / l
        // along (0..1) and sideways offset of every point; it must keep going forward
        val t = FloatArray(n); val o = FloatArray(n)
        var back = 0f
        for (k in 0 until n) {
            val dx = p[2 * k] - x0; val dy = p[2 * k + 1] - y0
            t[k] = (dx * ux + dy * uy) / l; o[k] = dx * uy - dy * ux
            if (k > 0 && t[k] < t[k - 1]) back += t[k - 1] - t[k]
        }
        if (back > 0.08f) return null
        // half waves: runs on one side of the axis; each needs a real crest
        val tol = max(0.02f * l, 2.5f * u)
        val crests = ArrayList<Float>(); var side = 0; var peak = 0f
        for (k in 0 until n) {
            val s = if (o[k] > tol) 1 else if (o[k] < -tol) -1 else 0
            if (s != 0 && s != side) { if (side != 0) crests += peak; side = s; peak = 0f }
            if (s != 0) peak = if (abs(o[k]) > abs(peak)) o[k] else peak
        }
        if (side != 0) crests += peak
        if (crests.size < 3) return null
        val mean = crests.map { abs(it) }.average().toFloat()
        if (mean < 6 * u || mean > 0.6f * l) return null
        if (crests.any { abs(it) < 0.45f * mean || abs(it) > 1.8f * mean }) return null   // crests of about one height
        val cycles = crests.size / 2f
        val amp = if (crests[0] > 0) mean else -mean
        val w = WaveShape(x0, y0, x1, y1, amp, cycles)
        // the drawn line must stay near the ideal wave
        var err = 0f
        for (k in 0 until n) err += abs(o[k] - amp * kotlin.math.sin(2.0 * Math.PI * cycles * t[k]).toFloat())
        if (err / n > 0.4f * mean) return null
        return w
    }

    /** How many times the stroke swaps sides of the line (x0,y0)-(x1,y1), counting only excursions beyond [tol]. */
    private fun crossings(p: FloatArray, x0: Float, y0: Float, x1: Float, y1: Float, tol: Float): Int {
        val l = hypot(x1 - x0, y1 - y0); if (l < 1e-3f) return 0
        val n = p.size / 2
        // Measured around the stroke's mean offset, so a zigzag drawn on one side of its chord still counts.
        val sd0 = FloatArray(n) { k -> ((x1 - x0) * (p[2 * k + 1] - y0) - (y1 - y0) * (p[2 * k] - x0)) / l }
        val mean = sd0.average().toFloat()
        var side = 0; var count = 0
        for (k in 0 until n) {
            val sd = sd0[k] - mean
            val sNow = if (sd > tol) 1 else if (sd < -tol) -1 else 0
            if (sNow != 0 && sNow != side) { if (side != 0) count++; side = sNow }
        }
        return count
    }

    // ---------------- one-stroke arrows ----------------
    /**
     * An arrow drawn in one stroke (owner's lesson, 2026-12): shaft first (tail -> tip -> one barb [-> tip] -> other
     * barb, or a closed triangle head), or head first (barb -> tip -> barb -> back to the middle -> down the shaft).
     * The shaft is the longest straight run; everything else must sit at one end of it, reach both sides of
     * the shaft and lean back from the tip.
     */
    private fun arrow(p: FloatArray, len: Float, u: Float): LineShape? {
        val n = p.size / 2
        val idx = mutableListOf(0); dp(p, 0, n - 1, max(0.03f * len, 3 * u), idx); idx += n - 1
        val v = idx.distinct().sorted()
        if (v.size !in 3..9) return null
        fun px(i: Int) = p[2 * i]
        fun py(i: Int) = p[2 * i + 1]
        var best = -1; var bl = 0f; var second = 0f
        for (k in 0 until v.size - 1) {
            val l = hypot(px(v[k + 1]) - px(v[k]), py(v[k + 1]) - py(v[k]))
            if (l > bl) { second = bl; bl = l; best = k } else if (l > second) second = l
        }
        if (best < 0 || bl < 0.4f * len || second > 0.75f * bl || bl < 30 * u) return null
        val a = v[best]; val b = v[best + 1]
        for (k in a..b) if (distToSeg(px(k), py(k), px(a), py(a), px(b), py(b)) > max(0.05f * bl, 4 * u)) return null
        // Which end carries the head: the far-reaching points before the shaft (head first) or after it (shaft first).
        fun reach(from: Int, to: Int, ex: Float, ey: Float): Float { var r = 0f; for (k in from..to) r = max(r, hypot(px(k) - ex, py(k) - ey)); return r }
        val before = if (a > 0) reach(0, a - 1, px(a), py(a)) else 0f
        val after = if (b < n - 1) reach(b + 1, n - 1, px(b), py(b)) else 0f
        val small = 0.1f * bl
        val headFirst = when {
            before > small && after <= small -> true
            after > small && before <= small -> false
            else -> return null
        }
        val hi = if (headFirst) a else b; val ti = if (headFirst) b else a
        val hx = px(hi); val hy = py(hi); val tx = px(ti); val ty = py(ti)
        val dx = (hx - tx) / bl; val dy = (hy - ty) / bl          // unit vector tail -> head
        val range = if (headFirst) 0 until a else (b + 1) until n
        // Along the shaft (t, forward = past the head end) and across it (s).
        var tipT = 0f; var tipS = 0f
        for (k in range) { val t = (px(k) - hx) * dx + (py(k) - hy) * dy; if (t > tipT) { tipT = t; tipS = (px(k) - hx) * -dy + (py(k) - hy) * dx } }
        if (tipT > 0.45f * bl || abs(tipS) > 0.12f * bl) return null
        var sMax = 0f; var sMin = 0f; var tAtMax = 0f; var tAtMin = 0f
        for (k in range) {
            val t = (px(k) - hx) * dx + (py(k) - hy) * dy; val sv = (px(k) - hx) * -dy + (py(k) - hy) * dx
            if (sv > sMax) { sMax = sv; tAtMax = t }; if (sv < sMin) { sMin = sv; tAtMin = t }
        }
        if (sMax < 0.06f * bl || -sMin < 0.06f * bl || sMax > 0.5f * bl || -sMin > 0.5f * bl) return null
        if (min(sMax, -sMin) < 0.35f * max(sMax, -sMin)) return null
        // Both barbs lean back from the tip (a "T" or a "Y" is not an arrow).
        if (tipT - tAtMax < 0.4f * sMax || tipT - tAtMin < 0.4f * -sMin) return null
        val tipX = hx + dx * tipT; val tipY = hy + dy * tipT
        val head = (hypot(tipT - tAtMax, sMax) + hypot(tipT - tAtMin, sMin)) / 2
        val total = bl + tipT
        val l = snapLine(LineShape(tx, ty, tipX, tipY))
        l.head = head.coerceIn(0.1f * total, 0.4f * total)
        l.endEnd = LineEnd.ARROW
        return l
    }

    /**
     * Every edge of the fitted polyline / polygon must really be straight: the drawn points next to it may
     * bulge at most [tol] of that edge's length. This keeps arcs and curves from becoming broken lines.
     */
    private fun segmentsStraight(p: FloatArray, v: FloatArray, closed: Boolean, tol: Float, u: Float): Boolean {
        val n = v.size / 2; val segs = if (closed) n else n - 1
        val worst = FloatArray(segs)
        for (k in 0 until p.size / 2) {
            var best = Float.MAX_VALUE; var bi = 0
            for (e in 0 until segs) {
                val j = (e + 1) % n
                val dd = distToSeg(p[2 * k], p[2 * k + 1], v[2 * e], v[2 * e + 1], v[2 * j], v[2 * j + 1])
                if (dd < best) { best = dd; bi = e }
            }
            worst[bi] = max(worst[bi], best)
        }
        for (e in 0 until segs) {
            val j = (e + 1) % n
            val l = hypot(v[2 * j] - v[2 * e], v[2 * j + 1] - v[2 * e + 1])
            if (worst[e] > max(tol * l, 3 * u)) return false
        }
        return true
    }

    /** Horizontal / vertical within 6°, diagonal within 3°. */
    fun snapLine(l: LineShape): LineShape {
        val a = atan2(l.y2 - l.y1, l.x2 - l.x1); val len = hypot(l.x2 - l.x1, l.y2 - l.y1)
        var s = snapAngle(a, HALF_PI, deg(6f))
        if (s == a) s = snapAngle(a, HALF_PI, deg(3f), HALF_PI / 2)
        if (s != a) { l.x2 = l.x1 + len * cos(s); l.y2 = l.y1 + len * sin(s) }
        return l
    }

    // ---------------- closed strokes: ellipse or polygon ----------------
    private fun closedShape(p0: FloatArray, len: Float, diag: Float, u: Float): Shape? {
        val p = p0.copyOf(p0.size - 2)       // drop the duplicated end point
        val n = p.size / 2
        // Ellipse fit: principal axes, then the extents along them.
        val c = centroid(p)
        var sxx = 0f; var syy = 0f; var sxy = 0f
        for (k in 0 until n) { val dx = p[2 * k] - c[0]; val dy = p[2 * k + 1] - c[1]; sxx += dx * dx; syy += dy * dy; sxy += dx * dy }
        val th = 0.5f * atan2(2 * sxy, sxx - syy)
        val ct = cos(th); val st = sin(th)
        var umin = Float.MAX_VALUE; var umax = -Float.MAX_VALUE; var vmin = Float.MAX_VALUE; var vmax = -Float.MAX_VALUE
        for (k in 0 until n) {
            val dx = p[2 * k] - c[0]; val dy = p[2 * k + 1] - c[1]
            val uu = dx * ct + dy * st; val vv = -dx * st + dy * ct
            umin = min(umin, uu); umax = max(umax, uu); vmin = min(vmin, vv); vmax = max(vmax, vv)
        }
        val rx = (umax - umin) / 2; val ry = (vmax - vmin) / 2
        // Corners: tolerance from the perimeter, but never more than a third of the short side, so a long thin
        // rectangle (a 10:1 box around a word) keeps its short sides instead of turning into an ellipse.
        val poly = refineCorners(p, closedPolygon(p, max(min(0.035f * len, 0.6f * min(rx, ry)), 4 * u)))
        val k = poly.size / 2
        val polyErr = if (k >= 3) meanDistToPoly(p, poly, true) / diag else Float.MAX_VALUE
        val polyOk = k in 3..12 && polyErr < 0.03f && segmentsStraight(p, poly, true, 0.09f, u)
        if (min(rx, ry) < 0.12f * max(rx, ry)) return if (polyOk && k == 4) polygon(poly) else null   // a flat loop: only a thin box
        val cu = (umax + umin) / 2; val cv = (vmax + vmin) / 2
        var ellErr = 0f
        for (k in 0 until n) {
            val dx = p[2 * k] - c[0]; val dy = p[2 * k + 1] - c[1]
            val uu = dx * ct + dy * st - cu; val vv = -dx * st + dy * ct - cv
            ellErr += abs(sqrt(uu * uu / (rx * rx) + vv * vv / (ry * ry)) - 1f)
        }
        ellErr = ellErr / n * sqrt(rx * ry) / diag

        return when {
            polyOk && polyErr <= ellErr -> polygon(poly)
            ellErr < 0.05f -> ellipse(c[0] + cu * ct - cv * st, c[1] + cu * st + cv * ct, rx, ry, th)
            polyOk -> polygon(poly)
            else -> null
        }
    }

    private fun ellipse(cx: Float, cy: Float, rx0: Float, ry0: Float, th: Float): Shape {
        var rx = rx0; var ry = ry0
        // A circle gets level handles (rotation means nothing for it).
        if (min(rx, ry) / max(rx, ry) > 0.86f) { val r = (rx + ry) / 2; return EllipseShape(cx, cy, r, r, 0f) }
        return EllipseShape(cx, cy, rx, ry, snapAngle(th, HALF_PI, deg(10f)))
    }

    private fun polygon(v0: FloatArray): Shape {
        val v = v0.copyOf(); val k = v.size / 2
        val sides = FloatArray(k) { i -> val j = (i + 1) % k; hypot(v[2 * j] - v[2 * i], v[2 * j + 1] - v[2 * i + 1]) }
        val mean = sides.average().toFloat()
        val angles = FloatArray(k) { interiorAngle(v, it, k) }
        val evenSides = sides.all { abs(it - mean) / mean < 0.16f }
        val regularAngle = (k - 2) * 180f / k
        when (k) {
            3 -> {
                if (sides.all { abs(it - mean) / mean < 0.12f }) return regular(v, 3)
                isosceles(v, sides)?.let { return it }
                rightTriangle(v, angles)?.let { return it }
                return PolyShape(v, true, "משולש")
            }
            4 -> {
                // A parallelogram's corners alternate a, 180-a: a consistent lean means it is not a sloppy rectangle.
                val skew = abs(angles[0] - angles[1] + angles[2] - angles[3]) / 4
                if (skew < 9f && angles.all { abs(it - 90f) < 14f }) return rectangle(v)
                quad(v, sides)?.let { return it }
                return PolyShape(v, true, "מרובע")
            }
            in 5..8 -> if (evenSides && angles.all { abs(it - regularAngle) < 16f }) return regular(v, k)
        }
        return PolyShape(v, true, "מצולע")
    }

    private fun regular(v: FloatArray, n: Int): Shape {
        val c = centroid(v)
        var r = 0f; for (i in 0 until n) r += hypot(v[2 * i] - c[0], v[2 * i + 1] - c[1]); r /= n
        val a = FloatArray(n) { atan2(v[2 * it + 1] - c[1], v[2 * it] - c[0]) }
        // Drawing direction decides whether the vertex angles go up or down by 2π/n.
        var d = a[1] - a[0]; while (d > PI) d -= TAU; while (d < -PI) d += TAU
        val sgn = if (d >= 0) 1f else -1f
        var sx = 0f; var sy = 0f
        for (i in 0 until n) { val t = a[i] - sgn * TAU * i / n; sx += cos(t * n); sy += sin(t * n) }
        var rot = atan2(sy, sx) / n
        val step = TAU / n
        val up = snapAngle(rot, step, deg(10f), -HALF_PI)
        rot = if (up != rot) up else snapAngle(rot, step, deg(10f), -HALF_PI + step / 2)
        return RegularShape(n, c[0], c[1], r, rot)
    }

    private fun rectangle(v: FloatArray): Shape {
        var sx = 0f; var sy = 0f
        for (i in 0 until 4) {
            val j = (i + 1) % 4; val ex = v[2 * j] - v[2 * i]; val ey = v[2 * j + 1] - v[2 * i + 1]
            val a = atan2(ey, ex); val l = hypot(ex, ey)          // long sides set the angle; short ones are shakier
            sx += l * cos(4 * a); sy += l * sin(4 * a)
        }
        var th = atan2(sy, sx) / 4
        th = snapAngle(th, HALF_PI, deg(8f))
        val ct = cos(th); val st = sin(th)
        var umin = Float.MAX_VALUE; var umax = -Float.MAX_VALUE; var vmin = Float.MAX_VALUE; var vmax = -Float.MAX_VALUE
        for (i in 0 until 4) {
            val uu = v[2 * i] * ct + v[2 * i + 1] * st; val vv = -v[2 * i] * st + v[2 * i + 1] * ct
            umin = min(umin, uu); umax = max(umax, uu); vmin = min(vmin, vv); vmax = max(vmax, vv)
        }
        var w = umax - umin; var h = vmax - vmin
        if (min(w, h) / max(w, h) > 0.87f) { val m = (w + h) / 2; w = m; h = m }
        val cu = (umax + umin) / 2; val cv = (vmax + vmin) / 2
        return RectShape(cu * ct - cv * st, cu * st + cv * ct, w, h, th)
    }

    /** Two equal sides: exact isosceles, base levelled when nearly horizontal. */
    private fun isosceles(v: FloatArray, sides: FloatArray): Shape? {
        for (b in 0 until 3) {
            val l1 = sides[(b + 1) % 3]; val l2 = sides[(b + 2) % 3]
            if (abs(l1 - l2) / ((l1 + l2) / 2) > 0.1f) continue
            val i0 = b; val i1 = (b + 1) % 3; val apex = (b + 2) % 3        // base = side b (vertex b -> b+1)
            val bx0 = v[2 * i0]; val by0 = v[2 * i0 + 1]; val bx1 = v[2 * i1]; val by1 = v[2 * i1 + 1]
            val mx = (bx0 + bx1) / 2; val my = (by0 + by1) / 2
            val half = hypot(bx1 - bx0, by1 - by0) / 2
            val leg = (l1 + l2) / 2
            if (leg <= half) return null
            var nx = -(by1 - by0); var ny = bx1 - bx0
            val nl = hypot(nx, ny); nx /= nl; ny /= nl
            if ((v[2 * apex] - mx) * nx + (v[2 * apex + 1] - my) * ny < 0) { nx = -nx; ny = -ny }
            val hgt = sqrt(leg * leg - half * half)
            val out = floatArrayOf(bx0, by0, bx1, by1, mx + nx * hgt, my + ny * hgt)
            levelEdge(out, 0, 1)
            return PolyShape(out, true, "משולש שווה שוקיים")
        }
        return null
    }

    private fun rightTriangle(v: FloatArray, angles: FloatArray): Shape? {
        val r = angles.indices.firstOrNull { abs(angles[it] - 90f) < 9f } ?: return null
        val a = (r + 1) % 3; val b = (r + 2) % 3
        val rx = v[2 * r]; val ry = v[2 * r + 1]
        val ax = v[2 * a] - rx; val ay = v[2 * a + 1] - ry
        val lb = hypot(v[2 * b] - rx, v[2 * b + 1] - ry); val la = hypot(ax, ay)
        var px = -ay / la; var py = ax / la
        if (px * (v[2 * b] - rx) + py * (v[2 * b + 1] - ry) < 0) { px = -px; py = -py }
        val out = floatArrayOf(rx, ry, v[2 * a], v[2 * a + 1], rx + px * lb, ry + py * lb)
        levelEdge(out, 0, 1)
        return PolyShape(out, true, "משולש ישר זווית")
    }

    /** Parallelogram (two parallel pairs) or trapezoid (one pair; isosceles when the legs are equal). */
    private fun quad(v: FloatArray, sides: FloatArray): Shape? {
        fun dir(i: Int): Float { val j = (i + 1) % 4; return atan2(v[2 * j + 1] - v[2 * i + 1], v[2 * j] - v[2 * i]) }
        fun parallel(i: Int, j: Int): Boolean { var d = abs(dir(i) - dir(j)) % PI.toFloat(); if (d > PI / 2) d = PI.toFloat() - d; return d < deg(10f) }
        val p02 = parallel(0, 2); val p13 = parallel(1, 3)
        if (p02 && p13) {
            val out = v.copyOf(); out[6] = out[0] + out[4] - out[2]; out[7] = out[1] + out[5] - out[3]
            levelEdge(out, 0, 1)
            val rhombus = sides.all { abs(it - sides.average()) / sides.average() < 0.1f }
            return PolyShape(out, true, if (rhombus) "מעוין" else "מקבילית")
        }
        if (!p02 && !p13) return null
        // Rotate the vertex order so the parallel bases are edges 0 (v0->v1) and 2 (v2->v3).
        val s = if (p02) 0 else 1
        val q = FloatArray(8) { v[(2 * s + it) % 8] }
        var tx = q[2] - q[0]; var ty = q[3] - q[1]
        val ex = q[4] - q[6]; val ey = q[5] - q[7]
        val tl = hypot(tx, ty); tx /= tl; ty /= tl
        val el = hypot(ex, ey)
        val avgx = tx + ex / el; val avgy = ty + ey / el; val al = hypot(avgx, avgy)
        tx = avgx / al; ty = avgy / al
        val ma = floatArrayOf((q[0] + q[2]) / 2, (q[1] + q[3]) / 2); val ha = tl / 2
        val mc = floatArrayOf((q[4] + q[6]) / 2, (q[5] + q[7]) / 2); val hc = el / 2
        val leg1 = hypot(q[4] - q[2], q[5] - q[3]); val leg2 = hypot(q[0] - q[6], q[1] - q[7])
        val iso = abs(leg1 - leg2) / ((leg1 + leg2) / 2) < 0.12f
        if (iso) {   // align the second base's middle with the first base's middle
            val nx = -ty; val ny = tx
            val off = (mc[0] - ma[0]) * nx + (mc[1] - ma[1]) * ny
            mc[0] = ma[0] + nx * off; mc[1] = ma[1] + ny * off
        }
        val out = floatArrayOf(ma[0] - tx * ha, ma[1] - ty * ha, ma[0] + tx * ha, ma[1] + ty * ha,
            mc[0] + tx * hc, mc[1] + ty * hc, mc[0] - tx * hc, mc[1] - ty * hc)
        levelEdge(out, 0, 1)
        return PolyShape(out, true, if (iso) "טרפז שווה שוקיים" else "טרפז")
    }

    /** Rotates the polygon about its centroid so edge (i,j) is exactly horizontal when it is within 8°. */
    private fun levelEdge(v: FloatArray, i: Int, j: Int) {
        val a = atan2(v[2 * j + 1] - v[2 * i + 1], v[2 * j] - v[2 * i])
        val s = snapAngle(a, PI.toFloat(), deg(8f))
        if (s != a) { val c = centroid(v); rotatePts(v, s - a, c[0], c[1]) }
    }

    // ---------------- geometry helpers ----------------
    private fun pathLength(p: FloatArray): Float { var l = 0f; var i = 2; while (i < p.size) { l += hypot(p[i] - p[i - 2], p[i + 1] - p[i - 1]); i += 2 }; return l }

    private fun resample(p: FloatArray, n: Int): FloatArray {
        val total = pathLength(p); if (total <= 0f) return p.copyOf()
        val step = total / (n - 1)
        val out = FloatArray(n * 2); out[0] = p[0]; out[1] = p[1]
        var k = 1; var acc = 0f; var px = p[0]; var py = p[1]; var i = 2
        while (i < p.size && k < n) {
            val qx = p[i]; val qy = p[i + 1]
            val dd = hypot(qx - px, qy - py)
            if (acc + dd >= step && dd > 0f) {
                val f = (step - acc) / dd
                px += (qx - px) * f; py += (qy - py) * f
                out[2 * k] = px; out[2 * k + 1] = py; k++; acc = 0f
            } else { acc += dd; px = qx; py = qy; i += 2 }
        }
        while (k < n) { out[2 * k] = p[p.size - 2]; out[2 * k + 1] = p[p.size - 1]; k++ }
        return out
    }

    private fun distToLine(x: Float, y: Float, x0: Float, y0: Float, x1: Float, y1: Float): Float {
        val l = hypot(x1 - x0, y1 - y0); if (l < 1e-3f) return hypot(x - x0, y - y0)
        return abs((y1 - y0) * x - (x1 - x0) * y + x1 * y0 - y1 * x0) / l
    }

    private fun distToSeg(x: Float, y: Float, x0: Float, y0: Float, x1: Float, y1: Float): Float {
        val dx = x1 - x0; val dy = y1 - y0; val l2 = dx * dx + dy * dy
        val t = if (l2 < 1e-6f) 0f else (((x - x0) * dx + (y - y0) * dy) / l2).coerceIn(0f, 1f)
        return hypot(x - (x0 + t * dx), y - (y0 + t * dy))
    }

    private fun meanDistToPoly(p: FloatArray, v: FloatArray, closed: Boolean): Float {
        val n = v.size / 2; val segs = if (closed) n else n - 1
        var sum = 0f
        for (k in 0 until p.size / 2) {
            var best = Float.MAX_VALUE
            for (e in 0 until segs) { val j = (e + 1) % n; best = min(best, distToSeg(p[2 * k], p[2 * k + 1], v[2 * e], v[2 * e + 1], v[2 * j], v[2 * j + 1])) }
            sum += best
        }
        return sum / (p.size / 2)
    }

    /** Douglas–Peucker: adds indices of points between a and b that are farther than eps from the chord. */
    private fun dp(p: FloatArray, a: Int, b: Int, eps: Float, out: MutableList<Int>) {
        if (b - a < 2) return
        var best = -1; var bestD = 0f
        for (k in a + 1 until b) { val dd = distToSeg(p[2 * k], p[2 * k + 1], p[2 * a], p[2 * a + 1], p[2 * b], p[2 * b + 1]); if (dd > bestD) { bestD = dd; best = k } }
        if (bestD > eps) { dp(p, a, best, eps, out); out += best; dp(p, best, b, eps, out) }
    }

    private fun closedPolygon(p: FloatArray, eps: Float): FloatArray {
        val n = p.size / 2
        var far = 0; var farD = 0f
        for (k in 1 until n) { val dd = hypot(p[2 * k] - p[0], p[2 * k + 1] - p[1]); if (dd > farD) { farD = dd; far = k } }
        val loop = FloatArray((n + 1) * 2).also { System.arraycopy(p, 0, it, 0, p.size); it[2 * n] = p[0]; it[2 * n + 1] = p[1] }
        val idx = mutableListOf(0); dp(loop, 0, far, eps, idx); idx += far; dp(loop, far, n, eps, idx)
        var v = idx.sorted().flatMap { listOf(loop[2 * it], loop[2 * it + 1]) }.toFloatArray()
        v = mergeStraight(v, true, 155f)
        v = mergeShortEdges(v)
        return mergeStraight(v, true, 155f)
    }

    /**
     * Moves each corner to where the lines fitted through its two edges meet. The Douglas–Peucker corner is just
     * one drawn point, often a jittery one a little before the real corner.
     */
    private fun refineCorners(p: FloatArray, v: FloatArray): FloatArray {
        val n = v.size / 2
        if (n < 3) return v
        // Each drawn point belongs to its nearest edge (the far side of a thin box is close too).
        val owner = IntArray(p.size / 2) { k ->
            var best = 0; var bd = Float.MAX_VALUE
            for (e in 0 until n) { val j = (e + 1) % n; val dd = distToSeg(p[2 * k], p[2 * k + 1], v[2 * e], v[2 * e + 1], v[2 * j], v[2 * j + 1]); if (dd < bd) { bd = dd; best = e } }
            best
        }
        // line per edge: point (cx, cy) and unit direction (dx, dy)
        val lines = Array(n) { e ->
            val j = (e + 1) % n
            val ax = v[2 * e]; val ay = v[2 * e + 1]; val bx = v[2 * j]; val by = v[2 * j + 1]
            val l2 = (bx - ax) * (bx - ax) + (by - ay) * (by - ay)
            var sx = 0f; var sy = 0f; var c = 0
            val xs = ArrayList<Float>(); val ys = ArrayList<Float>()
            if (l2 > 1e-3f) for (k in 0 until p.size / 2) {
                if (owner[k] != e) continue
                val x = p[2 * k]; val y = p[2 * k + 1]
                val t = ((x - ax) * (bx - ax) + (y - ay) * (by - ay)) / l2
                if (t < 0.15f || t > 0.85f) continue
                xs += x; ys += y; sx += x; sy += y; c++
            }
            if (c < 3) floatArrayOf(ax, ay, bx - ax, by - ay)
            else {
                val mx = sx / c; val my = sy / c
                var sxx = 0f; var syy = 0f; var sxy = 0f
                for (i in 0 until c) { val dx = xs[i] - mx; val dy = ys[i] - my; sxx += dx * dx; syy += dy * dy; sxy += dx * dy }
                val th = 0.5f * atan2(2 * sxy, sxx - syy)
                floatArrayOf(mx, my, cos(th), sin(th))
            }
        }
        val out = v.copyOf()
        for (i in 0 until n) {
            val pe = (i + n - 1) % n
            val a = lines[pe]; val b = lines[i]
            val hit = intersect(a[0], a[1], a[0] + a[2], a[1] + a[3], b[0], b[1], b[0] + b[2], b[1] + b[3]) ?: continue
            val lp = hypot(v[2 * i] - v[2 * pe], v[2 * i + 1] - v[2 * pe + 1])
            val nx = (i + 1) % n
            val ln = hypot(v[2 * nx] - v[2 * i], v[2 * nx + 1] - v[2 * i + 1])
            if (hypot(hit[0] - v[2 * i], hit[1] - v[2 * i + 1]) < 0.3f * min(lp, ln)) { out[2 * i] = hit[0]; out[2 * i + 1] = hit[1] }
        }
        return out
    }

    private fun interiorAngle(v: FloatArray, i: Int, n: Int): Float {
        val a = (i + n - 1) % n; val b = (i + 1) % n
        val ax = v[2 * a] - v[2 * i]; val ay = v[2 * a + 1] - v[2 * i + 1]
        val bx = v[2 * b] - v[2 * i]; val by = v[2 * b + 1] - v[2 * i + 1]
        val cosA = (ax * bx + ay * by) / (hypot(ax, ay) * hypot(bx, by)).coerceAtLeast(1e-6f)
        return (kotlin.math.acos(cosA.coerceIn(-1f, 1f)) * 180 / PI).toFloat()
    }

    /** Removes vertices that sit on a nearly straight run (angle above [maxAngle]). */
    private fun mergeStraight(v0: FloatArray, closed: Boolean, maxAngle: Float): FloatArray {
        var v = v0
        while (true) {
            val n = v.size / 2
            if (n <= (if (closed) 3 else 2)) return v
            var worst = -1; var worstA = maxAngle
            for (i in 0 until n) {
                if (!closed && (i == 0 || i == n - 1)) continue
                val a = interiorAngle(v, i, n)
                if (a > worstA) { worstA = a; worst = i }
            }
            if (worst < 0) return v
            v = v.filterIndexed { k, _ -> k / 2 != worst }.toFloatArray()
        }
    }

    /** A rounded corner often becomes two close vertices; replace them by the corner where their neighbours' edges meet. */
    private fun mergeShortEdges(v0: FloatArray): FloatArray {
        var v = v0
        while (v.size / 2 > 3) {
            val n = v.size / 2
            val lens = FloatArray(n) { i -> val j = (i + 1) % n; hypot(v[2 * j] - v[2 * i], v[2 * j + 1] - v[2 * i + 1]) }
            val mean = lens.average().toFloat()
            // Shortest edge whose neighbours meet close by: a cut-off corner. The short side of a thin box has
            // (nearly) parallel neighbours that never meet near it, so it stays.
            var e = -1; var hit: FloatArray? = null
            for (c in lens.indices.sortedBy { lens[it] }) {
                if (lens[c] > 0.25f * mean) break
                val a = c; val b = (c + 1) % n; val pa = (a + n - 1) % n; val nb = (b + 1) % n
                val h = intersect(v[2 * pa], v[2 * pa + 1], v[2 * a], v[2 * a + 1], v[2 * nb], v[2 * nb + 1], v[2 * b], v[2 * b + 1]) ?: continue
                val mx = (v[2 * a] + v[2 * b]) / 2; val my = (v[2 * a + 1] + v[2 * b + 1]) / 2
                if (hypot(h[0] - mx, h[1] - my) < 2.5f * lens[c] + 1f) { e = c; hit = h; break }
            }
            if (e < 0 || hit == null) return v
            val a = e; val b = (e + 1) % n
            val px = hit[0]; val py = hit[1]
            val out = ArrayList<Float>()
            for (i in 0 until n) {
                if (i == b) continue
                if (i == a) { out += px; out += py } else { out += v[2 * i]; out += v[2 * i + 1] }
            }
            v = out.toFloatArray()
        }
        return v
    }

    /** Intersection of line (p1,p2) with line (p3,p4), or null when (nearly) parallel. */
    private fun intersect(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float, x4: Float, y4: Float): FloatArray? {
        val den = (x1 - x2) * (y3 - y4) - (y1 - y2) * (x3 - x4)
        if (abs(den) < 1e-4f) return null
        val t = ((x1 - x3) * (y3 - y4) - (y1 - y3) * (x3 - x4)) / den
        return floatArrayOf(x1 + t * (x2 - x1), y1 + t * (y2 - y1))
    }
}
