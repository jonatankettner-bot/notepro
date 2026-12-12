package com.gever.notepro

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Things placed on a page that are not ink: a picture, a sticker or a sticky note. */
enum class ItemType { IMAGE, STICKER, NOTE, TEXT, MATH }

/** Text box paragraph styles (lessons round 7): size in page units and bold. */
val TEXT_STYLES = listOf(Triple("כותרת", 54f, true), Triple("כותרת 1", 40f, true), Triple("כותרת 2", 32f, true),
    Triple("גוף", 24f, false), Triple("הערה קטנה", 18f, false))

/** Sticky-note colours: yellow, orange, red, turquoise, green, purple (pastel, own values). */
val NOTE_COLORS = intArrayOf(0xFFFFF18C.toInt(), 0xFFFFC08A.toInt(), 0xFFFF9C9C.toInt(), 0xFF9EE8E2.toInt(),
    0xFFB8EC86.toInt(), 0xFFC2B3F5.toInt())

/** Sticky-note paper (PageItem.style for NOTE): 0 blank, 1..4 lined, 5..8 grid, 9..12 dots (dense -> sparse). */
object NoteTemplate {
    /** Lines / dots across the note's width for density d = 0..3. */
    private val COUNTS = intArrayOf(14, 10, 7, 5)
    fun kind(t: Int) = when (t) { in 1..4 -> 1; in 5..8 -> 2; in 9..12 -> 3; else -> 0 }
    fun count(t: Int) = COUNTS[((t - 1) % 4).coerceIn(0, 3)]

    /** A new note's width in page units: the line / grid spacing is counted on this width. */
    const val BASE_W = 300f

    /**
     * Draws template [t] in [r]. On the page the spacing is fixed ([base] = BASE_W, owner 2026-12-12, like Notability):
     * resizing a note shows more or fewer lines / cells and never stretches them. Previews pass their own width.
     */
    fun draw(c: Canvas, r: RectF, t: Int, p: Paint, base: Float = BASE_W) {
        val k = kind(t); if (k == 0) return
        val step = base / count(t)
        when (k) {
            1 -> { var y = r.top + step; while (y < r.bottom - 1f) { c.drawLine(r.left, y, r.right, y, p); y += step } }
            2 -> {
                var y = r.top + step; while (y < r.bottom - 1f) { c.drawLine(r.left, y, r.right, y, p); y += step }
                var x = r.left + step; while (x < r.right - 1f) { c.drawLine(x, r.top, x, r.bottom, p); x += step }
            }
            3 -> {
                val rad = p.strokeWidth * 1.3f
                var y = r.top + step; while (y < r.bottom - 1f) { var x = r.left + step; while (x < r.right - 1f) { c.drawCircle(x, y, rad, p); x += step }; y += step }
            }
        }
    }
}

/** Label sticker colours (strong, readable with white text). */
val LABEL_COLORS = intArrayOf(0xFFE53935.toInt(), 0xFFF57C00.toInt(), 0xFF2E7D32.toInt(), 0xFF1E63D6.toInt(),
    0xFF7B3FC4.toInt(), 0xFFD81B60.toInt(), 0xFF00897B.toInt(), 0xFF455A64.toInt())

private fun labels(vararg t: String) = t.mapIndexed { i, x -> "label:${i % LABEL_COLORS.size}:$x" }

/**
 * Built-in stickers grouped by topic. A plain string is an emoji; "label:<colour>:<text>" is a coloured Hebrew
 * label; "num:<colour>:<n>" a numbered circle (lessons round 5: study stickers in Hebrew).
 */
