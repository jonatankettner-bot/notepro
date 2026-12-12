package com.gever.notepro

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Settings (UI round 1, 2026-12-12): categories in a side list, the chosen category's cards beside it
 * (two panes on the tablet; on a narrow screen the categories are a row of chips above the cards).
 */
class SettingsActivity : Activity() {
    private val prefs by lazy { Prefs(this) }
    private val d by lazy { resources.displayMetrics.density }
    private fun dp(v: Int) = (v * d).toInt()
    private lateinit var col: LinearLayout
    private lateinit var detailScroll: ScrollView
    private val catViews = ArrayList<View>()
    private var current = 0

    private class Cat(val title: String, val glyph: Glyph, val build: () -> Unit)
    private val cats by lazy { listOf(
        Cat("כתיבה וכלים", Glyph.EDIT) { writing() },
        Cat("מחוות", Glyph.HAND) { gestures() },
        Cat("מראה", Glyph.TOOLBAR) { looks() },
        Cat("נייר", Glyph.PAPER) { paper() },
        Cat("ביצועים", Glyph.PULSE) { performance() },
        Cat("אודות ועדכונים", Glyph.SETTINGS) { about() },
    ) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = true
        val wide = resources.configuration.screenWidthDp > 800

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL; setBackgroundColor(BG) }
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom); insets
        }

        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(10), dp(20), dp(10)) }
        top.addView(android.widget.ImageButton(this).apply {
            setImageResource(R.drawable.ic_arrow_forward_ios); imageTintList = android.content.res.ColorStateList.valueOf(ICON)
            background = pressable(this@SettingsActivity, 12f); contentDescription = "חזרה"; setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        top.addView(TextView(this).apply { text = "הגדרות"; textSize = 24f; setTextColor(INK); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) })
        root.addView(top)
        root.addView(View(this).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(-1, 1))

        col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(28), dp(8), dp(28), dp(32)) }
        val holder = FrameLayout(this)
        holder.addView(col, FrameLayout.LayoutParams(if (wide) dp(680) else -1, -2, Gravity.START))
        detailScroll = ScrollView(this).apply { addView(holder) }

        if (wide) {
            val panes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(14), dp(12), dp(14)); setBackgroundColor(BG_PANEL) }
            cats.forEachIndexed { i, c -> side.addView(catRow(i, c), LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(2) }) }
            panes.addView(ScrollView(this).apply { addView(side) }, LinearLayout.LayoutParams(dp(280), -1))
            panes.addView(View(this).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(1, -1))
            panes.addView(detailScroll, LinearLayout.LayoutParams(0, -1, 1f))
            root.addView(panes, LinearLayout.LayoutParams(-1, 0, 1f))
        } else {
            val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(12), dp(8), dp(12), dp(8)) }
            cats.forEachIndexed { i, c -> chips.addView(catRow(i, c), LinearLayout.LayoutParams(-2, dp(42)).apply { marginEnd = dp(6) }) }
            root.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) })
            root.addView(detailScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        current = savedInstanceState?.getInt("cat") ?: 0
        show(current)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("cat", current) }

    private fun catRow(i: Int, c: Cat): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), 0, dp(14), 0)
            setOnClickListener { show(i) }
        }
        row.addView(ImageView(this).apply { setImageDrawable(GlyphDrawable(c.glyph, ICON)) }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) })
        row.addView(TextView(this).apply { text = c.title; textSize = 15f; setTextColor(INK) })
        catViews += row
        return row
    }

    private fun show(i: Int) {
        current = i
        catViews.forEachIndexed { k, v ->
            v.background = if (k == i) GradientDrawable().apply { setColor(ACCENT_SOFT); cornerRadius = R_SMALL * d } else pressable(this, R_SMALL)
            ((v as LinearLayout).getChildAt(1) as TextView).apply {
                setTextColor(if (k == i) ACCENT else INK); typeface = if (k == i) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.DEFAULT
            }
        }
        col.removeAllViews()
        col.addView(TextView(this).apply { text = cats[i].title; textSize = 20f; setTextColor(INK); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); setPadding(dp(4), dp(14), dp(4), 0) })
        cats[i].build()
        detailScroll.scrollTo(0, 0)
    }

    // ---- categories ----
    private fun writing() {
        section("עט", listOf(
            Triple("עט רגיש ללחץ", "העובי משתנה לפי עוצמת הלחיצה", prefs::usePressure),
            Triple("חיזוי תנועה", "מקטין את ההשהיה בין העט לקו", prefs::usePrediction),
            Triple("אצבע כותבת", "כבוי: רק העט כותב, האצבע גוללת ומגדילה", prefs::fingerDraws),
        ))
        section("צורות ומחק", listOf(
            Triple("צורות בהחזקת העט", "מציירים קו, עיגול, מלבן, משולש, גל ועוד ועוצרים רגע: הצורה מתיישרת, ואפשר עוד לכוון אותה לפני ההרמה", prefs::snapLines),
            Triple("מרקר ישר בהחזקה", "מעבירים מרקר ועוצרים רגע: הפס מתיישר לקו ישר", prefs::hlStraighten),
            Triple("חזרה אוטומטית מהמחק", "אחרי מחיקה חוזרים לכלי הקודם", prefs::autoDeselectEraser),
        ))
        choice("זיהוי כתב יד", "שפת ההמרה של כתב יד לטקסט", listOf("he" to "עברית", "en" to "אנגלית"),
            { prefs.str("hw.lang", "he") }, { prefs.putStr("hw.lang", it) })
    }

    private fun gestures() {
        choice("הקשה כפולה באצבע", "מה קורה כשמקישים פעמיים על הדף באצבע",
            listOf("lasso" to "לאסו ↔ הכלי הקודם", "undo" to "ביטול", "off" to "כלום"),
            { prefs.doubleTap }, { prefs.doubleTap = it })
        section("הקשות בכמה אצבעות", listOf(
            Triple("הקשה בשתי אצבעות = ביטול", "והקשה בשלוש אצבעות = חזרה", prefs::tapGestures),
        ))
        note("לחיצה ארוכה באצבע על מקום ריק, או הקשה עם כלי הלאסו, פותחת \"הדבקה\" כשיש משהו מועתק.")
    }

    private fun looks() {
        section("עורך", listOf(
            Triple("סרגל כלים קבוע", "הסרגל יושב בפס לבן מעל הדף, כך שהוא אף פעם לא מסתיר כתב", prefs::dockedToolbar),
            Triple("המסך נשאר דולק", "בזמן כתיבה בהערה", prefs::keepScreenOn),
            Triple("פתיחה במקום האחרון", "הערה נפתחת בעמוד ובזום שבהם עזבת אותה", prefs::reopenAtLast),
        ))
    }

    private fun paper() {
        card("נייר ברירת מחדל להערות חדשות").apply {
            addView(TextView(this@SettingsActivity).apply {
                text = paperLabel(); textSize = 15f; setTextColor(ACCENT); setPadding(0, dp(6), 0, dp(4))
                setOnClickListener {
                    val p = runCatching { NoteCanvasView.Paper.valueOf(prefs.defaultPaper) }.getOrDefault(NoteCanvasView.Paper.LINED)
                    val c = if (prefs.defaultPaperColor == -1) Color.WHITE else prefs.defaultPaperColor
                    PaperDialog(this@SettingsActivity, p, c) { np, nc -> prefs.defaultPaper = np.name; prefs.defaultPaperColor = nc; text = paperLabel() }.show()
                }
            })
        }
    }

    private fun performance() {
        section("גלילה", listOf(
            Triple("גלילה מהירה", "כל עמוד נשמר כתמונה מוכנה, כך שהגלילה חלקה גם במחברות כבדות", prefs::pageCache),
        ))
    }

    private fun about() {
        card("NotePro").apply {
            addView(TextView(this@SettingsActivity).apply {
                text = "גרסה " + BuildConfig.VERSION_CODE; textSize = 15f; setTextColor(INK); textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            })
            addView(TextView(this@SettingsActivity).apply {
                text = "בדיקת עדכון"; textSize = 15f; setTextColor(ACCENT); setPadding(0, dp(10), 0, dp(4))
                setOnClickListener {
                    Updater.check { rel ->
                        if (rel == null) Toast.makeText(this@SettingsActivity, "יש לך את הגרסה האחרונה", Toast.LENGTH_SHORT).show()
                        else { text = "מתקין גרסה " + rel.versionCode + "…"; Updater.install(this@SettingsActivity, rel) { msg -> text = msg } }
                    }
                }
            })
        }
    }

    // ---- building blocks ----
    private fun paperLabel(): String {
        val name = when (prefs.defaultPaper) { "BLANK" -> "ריק"; "GRID" -> "משבצות"; "DOTS" -> "נקודות"; else -> "שורות" }
        return "$name · שינוי…"
    }

    private fun card(title: String): LinearLayout {
        col.addView(TextView(this).apply { text = title; textSize = 13f; setTextColor(SUB); setPadding(dp(6), dp(20), dp(6), dp(6)) })
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(CARD); cornerRadius = R_CARD * d; setStroke(1, LINE) }
            setPadding(dp(18), dp(8), dp(18), dp(8))
        }
        col.addView(c)
        return c
    }

    private fun note(text: String) {
        col.addView(TextView(this).apply { this.text = text; textSize = 13f; setTextColor(SUB); setPadding(dp(6), dp(14), dp(6), 0) })
    }

    private fun section(title: String, rows: List<Triple<String, String, kotlin.reflect.KMutableProperty0<Boolean>>>) {
        val c = card(title)
        rows.forEachIndexed { i, (label, sub, prop) ->
            if (i > 0) c.addView(View(this).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(-1, 1))
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, dp(10)) }
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(TextView(this).apply { text = label; textSize = 16f; setTextColor(INK); textAlignment = View.TEXT_ALIGNMENT_VIEW_START })
            texts.addView(TextView(this).apply { text = sub; textSize = 13f; setTextColor(SUB); textAlignment = View.TEXT_ALIGNMENT_VIEW_START })
            row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            val sw = Switch(this).apply { isChecked = prop.get(); accent(); setOnCheckedChangeListener { _, on -> prop.set(on) } }
            row.addView(sw, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(16) })
            row.setOnClickListener { sw.toggle() }   // the whole row toggles, not only the small switch
            c.addView(row)
        }
    }

    /** A row of options, one of which is chosen (segmented chips). */
    private fun choice(title: String, sub: String, options: List<Pair<String, String>>, get: () -> String, set: (String) -> Unit) {
        val c = card(title)
        c.addView(TextView(this).apply { text = sub; textSize = 13f; setTextColor(SUB); setPadding(0, dp(4), 0, dp(10)) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chips = ArrayList<TextView>()
        fun paint() = chips.forEachIndexed { k, t ->
            val on = options[k].first == get()
            t.background = GradientDrawable().apply { setColor(if (on) ACCENT_SOFT else CARD); cornerRadius = R_SMALL * d; setStroke(dp(1), if (on) ACCENT else LINE) }
            t.setTextColor(if (on) ACCENT else INK)
        }
        options.forEach { (key, label) ->
            val t = TextView(this).apply {
                text = label; textSize = 14f; gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0)
                setOnClickListener { set(key); paint() }
            }
            chips += t
            row.addView(t, LinearLayout.LayoutParams(-2, dp(38)).apply { marginEnd = dp(8) })
        }
        paint()
        c.addView(row, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(8) })
    }
}
