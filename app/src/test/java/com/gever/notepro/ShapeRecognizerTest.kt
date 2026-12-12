package com.gever.notepro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Hand-drawn-like strokes (points ~3 units apart, a slow wobble and a little jitter) through the recognizer.
 * Cases come from the Notability lessons (2026-12): thin boxes, squares, parallelograms, zigzags, one-stroke arrows.
 */
class ShapeRecognizerTest {
    private val u = 1f

    /** Polyline through [v] (x,y pairs) with hand noise. */
    private fun draw(vararg v: Float, seed: Int = 1, jitter: Float = 1.2f, wobble: Float = 2f): FloatArray {
        val r = Random(seed); val out = ArrayList<Float>()
        var walked = 0f
        for (i in 0 until v.size / 2 - 1) {
            val ax = v[2 * i]; val ay = v[2 * i + 1]; val bx = v[2 * i + 2]; val by = v[2 * i + 3]
            val l = hypot(bx - ax, by - ay); val n = maxOf(1, (l / 3f).toInt())
            val nx = -(by - ay) / l; val ny = (bx - ax) / l
            for (k in 0 until n) {
                val f = k / n.toFloat(); walked += l / n
                val w = wobble * sin(walked / 40f) + (r.nextFloat() - 0.5f) * 2 * jitter
                out += ax + (bx - ax) * f + nx * w; out += ay + (by - ay) * f + ny * w
            }
        }
        out += v[v.size - 2]; out += v[v.size - 1]
        return out.toFloatArray()
    }