val STICKERS: List<Pair<String, List<String>>> = listOf(
    // Illustrated stickers: Fluent Emoji 3D by Microsoft (MIT licence, assets/stickers/fluent/LICENSE-fluentui-emoji.txt).
    "מדבקות" to listOf("asset:fluent/books.png", "asset:fluent/open_book.png", "asset:fluent/notebook.png", "asset:fluent/memo.png", "asset:fluent/pencil.png", "asset:fluent/straight_ruler.png", "asset:fluent/triangular_ruler.png", "asset:fluent/paperclip.png", "asset:fluent/pushpin.png", "asset:fluent/calendar.png", "asset:fluent/alarm_clock.png", "asset:fluent/hourglass_done.png", "asset:fluent/laptop.png", "asset:fluent/bar_chart.png", "asset:fluent/light_bulb.png", "asset:fluent/brain.png", "asset:fluent/graduation_cap.png", "asset:fluent/test_tube.png", "asset:fluent/alembic.png", "asset:fluent/petri_dish.png", "asset:fluent/microscope.png", "asset:fluent/atom_symbol.png", "asset:fluent/magnet.png", "asset:fluent/thermometer.png", "asset:fluent/droplet.png", "asset:fluent/drop_of_blood.png", "asset:fluent/fire.png", "asset:fluent/check_mark_button.png", "asset:fluent/cross_mark.png", "asset:fluent/red_exclamation_mark.png", "asset:fluent/red_question_mark.png", "asset:fluent/warning.png", "asset:fluent/bullseye.png", "asset:fluent/star.png", "asset:fluent/glowing_star.png", "asset:fluent/sparkles.png", "asset:fluent/hundred_points.png", "asset:fluent/trophy.png", "asset:fluent/thumbs_up.png", "asset:fluent/clapping_hands.png", "asset:fluent/party_popper.png", "asset:fluent/rocket.png", "asset:fluent/hot_beverage.png", "asset:fluent/crystal_ball.png"),
    "סרטי וואשי" to (0 until 8).map { "art:washi:$it" },
    "לימודים בעברית" to labels("חשוב!", "למבחן", "לחזור על זה", "לא הבנתי", "הגדרה", "משפט", "הוכחה", "דוגמה",
        "נוסחה", "סיכום", "שאלה", "תשובה", "תרגיל", "שיעורי בית", "להגשה", "בוחן", "מעבדה", "הרצאה", "תרגול",
        "לשאול את המרצה", "✓ סיימתי", "היום", "השבוע", "דדליין"),
    "כימיה" to labels("מנגנון", "תגובה", "שיווי משקל", "קטליזטור", "חומצה", "בסיס", "חמצון", "חיזור", "ΔH", "pKa",
        "סטריאוכימיה", "ספקטרוסקופיה", "קינטיקה", "תרמודינמיקה") +
        listOf("🧪", "⚗️", "🔬", "🧬", "⚛️", "🌡️", "🔥", "💧", "⚡", "🧲", "☢️", "🧯"),
    "ימים ומספרים" to labels("יום א'", "יום ב'", "יום ג'", "יום ד'", "יום ה'", "יום ו'", "שבת") +
        (1..12).map { "num:${(it - 1) % LABEL_COLORS.size}:$it" },
    "מדע" to listOf("🧪", "⚗️", "🔬", "🧬", "⚛️", "🧫", "💊", "🌡️", "🔥", "💧", "⚡", "🧲", "🌍", "🔭", "🧯", "☢️"),
    "סימונים" to listOf("⭐", "✅", "❌", "❗", "❓", "📌", "🎯", "💡", "🔑", "⚠️", "💯", "🏆", "➡️", "⬅️", "🔁", "🆕"),
    "לימודים" to listOf("📚", "📝", "📖", "🗓️", "⏰", "🧠", "✏️", "📐", "📏", "🖊️", "🎓", "💻", "🧮", "📊", "📎", "🗂️"),
    "רגש" to listOf("😀", "😎", "🤓", "🥳", "😴", "🤯", "😅", "🙃", "👍", "👏", "🙌", "💪", "❤️", "🎉", "☕", "🍀"),
)

