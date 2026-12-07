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

/** Sticky-note colours (own pastel set). */
val NOTE_COLORS = intArrayOf(0xFFFFE97A.toInt(), 0xFFFFC9D6.toInt(), 0xFFBFE6FF.toInt(), 0xFFC9F0C2.toInt(),
    0xFFFFD8A8.toInt(), 0xFFE0D4FF.toInt(), 0xFFF1F3F6.toInt())

/** Label sticker colours (strong, readable with white text). */
val LABEL_COLORS = intArrayOf(0xFFE53935.toInt(), 0xFFF57C00.toInt(), 0xFF2E7D32.toInt(), 0xFF1E63D6.toInt(),
    0xFF7B3FC4.toInt(), 0xFFD81B60.toInt(), 0xFF00897B.toInt(), 0xFF455A64.toInt())

private fun labels(vararg t: String) = t.mapIndexed { i, x -> "label:${i % LABEL_COLORS.size}:$x" }

/**
 * Built-in stickers grouped by topic. A plain string is an emoji; "label:<colour>:<text>" is a coloured Hebrew
 * label; "num:<colour>:<n>" a numbered circle (lessons round 5: study stickers in Hebrew).
 */
val STICKERS: List<Pair<String, List<String>>> = listOf(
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

    fun copy(newId: String = id) = PageItem(newId, type, cx, cy, w, h, rot, file, sticker, text, color).also {
        it.group = group; it.locked = locked; it.flip = flip; it.style = style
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
        .apply { if (group != 0L) put("g", group); if (locked) put("lock", true); if (flip) put("flip", true); if (type == ItemType.TEXT) put("style", style) }

    companion object {
        fun fromJson(o: JSONObject): PageItem? = runCatching {
            PageItem(o.getString("id"), ItemType.valueOf(o.getString("type")), o.getDouble("cx").toFloat(), o.getDouble("cy").toFloat(),
                o.getDouble("w").toFloat(), o.getDouble("h").toFloat(), o.optDouble("rot", 0.0).toFloat(), o.optString("file"),
                o.optString("sticker"), o.optString("text"), o.optInt("color", NOTE_COLORS[0])).apply {
                group = o.optLong("g", 0L); locked = o.optBoolean("lock", false); flip = o.optBoolean("flip", false); style = o.optInt("style", 3)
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

    fun bitmap(e: String): Bitmap = cache.getOrPut(e) {
        when {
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
        return if (e.startsWith("label:")) floatArrayOf(64f * b.width / b.height, 64f) else floatArrayOf(110f, 110f)
    }
}

/** Text boxes: one StaticLayout per (text, style, colour, width), cached. Mixed Hebrew / English is laid out right. */
object TextArt {
    private val cache = object : LinkedHashMap<String, StaticLayout>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, StaticLayout>?) = size > 64
    }
    fun layout(text: String, style: Int, color: Int, width: Float): StaticLayout = cache.getOrPut("$style|$color|${width.toInt()}|$text") {
        val st = TEXT_STYLES[style.coerceIn(0, TEXT_STYLES.size - 1)]
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = st.second; this.color = color; typeface = if (st.third) Typeface.DEFAULT_BOLD else Typeface.DEFAULT }
        val t = text.ifEmpty { " " }
        StaticLayout.Builder.obtain(t, 0, t.length, tp, width.toInt().coerceAtLeast(10))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setTextDirection(android.text.TextDirectionHeuristics.FIRSTSTRONG_RTL)
            .setLineSpacing(0f, 1.15f).build()
    }
    /** Height the box needs for its text. */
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
    private val fold = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x14000000 }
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
            ItemType.TEXT -> { val lay = TextArt.layout(it.text, it.style, it.color, it.w); c.save(); c.clipRect(r); c.translate(r.left, r.top); lay.draw(c); c.restore() }
            ItemType.MATH -> {
                val b = MathArt.bitmap(it.text, it.color)
                if (b != null) c.drawBitmap(b, null, r, bmpPaint) else c.drawRect(r, missing)
            }
            ItemType.NOTE -> {
                val rad = 6f
                c.drawRoundRect(r.left + 2f, r.top + 4f, r.right + 2f, r.bottom + 5f, rad, rad, shadow)
                notePaint.color = it.color
                c.drawRoundRect(r, rad, rad, notePaint)
                c.drawRect(r.left, r.top, r.right, r.top + 10f, fold)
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