    private fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float, seed: Int = 1): FloatArray {
        val r = Random(seed); val out = ArrayList<Float>()
        val n = 140
        for (i in 0..n + 4) {      // a small overshoot past the start, as people do
            val t = 2 * PI * i / n
            val j = 1f + (r.nextFloat() - 0.5f) * 0.02f
            out += cx + (rx * cos(t)).toFloat() * j; out += cy + (ry * sin(t)).toFloat() * j
        }
        return out.toFloatArray()
    }

    private fun rec(p: FloatArray) = ShapeRecognizer.recognize(p, u)

    // ---------------- closed shapes ----------------
    @Test fun rectangle() {
        val s = rec(draw(100f, 100f, 400f, 100f, 400f, 300f, 100f, 300f, 100f, 102f))
        assertTrue("got $s", s is RectShape)
    }

    @Test fun thinRectangles() {
        for ((w, seed) in listOf(360f to 1, 600f to 2, 720f to 3)) {      // 6:1, 10:1, 12:1
            val s = rec(draw(100f, 100f, 100f + w, 100f, 100f + w, 160f, 100f, 160f, 100f, 101f, seed = seed, wobble = 1f, jitter = 0.8f))
            assertTrue("$w x 60 -> ${s?.name}", s is RectShape)
        }
    }

    @Test fun squaresFromEveryCorner() {
        val c = floatArrayOf(100f, 100f, 300f, 100f, 300f, 300f, 100f, 300f)
        for (start in 0 until 4) for (seed in 1..3) {
            val v = FloatArray(10) { c[(2 * start + it) % 8] }
            val s = rec(draw(*v, seed = seed))
            assertTrue("start $start seed $seed -> ${s?.name}", s is RectShape)
            s as RectShape
            assertEquals(s.w, s.h, 0.01f)
        }
    }

    @Test fun circleAndEllipse() {
        val c = rec(ellipse(300f, 300f, 120f, 120f))
        assertTrue("got ${c?.name}", c is EllipseShape && c.perfect)
        val e = rec(ellipse(300f, 300f, 200f, 100f))
        assertTrue("got ${e?.name}", e is EllipseShape && !e.perfect)
    }

    @Test fun parallelogramStaysParallelogram() {
        val s = rec(draw(100f, 300f, 400f, 300f, 480f, 120f, 180f, 120f, 100f, 298f))
        assertTrue("got ${s?.name}", s is PolyShape && s.name == "מקבילית")
    }

    @Test fun triangle() {
        val s = rec(draw(100f, 300f, 400f, 300f, 250f, 60f, 101f, 299f))
        assertTrue("got ${s?.name}", s is RegularShape || s is PolyShape)
    }

    // ---------------- open strokes ----------------
    @Test fun straightLine() {
        val s = rec(draw(100f, 100f, 500f, 104f))
        assertTrue("got ${s?.name}", s is LineShape && s.head == 0f)
    }

    /** A hand-drawn sine: [cycles] periods, [amp] high, [len] long, turned by [deg]. */
    private fun sine(len: Float, amp: Float, cycles: Float, deg: Float = 0f, seed: Int = 1): FloatArray {
        val r = Random(seed); val out = ArrayList<Float>()
        val n = (len / 3f).toInt(); val a = deg * PI.toFloat() / 180f
        for (k in 0..n) {
            val t = k / n.toFloat()
            val x = len * t; val y = amp * (1f + (r.nextFloat() - 0.5f) * 0.12f) * sin(2 * PI * cycles * t).toFloat() + (r.nextFloat() - 0.5f) * 1.5f
            out += 100f + x * cos(a) - y * sin(a); out += 300f + x * sin(a) + y * cos(a)
        }
        return out.toFloatArray()
    }

    @Test fun waves() {
        for ((cyc, deg) in listOf(1.5f to 0f, 2f to 0f, 3f to 10f, 4f to -30f, 2.5f to 90f)) for (seed in 1..3) {
            val s = rec(sine(480f, 40f, cyc, deg, seed))
            assertTrue("$cyc waves at $deg° (seed $seed): got ${s?.name}", s is WaveShape)
            s as WaveShape
            assertEquals("cycles", cyc, s.cycles, 0.01f)
            assertEquals("height", 40f, abs(s.amp), 8f)
        }
    }

    @Test fun looseClosedShapes() {
        // the end stops short of the start (a gap of ~20% of the way round)
        var s = rec(draw(100f, 100f, 400f, 100f, 400f, 300f, 100f, 300f, 100f, 160f))
        assertTrue("short end: got ${s?.name}", s is RectShape)
        // the end runs on past the start, along the first side
        s = rec(draw(100f, 100f, 400f, 100f, 400f, 300f, 100f, 300f, 100f, 100f, 180f, 104f))
        assertTrue("overshoot: got ${s?.name}", s is RectShape)
        s = rec(draw(200f, 100f, 350f, 360f, 50f, 360f, 200f, 100f, 260f, 205f))
        assertTrue("triangle overshoot: got ${s?.name}", s != null && s.closed)
    }

    @Test fun arcIsNotAWave() {
        val s = rec(sine(400f, 60f, 0.5f))
        assertTrue("got ${s?.name}", s !is WaveShape)
    }

    @Test fun zigzagIsNotAWave() {
        val v = ArrayList<Float>()
        for (i in 0..8) { v += 100f + 50f * i; v += 200f + if (i % 2 == 0) 0f else 40f }
        val s = rec(draw(*v.toFloatArray(), wobble = 0.5f, jitter = 0.5f))
        assertTrue("got ${s?.name}", s is PolyShape)
    }

    @Test fun zigzagIsNotALine() {
        // 6 teeth, amplitude 20 on a 480 long chord (about 4%): a spring, not a line.
        val v = ArrayList<Float>()
        for (i in 0..12) { v += 100f + 40f * i; v += 200f + if (i % 2 == 0) 0f else 20f }
        val s = rec(draw(*v.toFloatArray(), wobble = 0.5f, jitter = 0.5f))
        assertTrue("got ${s?.name}", s !is LineShape)
    }

    @Test fun lShapeAndCheckMarkAreNotArrows() {
        val l = rec(draw(100f, 100f, 100f, 400f, 300f, 400f))
        assertTrue("L -> ${l?.name}", !(l is LineShape && l.head > 0f))
        val v = rec(draw(100f, 300f, 160f, 380f, 400f, 100f))
        assertTrue("check -> ${v?.name}", !(v is LineShape && v.head > 0f))
        val vv = rec(draw(100f, 100f, 250f, 400f, 400f, 100f))
        assertTrue("V -> ${vv?.name}", !(vv is LineShape && vv.head > 0f))
    }

    // ---------------- one-stroke arrows ----------------
    private fun assertArrow(s: Shape?, tipX: Float, tipY: Float, tailX: Float, tailY: Float, what: String) {
        assertNotNull("$what -> null", s)
        assertTrue("$what -> ${s!!.name}", s is LineShape && s.head > 0f)
        s as LineShape
        assertTrue("$what tip (${s.x2},${s.y2})", hypot(s.x2 - tipX, s.y2 - tipY) < 25f)
        assertTrue("$what tail (${s.x1},${s.y1})", hypot(s.x1 - tailX, s.y1 - tailY) < 25f)
    }

    /** Rotates (x,y) pairs about (300,300) by [deg]. */
    private fun rot(deg: Int, vararg p: Float): FloatArray {
        val a = deg * PI / 180; val c = cos(a).toFloat(); val s = sin(a).toFloat()
        return FloatArray(p.size) { i -> if (i % 2 == 0) 300 + (p[i] - 300) * c - (p[i + 1] - 300) * s else 300 + (p[i - 1] - 300) * s + (p[i] - 300) * c }
    }

    @Test fun arrowShaftFirstBackAndForth() {
        for (deg in listOf(0, 90, 180, 270, 30)) {
            // tail (100,300) -> tip (500,300) -> barb -> back to tip -> other barb
            val v = rot(deg, 100f, 300f, 500f, 300f, 440f, 260f, 500f, 300f, 440f, 340f)
            val t = rot(deg, 500f, 300f, 100f, 300f)
            assertArrow(rec(draw(*v)), t[0], t[1], t[2], t[3], "shaft-first $deg°")
        }
    }

    @Test fun arrowShaftFirstClosedHead() {
        val s = rec(draw(100f, 300f, 500f, 300f, 440f, 260f, 440f, 340f, 500f, 300f))
        assertArrow(s, 500f, 300f, 100f, 300f, "closed head")
    }

    @Test fun arrowHeadFirst() {
        for (deg in listOf(0, 90, 180, 270)) {
            // barb -> tip -> barb -> back to the tip -> down the shaft
            val v = rot(deg, 300f, 160f, 340f, 100f, 380f, 160f, 340f, 100f, 340f, 500f)
            val t = rot(deg, 340f, 100f, 340f, 500f)
            assertArrow(rec(draw(*v)), t[0], t[1], t[2], t[3], "head-first $deg°")
            // barb -> tip -> barb -> middle of the base -> shaft (a filled-looking head)
            val w = rot(deg, 300f, 160f, 340f, 100f, 380f, 160f, 340f, 160f, 340f, 500f)
            assertArrow(rec(draw(*w, seed = 5)), t[0], t[1], t[2], t[3], "head-first via base $deg°")
        }
    }

    @Test fun lineToolGeometry() {
        val a = LineShape(100f, 100f, 400f, 100f, 50f)
        assertEquals(LineEnd.ARROW, a.endEnd)
        val c = a.copy() as LineShape
        assertEquals(50f, c.head, 0f); assertEquals(a.id, c.id)
        // the middle handle is free: the curve passes through it anywhere (also off-centre), and back to straight
        a.moveHandle(2, 180f, 40f)
        assertEquals(LineKind.CURVED, a.kind)
        val m = a.mid(); assertEquals(180f, m[0], 0.5f); assertEquals(40f, m[1], 0.5f)
        val p = a.path(); val half = p.size / 2 / 2
        assertEquals(180f, p[2 * half], 0.5f); assertEquals(40f, p[2 * half + 1], 0.5f)
        // parallel to start->end at the handle (Notability's curve)
        assertEquals(p[2 * half + 1], p[2 * half + 3], 0.5f)
        a.moveHandle(2, 250f, 101f)
        assertEquals(LineKind.STRAIGHT, a.kind)
        // elbow: the middle part follows the handle; dragged past the ends it makes a U
        val e = LineShape(100f, 100f, 400f, 300f, kind = LineKind.ELBOW)
        e.moveHandle(2, 160f, 200f)
        val ep = e.path()
        assertEquals(100f, ep[0], 0f); assertEquals(300f, ep[ep.size - 1], 0f)
        val mids = (0 until ep.size / 2).filter { ep[2 * it + 1] in 113f..287f }.map { ep[2 * it] }
        assertTrue(mids.isNotEmpty() && mids.all { kotlin.math.abs(it - 160f) < 0.5f })
        val u = LineShape(100f, 300f, 400f, 300f, kind = LineKind.ELBOW)
        u.moveHandle(2, 250f, 150f)
        val up = u.path()
        val tops = (0 until up.size / 2).filter { up[2 * it] in 115f..385f }.map { up[2 * it + 1] }
        assertTrue(tops.all { kotlin.math.abs(it - 150f) < 0.5f })      // the middle part went up: a U
        // every end mark keeps the outline one continuous path that still starts / ends at the line ends
        for (end in 0..4) {
            val l = LineShape(100f, 100f, 400f, 100f, startEnd = end, endEnd = end)
            val o = l.outline(4f)
            assertTrue(o.size > 4)
            var maxJump = 0f
            var i = 2; while (i < o.size) { maxJump = maxOf(maxJump, hypot(o[i] - o[i - 2], o[i + 1] - o[i - 1])); i += 2 }
            assertTrue("end $end jump $maxJump", maxJump <= 8.01f)
        }
    }

    /** Same strokes with other noise and at other zoom levels: count how many come out right. */
    @Test fun robustAcrossSeedsAndZoom() {
        var ok = 0; var all = 0; val bad = ArrayList<String>()
        for (zoom in listOf(0.6f, 1f, 1.6f)) for (seed in 1..6) {
            fun z(vararg v: Float) = FloatArray(v.size) { v[it] * zoom }
            fun check(what: String, good: Boolean) { all++; if (good) ok++ else bad += "$what z$zoom s$seed" }
            val uu = zoom          // drawing the same on-screen size at another zoom
            val a = ShapeRecognizer.recognize(draw(*z(100f, 300f, 500f, 300f, 440f, 262f, 500f, 300f, 440f, 338f), seed = seed), uu)
            check("arrow", a is LineShape && a.head > 0f)
            val h = ShapeRecognizer.recognize(draw(*z(300f, 160f, 340f, 100f, 380f, 160f, 340f, 100f, 340f, 500f), seed = seed), uu)
            check("head-first", h is LineShape && h.head > 0f)
            val r = ShapeRecognizer.recognize(draw(*z(100f, 100f, 700f, 100f, 700f, 160f, 100f, 160f, 100f, 102f), seed = seed, wobble = 1f, jitter = 0.8f), uu)
            check("10:1 box", r is RectShape)
            val q = ShapeRecognizer.recognize(draw(*z(200f, 100f, 400f, 100f, 400f, 300f, 200f, 300f, 200f, 102f), seed = seed), uu)
            check("square", q is RectShape && q.w == q.h)
            val c = ShapeRecognizer.recognize(ellipse(300f * zoom, 300f * zoom, 120f * zoom, 120f * zoom, seed), uu)
            check("circle", c is EllipseShape)
            val l = ShapeRecognizer.recognize(draw(*z(100f, 300f, 160f, 380f, 400f, 100f), seed = seed), uu)
            check("check-not-arrow", !(l is LineShape && l.head > 0f))
        }
        println("robust: $ok / $all; misses: $bad")
        assertTrue("only $ok of $all: $bad", ok >= all * 0.95)
    }
}