/** One placed object, in page units: centre, size, rotation (radians). */
class PageItem(
    val id: String, val type: ItemType,
    var cx: Float, var cy: Float, var w: Float, var h: Float, var rot: Float = 0f,
    var file: String = "", var sticker: String = "", var text: String = "", var color: Int = NOTE_COLORS[0],
) {
    /** Group id (0 = none): the lasso picks a whole group together. */
    var group = 0L
    /** Locked: cannot be moved by the lasso. */
    var locked = false
    /** Mirrored left-right (pictures and stickers). */
    var flip = false
    /** TEXT: paragraph style, index into TEXT_STYLES. */
    var style = 3
    /** TEXT: own size in page units (0 = the style's size) and bold (-1 = the style's, 0 = no, 1 = yes). */
    var size = 0f
    var bold = -1

    /** Fits the text box's height to its text (centre moves so the top stays). */
    fun fitTextHeight() { val nh = TextArt.height(this); cy += (nh - h) / 2; h = nh }

    fun copy(newId: String = id) = PageItem(newId, type, cx, cy, w, h, rot, file, sticker, text, color).also {
        it.group = group; it.locked = locked; it.flip = flip; it.style = style; it.size = size; it.bold = bold
    }

    /** Corners x,y: top-left, top-right, bottom-right, bottom-left (before rotation, in that order). */
    fun corners(): FloatArray {
        val c = cos(rot); val s = sin(rot)
        val l = floatArrayOf(-w / 2, -h / 2, w / 2, -h / 2, w / 2, h / 2, -w / 2, h / 2)
        return FloatArray(8) { i -> val x = l[i - i % 2]; val y = l[i - i % 2 + 1]; if (i % 2 == 0) cx + x * c - y * s else cy + x * s + y * c }
    }

    fun bounds(): RectF { val k = corners(); return RectF(minOf(k[0], k[2], k[4], k[6]), minOf(k[1], k[3], k[5], k[7]), maxOf(k[0], k[2], k[4], k[6]), maxOf(k[1], k[3], k[5], k[7])) }

    /** Point in the item's own (unrotated, centred) frame. */
    fun local(x: Float, y: Float): FloatArray { val c = cos(-rot); val s = sin(-rot); val dx = x - cx; val dy = y - cy; return floatArrayOf(dx * c - dy * s, dx * s + dy * c) }

    fun contains(x: Float, y: Float, pad: Float = 0f): Boolean { val l = local(x, y); return abs(l[0]) <= w / 2 + pad && abs(l[1]) <= h / 2 + pad }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("type", type.name).put("cx", cx.toDouble()).put("cy", cy.toDouble())
        .put("w", w.toDouble()).put("h", h.toDouble()).put("rot", rot.toDouble()).put("file", file).put("sticker", sticker)
        .put("text", text).put("color", color)
        .apply { if (group != 0L) put("g", group); if (locked) put("lock", true); if (flip) put("flip", true); if (type == ItemType.TEXT || type == ItemType.NOTE) put("style", style)
            if (size > 0f) put("sz", size.toDouble()); if (bold >= 0) put("b", bold) }

    companion object {
        fun fromJson(o: JSONObject): PageItem? = runCatching {
            PageItem(o.getString("id"), ItemType.valueOf(o.getString("type")), o.getDouble("cx").toFloat(), o.getDouble("cy").toFloat(),
                o.getDouble("w").toFloat(), o.getDouble("h").toFloat(), o.optDouble("rot", 0.0).toFloat(), o.optString("file"),
                o.optString("sticker"), o.optString("text"), o.optInt("color", NOTE_COLORS[0])).apply {
                group = o.optLong("g", 0L); locked = o.optBoolean("lock", false); flip = o.optBoolean("flip", false)
                style = o.optInt("style", if (type == ItemType.NOTE) 0 else 3)
                size = o.optDouble("sz", 0.0).toFloat(); bold = o.optInt("b", -1)
            }
        }.getOrNull()
    }
}

/** "My stickers": pictures saved from a selection (lessons round 4), PNG files in filesDir/stickers. */
object MyStickers {
    fun dir(ctx: android.content.Context) = java.io.File(ctx.filesDir, "stickers").apply { mkdirs() }
    fun save(ctx: android.content.Context, bmp: Bitmap): java.io.File {
        val f = java.io.File(dir(ctx), "mine_${System.currentTimeMillis()}.png")
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return f
    }
    fun list(ctx: android.content.Context): List<java.io.File> =
        dir(ctx).listFiles { f -> f.name.endsWith(".png") }?.sortedByDescending { it.lastModified() } ?: emptyList()
}

/** Pictures of built-in stickers (emoji, labels, numbers), drawn once and cached. */
object StickerArt {
    private val cache = HashMap<String, Bitmap>()
    /** Set once by the activity, for the illustrated stickers in assets/. */
    var assets: android.content.res.AssetManager? = null

    private val WASHI = intArrayOf(0xFFF7B5C8.toInt(), 0xFFAEDBF5.toInt(), 0xFFFFE08A.toInt(), 0xFFB9E4B0.toInt(),
        0xFFD6C4F5.toInt(), 0xFFFFC7A1.toInt(), 0xFFC9D3DE.toInt(), 0xFFA8E6DC.toInt())

    /** Washi tape (own drawing): a see-through pastel strip with torn ends and a pattern. */
    private fun washi(i: Int): Bitmap {
        val w = 640; val h = 128
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        val path = android.graphics.Path()
        path.moveTo(0f, 0f)
        var x = 0f; while (x < w) { path.lineTo(x, 0f); x += 16f }
        var y = 0f; var k = 0; while (y < h) { path.lineTo(w - (if (k % 2 == 0) 0f else 10f), y); y += 10f; k++ }
        path.lineTo(w.toFloat(), h.toFloat()); path.lineTo(0f, h.toFloat())
        y = h.toFloat(); k = 0; while (y > 0) { path.lineTo(if (k % 2 == 0) 0f else 10f, y); y -= 10f; k++ }
        path.close()
        val base = WASHI[i % WASHI.size]
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (base and 0x00FFFFFF) or 0xD0000000.toInt() }
        c.drawPath(path, fill)
        c.save(); c.clipPath(path)
        val pat = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55FFFFFF; strokeWidth = 10f }
        when (i % 4) {
            0 -> { var s0 = -h.toFloat(); while (s0 < w) { c.drawLine(s0, h.toFloat(), s0 + h, 0f, pat); s0 += 34f } }      // stripes
            1 -> { var yy = 22f; while (yy < h) { var xx = 22f; while (xx < w) { c.drawCircle(xx, yy, 7f, pat); xx += 40f }; yy += 40f } }  // dots
            2 -> { pat.strokeWidth = 4f; var xx = 0f; while (xx < w) { c.drawLine(xx, 0f, xx, h.toFloat(), pat); xx += 26f }
                   var yy = 0f; while (yy < h) { c.drawLine(0f, yy, w.toFloat(), yy, pat); yy += 26f } }                       // grid
            else -> { pat.strokeWidth = 6f; c.drawLine(0f, 20f, w.toFloat(), 20f, pat); c.drawLine(0f, h - 20f, w.toFloat(), h - 20f, pat) }
        }
        c.restore()
        return b
    }

    fun bitmap(e: String): Bitmap = cache.getOrPut(e) {
        when {
            e.startsWith("asset:") -> runCatching { assets!!.open("stickers/" + e.removePrefix("asset:")).use { android.graphics.BitmapFactory.decodeStream(it) } }
                .getOrNull() ?: Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            e.startsWith("art:washi:") -> washi(e.removePrefix("art:washi:").toIntOrNull() ?: 0)
            e.startsWith("label:") -> {
                val parts = e.split(":", limit = 3); val color = LABEL_COLORS[parts[1].toIntOrNull()?.coerceIn(0, LABEL_COLORS.size - 1) ?: 0]
                val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 64f; this.color = android.graphics.Color.WHITE; typeface = Typeface.DEFAULT_BOLD }
                val text = parts[2]
                val tw = android.text.Layout.getDesiredWidth(text, tp).toInt() + 2
                val h = 104; val w = tw + 72
                val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(b)
                c.drawRoundRect(2f, 2f, w - 2f, h - 2f, h / 2f, h / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
                val lay = StaticLayout.Builder.obtain(text, 0, text.length, tp, tw).setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setTextDirection(android.text.TextDirectionHeuristics.FIRSTSTRONG_RTL).setIncludePad(false).build()
                c.save(); c.translate(36f, (h - lay.height) / 2f); lay.draw(c); c.restore()
                b
            }
            e.startsWith("num:") -> {
                val parts = e.split(":", limit = 3); val color = LABEL_COLORS[parts[1].toIntOrNull()?.coerceIn(0, LABEL_COLORS.size - 1) ?: 0]
                val size = 160; val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888); val c = Canvas(b)
                c.drawCircle(size / 2f, size / 2f, size / 2f - 3, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 92f; this.color = android.graphics.Color.WHITE; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
                val fm = p.fontMetrics
                c.drawText(parts[2], size / 2f, size / 2f - (fm.ascent + fm.descent) / 2, p)
                b
            }
            else -> {   // emoji: very large glyphs do not draw reliably on a hardware canvas, so a bitmap
                val size = 256
                val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size * 0.8f; textAlign = Paint.Align.CENTER }
                val fm = p.fontMetrics
                Canvas(b).drawText(e, size / 2f, size / 2f - (fm.ascent + fm.descent) / 2, p)
                b
            }
        }
    }

    /** Size on the page (page units) for a new sticker: labels are wide, the rest square. */
    fun pageSize(e: String): FloatArray {
        val b = bitmap(e)
        return when {
            e.startsWith("label:") -> floatArrayOf(64f * b.width / b.height, 64f)
            e.startsWith("art:washi:") -> floatArrayOf(300f, 60f)
            e.startsWith("asset:") -> floatArrayOf(130f, 130f)
            else -> floatArrayOf(110f, 110f)
        }
    }
}

/** Text boxes: one StaticLayout per (text, style, colour, width), cached. Mixed Hebrew / English is laid out right. */
object TextArt {
    private val cache = object : LinkedHashMap<String, StaticLayout>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, StaticLayout>?) = size > 64
    }
    fun layout(text: String, style: Int, color: Int, width: Float, size: Float = 0f, bold: Int = -1): StaticLayout =
        cache.getOrPut("$style|$size|$bold|$color|${width.toInt()}|$text") {
        val st = TEXT_STYLES[style.coerceIn(0, TEXT_STYLES.size - 1)]
        val isBold = if (bold >= 0) bold == 1 else st.third
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = if (size > 0f) size else st.second; this.color = color; typeface = if (isBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT }
        val t = text.ifEmpty { " " }
        StaticLayout.Builder.obtain(t, 0, t.length, tp, width.toInt().coerceAtLeast(10))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setTextDirection(android.text.TextDirectionHeuristics.FIRSTSTRONG_RTL)
            .setLineSpacing(0f, 1.15f).build()
    }
    fun layout(it: PageItem): StaticLayout = layout(it.text, it.style, it.color, it.w, it.size, it.bold)
    fun height(it: PageItem) = layout(it.text, it.style, INK, it.w, it.size, it.bold).height.toFloat() + 4f
    fun height(text: String, style: Int, width: Float) = layout(text, style, INK, width).height.toFloat() + 4f
}

/** Formulas (LaTeX with our \ce{} for chemistry) drawn by JLaTeXMath into bitmaps, cached. Null = the LaTeX has an error. */
object MathArt {
    private const val PX = 96f
    /** Page units per bitmap pixel: a formula comes out about as big as handwriting. */
    const val UNIT = 0.42f
    private val cache = HashMap<String, Bitmap?>()
    fun bitmap(latex: String, color: Int): Bitmap? = cache.getOrPut("$color|$latex") {
        runCatching {
            val d = ru.noties.jlatexmath.JLatexMathDrawable.builder(Chem.expand(latex)).textSize(PX).color(color).padding(6).build()
            val w = d.intrinsicWidth.coerceAtLeast(1); val h = d.intrinsicHeight.coerceAtLeast(1)
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b -> d.setBounds(0, 0, w, h); d.draw(Canvas(b)) }
        }.getOrNull()
    }
}

/** Draws items (in page units; the canvas already has the page transform). */
class ItemPainter(private val loadImage: (String) -> Bitmap?) {
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val notePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x22000000 }
    private val tplPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26000000 }
    private val missing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE3E6EB.toInt() }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = INK; textSize = 20f; typeface = Typeface.DEFAULT }
    private val r = RectF()

    fun draw(c: Canvas, it: PageItem) {
        c.save()
        c.translate(it.cx, it.cy); c.rotate(Math.toDegrees(it.rot.toDouble()).toFloat())
        r.set(-it.w / 2, -it.h / 2, it.w / 2, it.h / 2)
        if (it.flip && (it.type == ItemType.IMAGE || it.type == ItemType.STICKER)) c.scale(-1f, 1f)
        when (it.type) {
            ItemType.IMAGE -> {
                val b = loadImage(it.file)
                if (b != null) c.drawBitmap(b, null, r, bmpPaint) else c.drawRect(r, missing)
            }
            ItemType.STICKER -> c.drawBitmap(StickerArt.bitmap(it.sticker), null, r, bmpPaint)
            ItemType.TEXT -> { val lay = TextArt.layout(it); c.save(); c.clipRect(r); c.translate(r.left, r.top); lay.draw(c); c.restore() }
            ItemType.MATH -> {
                val b = MathArt.bitmap(it.text, it.color)
                if (b != null) c.drawBitmap(b, null, r, bmpPaint) else c.drawRect(r, missing)
            }
            ItemType.NOTE -> {
                val rad = 6f
                c.drawRoundRect(r.left + 2f, r.top + 4f, r.right + 2f, r.bottom + 5f, rad, rad, shadow)
                notePaint.color = it.color
                c.drawRoundRect(r, rad, rad, notePaint)
                val base = if (it.size > 0f) it.size else NoteTemplate.BASE_W     // grows when the note is scaled by a corner
                NoteTemplate.draw(c, r, it.style, tplPaint.apply { strokeWidth = base / 260f }, base)
                if (it.text.isNotEmpty()) {
                    val pad = 14f
                    val width = (it.w - 2 * pad).toInt().coerceAtLeast(10)
                    val layout = StaticLayout.Builder.obtain(it.text, 0, it.text.length, textPaint, width)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL).setTextDirection(android.text.TextDirectionHeuristics.FIRSTSTRONG_RTL)
                        .setLineSpacing(2f, 1f).build()
                    c.save(); c.clipRect(r); c.translate(r.left + pad, r.top + pad + 6f); layout.draw(c); c.restore()
                }
            }
        }
        c.restore()
    }
}
