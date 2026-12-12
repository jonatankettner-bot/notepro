package com.gever.notepro

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.gever.notepro.NoteCanvasView.EraserMode
import com.gever.notepro.NoteCanvasView.Tool
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val EXTRA_NOTE = "note_id"
private const val REQ_GALLERY = 41
private const val REQ_CAMERA = 42
private const val REQ_PDF = 43
/** Set by the library's "ייבוא PDF": the new note imports this PDF (intent data) when it opens. */
const val EXTRA_IMPORT_PDF = "import_pdf"

/** "הערה · 27 בנוב׳ 2026" */
fun defaultTitle(): String = "הערה · " + SimpleDateFormat("d בMMM yyyy", Locale.forLanguageTag("he")).format(Date())

/** Eraser size scale: step 1..ERASER_STEPS, radius = 2 dp per step. */
private const val ERASER_STEPS = 30
private val DOT_RADII = floatArrayOf(3f, 5f, 8f)         // how the 3 width presets look

/**
 * Note editor, Notability-style layout with our own look:
 * - a floating two-row toolbar at the top centre (tools; options of the selected tool),
 * - back + title floating in the top start corner,
 * - a narrow action rail on the left edge (undo, redo, paper, more),
 * - a page counter at the bottom.
 */
class MainActivity : Activity() {
    private lateinit var canvas: NoteCanvasView
    private lateinit var diag: TextView
    private lateinit var updateChip: TextView
    private lateinit var pageChip: TextView
    private lateinit var pill: LinearLayout
    private lateinit var undoBtn: ImageButton
    private lateinit var redoBtn: ImageButton
    private val d by lazy { resources.displayMetrics.density }
    private val ui = Handler(Looper.getMainLooper())

    private val toolBtns = mutableMapOf<Tool, ToolButton>()
    private var prevTool = Tool.PEN
    private var autoDeselectEraser = true
    private var showDiag = false
    private var pending: Updater.Release? = null

    private val store by lazy { NoteStore(this) }
    private lateinit var meta: NoteMeta
    private lateinit var titleView: TextView
    private var metaDirty = false
    private lateinit var pagesPanel: PagesPanel
    private lateinit var dockBar: View
    private lateinit var railView: View
    private lateinit var titleBox: View
    private var statusTop = 0

    /** The pages panel docks at the screen's edge and the page moves aside instead of hiding under it. */
    private fun togglePages() {
        val v = pagesPanel.view
        val open = v.visibility != View.VISIBLE
        if (open) pagesPanel.refresh()
        v.visibility = if (open) View.VISIBLE else View.GONE
        (canvas.layoutParams as? FrameLayout.LayoutParams)?.let { it.rightMargin = if (open) dp(PAGES_W) else 0; canvas.requestLayout() }
        (pageChip.layoutParams as? FrameLayout.LayoutParams)?.let { it.rightMargin = dp(16) + if (open) dp(PAGES_W) else 0; pageChip.requestLayout() }
    }
    private val PAGES_W = 236


    private fun dp(v: Float) = (v * d).toInt()
    private fun dp(v: Int) = (v * d).toInt()
    private fun rounded(c: Int, r: Float) = GradientDrawable().apply { setColor(c); cornerRadius = r * d }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); Fonts.init(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        meta = intent.getStringExtra(EXTRA_NOTE)?.let { store.note(it) }
            ?: store.create(defaultTitle(), null)

        canvas = NoteCanvasView(this).apply { sideInset = 76 * d }
        loadToolPrefs()
        val root = FrameLayout(this); rootFrame = root
        root.addView(canvas, FrameLayout.LayoutParams(-1, -1))
        dockBar = FrameLayout(this).apply {
            // No elevation: it would lift the strip above the (flat) pill and title drawn after it.
            setBackgroundColor(CARD); visibility = View.GONE
            addView(View(this@MainActivity).apply { setBackgroundColor(LINE) }, FrameLayout.LayoutParams(-1, 1, Gravity.BOTTOM))
        }
        root.addView(dockBar, FrameLayout.LayoutParams(-1, dp(74), Gravity.TOP))

        // Overlays live in their own layer so they can be pushed below the status bar.
        val overlay = FrameLayout(this)
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))

        titleBox = titleCluster()
        overlay.addView(titleBox, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.RIGHT).apply {
            setMargins(dp(12), dp(10), dp(12), 0) })
        updateChip = TextView(this).apply {
            textSize = 13f; setTextColor(Color.WHITE); background = rounded(ACCENT, 16f); elevation = 4 * d
            setPadding(dp(12), dp(6), dp(12), dp(6)); visibility = View.GONE
            setOnClickListener { installUpdate() }
        }
        overlay.addView(updateChip, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.RIGHT).apply {
            setMargins(0, dp(62), dp(16), 0) })
        pill = toolPill()
        overlay.addView(pill, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(10) })
        // When the toolbar changes height (row 2 shown / hidden), move the page start and the docked strip with it.
        pill.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) pill.post { applyDock(docked) }
        }
        overlay.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> avoidTitle() }
        railView = rail()
        overlay.addView(railView, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.LEFT).apply {
            setMargins(dp(12), dp(10), 0, 0) })
        pagesPanel = PagesPanel(this, canvas) { togglePages() }
        overlay.addView(pagesPanel.view, FrameLayout.LayoutParams(dp(PAGES_W), -1, Gravity.RIGHT).apply { topMargin = dp(64) })
        pagesPanel.view.visibility = View.GONE

        pageChip = TextView(this).apply {
            textSize = 13f; setTextColor(SUB); background = rounded(0xE6FFFFFF.toInt(), 14f)
            setPadding(dp(12), dp(5), dp(12), dp(5)); elevation = 2 * d
        }
        overlay.addView(pageChip, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.RIGHT).apply { setMargins(dp(16), 0, dp(16), dp(16)) })

        diag = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 12f; background = rounded(0xE6101A2E.toInt(), 10f)
            setPadding(dp(12), dp(8), dp(12), dp(8)); visibility = View.GONE
        }
        overlay.addView(diag, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.LEFT).apply { setMargins(dp(12), dp(12), dp(12), dp(12)) })
        setContentView(root)

        // Selection menu (owner, 2026-12-08: a column beside the selection like Notability's, with "עוד" flyout).
        val side = SideMenu(this, root) { barBottom().toInt() }
        fun orderRows() = listOf(
            SideRow(Glyph.FRONT, "הבאה לחזית") { canvas.orderTargets(NoteCanvasView.Order.FRONT) },
            SideRow(Glyph.BACK, "שליחה לרקע") { canvas.orderTargets(NoteCanvasView.Order.BACK) },
            SideRow(Glyph.FORWARD, "שכבה אחת קדימה") { canvas.orderTargets(NoteCanvasView.Order.FORWARD) },
            SideRow(Glyph.BACKWARD, "שכבה אחת אחורה") { canvas.orderTargets(NoteCanvasView.Order.BACKWARD) },
        )
        // "עוד": the same list for a lasso selection and for every kind of item (owner, 2026-12-08).
        fun moreRows() = listOf(
            SideRow(Glyph.STICKER, "שמירה כמדבקה") { saveSelectionAsSticker() },
            SideRow(Glyph.MIRROR_H, "עותק במראה ↔") { canvas.mirrorSelection(true) },
            SideRow(Glyph.MIRROR_V, "עותק במראה ↕") { canvas.mirrorSelection(false) },
        ) + orderRows()
        fun commonRows(): List<SideRow> = listOf(
            SideRow(Glyph.COPY, "העתקה") { if (canvas.copySelection()) Toast.makeText(this, "הועתק. לחיצה ארוכה באצבע על הדף ← הדבקה", Toast.LENGTH_SHORT).show() },
            SideRow(Glyph.CUT, "גזירה") { canvas.cutSelection() },
            SideRow(Glyph.DUPLICATE, "שכפול") { if (canvas.hasSelection) canvas.duplicateSelection() else canvas.duplicateSelectedItem() },
            if (canvas.targetLocked) SideRow(Glyph.UNLOCK, "שחרור נעילה") { canvas.setTargetLocked(false) }
            else SideRow(Glyph.LOCK, "נעילה") { canvas.setTargetLocked(true) },
            SideRow(Glyph.DESELECT, "ביטול בחירה") { canvas.deselectAll() },
            SideRow(Glyph.DELETE, "מחיקה", danger = true) { if (canvas.hasSelection) canvas.deleteSelection() else canvas.deleteSelectedItem() },
        )
        canvas.onLockedTouch = { Toast.makeText(this, "הבחירה נעולה. \"שחרור נעילה\" בתפריט מאפשר להזיז אותה.", Toast.LENGTH_SHORT).show() }
        canvas.onSelectionChanged = { r ->
            if (r == null) { if (canvas.selItem == null) side.hide() }
            else {
                val rows = ArrayList<SideRow>()
                rows += SideRow(Glyph.STYLE, "סגנון") { showRecolor(it) }
                rows += commonRows()
                if (canvas.selectionCount > 1) rows.add(4,
                    if (canvas.selectionGrouped) SideRow(Glyph.UNGROUP, "פירוק קבוצה") { canvas.groupSelection(false) }
                    else SideRow(Glyph.GROUP, "קבוצה") { canvas.groupSelection(true) })
                rows += SideRow(null, "עוד", sub = moreRows() + SideRow(Glyph.TEXT, "המרת כתב יד לטקסט…") { convertSelectionToText() })
                side.show(r, rows)
            }
        }

        // The same menu for one selected picture / sticker / sticky note / text box / formula.
        canvas.onItemSelected = { item, r ->
            if (item == null || r == null) { if (!canvas.hasSelection) side.hide() }
            else {
                val rows = ArrayList<SideRow>()
                when (item.type) {
                    ItemType.NOTE -> {
                        rows += SideRow(Glyph.STYLE, "צבע ותבנית") { notePanel(it, item) }
                        if (item.text.isNotEmpty()) rows += SideRow(Glyph.EDIT, "עריכת טקסט") { editNote(item) }   // old notes with typed text
                    }
                    ItemType.TEXT -> {
                        rows += SideRow(Glyph.STYLE, "סגנון") { textStylePopover(it) }
                        rows += SideRow(Glyph.EDIT, "עריכה") { editText(item, isNew = false) }
                    }
                    ItemType.MATH -> rows += SideRow(Glyph.EDIT, "עריכה") { mathDialog(item) }
                    else -> Unit
                }
                rows += commonRows()
                rows += SideRow(null, "עוד", sub = moreRows())
                side.show(r, rows)
            }
        }

        // A finger resting on the page: paste what was copied, there.
        canvas.onLongPressAt = { x, y -> pasteMenuAt(x, y) }
        canvas.onEmptyLassoTap = { x, y -> pasteMenuAt(x, y) }

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout())
            overlay.setPadding(bars.left, bars.top, bars.right, 0)
            statusTop = bars.top
            applyDock(Prefs(this).dockedToolbar)
            insets
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.navigationBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            isAppearanceLightStatusBars = true
        }

        runCatching { canvas.paper = NoteCanvasView.Paper.valueOf(meta.paper) }
        if (meta.paperColor != -1) canvas.paperColor = meta.paperColor
        canvas.load(store.loadStrokes(meta.id))
        canvas.restoreShapes(store.loadShapes(meta.id))
        canvas.mediaDir = store.mediaDir(meta.id)
        canvas.restoreItems(store.loadItems(meta.id))
        canvas.restorePdf(store.loadPdf(meta.id))
        canvas.restorePages(meta.pages, meta.bookmarks)
        if (Prefs(this).reopenAtLast && !intent.hasExtra(EXTRA_IMPORT_PDF)) canvas.restoreViewState(prefs.str("view." + meta.id, ""))
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_IMPORT_PDF, false)) intent.data?.let { importPdf(it) }
        meta.opened = System.currentTimeMillis(); store.saveMeta(meta)

        canvas.onHistoryChanged = { refreshHistory(); scheduleAutosave() }
        canvas.connectorStyle = { connectorStyle() }
        StickerArt.assets = assets
        pageChip.text = "עמוד 1 מתוך ${canvas.pages}"
        // Posted: this can fire during a layout pass, where a text change would not re-measure the chip.
        canvas.onPageChanged = { cur, total ->
            pageChip.post {
                pageChip.text = "עמוד $cur מתוך $total"
                if (pagesPanel.view.visibility == View.VISIBLE) pagesPanel.refresh()
            }
        }
        pageChip.setOnClickListener { togglePages() }
        canvas.onEraseEnded = { fromTool -> if (fromTool && autoDeselectEraser && canvas.tool == Tool.ERASER) selectTool(prevTool) }
        applyColor()
        refresh()
        ui.post(object : Runnable { override fun run() { renderDiag(); ui.postDelayed(this, 150) } })
    }

    override fun onResume() {
        super.onResume()
        applyPrefs()
        checkForUpdate(manual = false)
    }

    /** Applies the saved settings (called on resume and after a toggle in the ⋮ menu). */
    private fun applyPrefs() {
        val p = Prefs(this)
        canvas.usePressure = p.usePressure; canvas.usePrediction = p.usePrediction; canvas.fingerDraws = p.fingerDraws
        canvas.snapLines = p.snapLines; canvas.tapGestures = p.tapGestures; applyDoubleTap(); autoDeselectEraser = p.autoDeselectEraser
        canvas.pageCacheOn = p.pageCache; canvas.hlStraighten = p.hlStraighten
        applyEraser()
        if (p.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyDock(p.dockedToolbar)
    }

    /**
     * Floating (default): the pill floats over the desk. Docked: a solid strip across the top holds the
     * pill and title, and the page always starts below it, so the toolbar never covers writing.
     */
    private fun applyDock(docked: Boolean) {
        this.docked = docked
        // The toolbar is one or two rows tall; use its real height once it has been laid out.
        val pillH = if (pill.height > 0) pill.height else dp(if (collapsed) 54 else 112)
        val below = dp(10) + pillH + dp(10)          // overlay coordinates (the overlay starts under the status bar)
        dockBar.visibility = if (docked) View.VISIBLE else View.GONE
        dockBar.layoutParams.height = statusTop + below
        pill.elevation = if (docked) 0f else ELEV_FLOAT * d
        pill.background = if (docked) rounded(0xFFF4F6F9.toInt(), 22f) else card()
        (updateChip.layoutParams as FrameLayout.LayoutParams).topMargin = if (docked) below + dp(8) else dp(62)
        (railView.layoutParams as FrameLayout.LayoutParams).topMargin = if (docked) below + dp(10) else dp(10)
        (pagesPanel.view.layoutParams as FrameLayout.LayoutParams).topMargin = if (docked) below + dp(6) else dp(64)
        updateChip.requestLayout(); dockBar.requestLayout(); railView.requestLayout(); pagesPanel.view.requestLayout()
        canvas.topInset = (statusTop + below + if (docked) dp(14) else dp(2)).toFloat()
    }

    private var docked = false

    /** On a narrow (portrait) screen the centred toolbar can run into the title; slide it left, not past the rail. */
    private fun avoidTitle() {
        if (pill.width == 0 || titleBox.width == 0) return
        val overlap = pill.right + dp(8) - titleBox.left
        val room = (pill.left - (railView.right + dp(8))).coerceAtLeast(0)
        val tx = if (overlap > 0) -minOf(overlap, room).toFloat() else 0f
        if (pill.translationX != tx) pill.translationX = tx
    }

    override fun onPause() {
        super.onPause(); ui.removeCallbacks(autosave); save()
        if (::meta.isInitialized && canvas.width > 0) prefs.putStr("view." + meta.id, canvas.viewState())
    }

    override fun onDestroy() { super.onDestroy(); canvas.releasePdf() }

    // Autosave a few seconds after the last change, so a crash or a forced close (e.g. installing an
    // update while a note is open) loses at most a few seconds of writing, not the whole session.
    private val autosave = Runnable { if (!isFinishing) save() }
    private fun scheduleAutosave() { ui.removeCallbacks(autosave); ui.postDelayed(autosave, 3000) }

    /** Writes ink, metadata and the library thumbnail if anything changed. */
    private fun save() {
        if (!canvas.dirty && !metaDirty) return
        meta.modified = System.currentTimeMillis()
        meta.paper = canvas.paper.name; meta.paperColor = canvas.paperColor
        meta.pages = canvas.pages; meta.bookmarks = canvas.bookmarks.toList()
        if (canvas.dirty) {
            store.saveStrokes(meta.id, canvas.strokesSnapshot()); store.saveShapes(meta.id, canvas.shapesJson())
            store.saveItems(meta.id, canvas.itemsJson()); store.savePdf(meta.id, canvas.pdfJson())
        }
        store.saveMeta(meta)
        store.saveThumbnail(meta.id, canvas.renderThumbnail(360))
        canvas.markSaved(); metaDirty = false
    }

    private fun renameDialog() {
        val input = android.widget.EditText(this).apply { setText(meta.title); setSelection(text.length); textDirection = View.TEXT_DIRECTION_RTL }
        android.app.AlertDialog.Builder(this).setTitle("שם ההערה").setView(input)
            .setPositiveButton("שמירה") { _, _ ->
                val t = input.text.toString().trim()
                if (t.isNotEmpty()) { meta.title = t; titleView.text = t; metaDirty = true; scheduleAutosave() }
            }
            .setNegativeButton("ביטול", null).show()
    }

    // ================= shared widgets =================
    private fun icon(res: Int, desc: String, size: Int = 44, onClick: () -> Unit) = ImageButton(this).apply {
        setImageResource(res); contentDescription = desc
        imageTintList = ColorStateList.valueOf(ICON)
        background = rounded(Color.TRANSPARENT, 12f)
        scaleType = android.widget.ImageView.ScaleType.CENTER
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    private fun card() = rounded(CARD, R_BAR).apply { setStroke(1, LINE) }

    /** Lowest y (in the window) that a floating menu may use without covering the toolbar. */
    private fun barBottom(): Float {
        val loc = IntArray(2); pill.getLocationInWindow(loc)
        return (loc[1] + pill.height + dp(8)).toFloat()
    }

    private fun vDivider() = View(this).apply {
        setBackgroundColor(LINE)
        layoutParams = LinearLayout.LayoutParams(1, dp(30)).apply { marginStart = dp(6); marginEnd = dp(6) }
    }

    // ================= title (top start corner) =================
    private fun titleCluster(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        row.addView(icon(R.drawable.ic_arrow_forward_ios, "ספרייה") { finish() })
        titleView = TextView(this).apply {
            text = meta.title; textSize = 15f; setTextColor(SUB)
            typeface = Fonts.medium
            maxWidth = dp(170); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(2), dp(8), dp(6), dp(8))
            setOnClickListener { renameDialog() }
        }
        row.addView(titleView)
        return row
    }

    // ================= floating toolbar (two rows) =================
    // Row 1: the tools. Row 2: the selected tool's options (colours | widths | pen style).
    // The chevron at the end of row 1 hides / shows row 2.
    private fun toolIcon(t: Tool?): ToolIcon? = when (t) {
        Tool.PEN -> ToolIcon.PEN; Tool.FOUNTAIN -> ToolIcon.FOUNTAIN; Tool.PENCIL -> ToolIcon.PENCIL
        Tool.HIGHLIGHTER -> ToolIcon.HIGHLIGHTER; Tool.ERASER -> ToolIcon.ERASER; else -> null
    }

    private enum class Btn(val res: Int, val label: String, val tool: Tool?) {
        PEN(R.drawable.ic_edit, "עט", Tool.PEN),
        FOUNTAIN(R.drawable.ic_pen_fountain, "עט נובע", Tool.FOUNTAIN),
        PENCIL(R.drawable.ic_pencil, "עיפרון", Tool.PENCIL),
        HIGHLIGHTER(R.drawable.ic_ink_highlighter, "מרקר", Tool.HIGHLIGHTER),
        ERASER(R.drawable.ic_ink_eraser, "מחק", Tool.ERASER),
        LASSO(R.drawable.ic_lasso, "בחירה", Tool.LASSO),
        INSERT(R.drawable.ic_add_circle, "הוספה", null),
        SHAPES(R.drawable.ic_shapes, "צורות", null),
        STICKY(R.drawable.ic_sticky, "פתק", null),
        TEXT(R.drawable.ic_text, "טקסט", null),
    }

    private val prefs by lazy { Prefs(this) }
    private val penInk = InkSettings("pen", intArrayOf(PALETTE[0], PALETTE[3], PALETTE[8]), intArrayOf(4, 6, 8), PEN_WIDTHS)
    private val fountainInk = InkSettings("fountain", intArrayOf(PALETTE[0], 0xFF1E3A8A.toInt(), 0xFF9F1239.toInt()), intArrayOf(6, 8, 10), PEN_WIDTHS)
    private val pencilInk = InkSettings("pencil", intArrayOf(0xFF4B5563.toInt(), PALETTE[0], PALETTE[3]), intArrayOf(3, 5, 7), PEN_WIDTHS)
    private val hlInk = InkSettings("hl", intArrayOf(HL_PALETTE[0], HL_PALETTE[10], HL_PALETTE[4]), intArrayOf(4, 7, 9), HL_WIDTHS)
    private fun inkFor(t: Tool) = when (t) {
        Tool.PEN -> penInk; Tool.FOUNTAIN -> fountainInk; Tool.PENCIL -> pencilInk; Tool.HIGHLIGHTER -> hlInk; else -> null
    }

    private lateinit var optionsRow: LinearLayout
    private lateinit var optionsDivider: View
    private lateinit var collapseBtn: ImageButton
    private var collapsed = false
    private val slotViews = mutableListOf<View>()
    private var styleBtnPreview: StylePreview? = null

    /** Restores the toolbar's saved state: per-tool colours and widths, pen style, last tool, collapsed row. */
    private fun loadToolPrefs() {
        for (ink in listOf(penInk, fountainInk, pencilInk, hlInk)) ink.load(prefs)
        canvas.penType = runCatching { PenType.valueOf(prefs.str("pen.type", "PRESSURE")) }.getOrDefault(PenType.PRESSURE)
        canvas.penEffect = runCatching { PenEffect.valueOf(prefs.str("pen.effect", "NONE")) }.getOrDefault(PenEffect.NONE)
        canvas.stabilization = prefs.int("pen.stab", 0).coerceIn(0, 10)
        canvas.pressAmount = prefs.int("pen.press", -1).coerceIn(-1, 10)
        canvas.fountainAngle = prefs.int("fountain.angle", Families.FOUNTAIN_DEFAULT_ANGLE).coerceIn(-60, 60)
        canvas.hlTip = runCatching { HlTip.valueOf(prefs.str("hl.tip", "SLANTED")) }.getOrDefault(HlTip.SLANTED)
        canvas.hlAngle = prefs.int("hl.angle", Families.HL_DEFAULT_ANGLE).coerceIn(-60, 60)
        canvas.hlStab = prefs.int("hl.stab", 0).coerceIn(0, 10)
        canvas.tool = runCatching { Tool.valueOf(prefs.str("tool", "PEN")) }.getOrDefault(Tool.PEN)
        prefs.str("lasso.kinds", "").takeIf { it.isNotEmpty() }?.let { s ->
            canvas.lassoKinds.clear()
            for (n in s.split(',')) runCatching { canvas.lassoKinds.add(NoteCanvasView.SelKind.valueOf(n)) }
        }
        collapsed = prefs.toolbarCollapsed
    }

    private fun toolPill(): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = card(); elevation = ELEV_FLOAT * d
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        val tools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        for (b in Btn.values()) {
            if (b == Btn.TEXT || b == Btn.LASSO || b == Btn.INSERT) tools.addView(vDivider())   // groups: ink | select | insert | text
            val v = ToolButton().apply {
                setImageResource(b.res); contentDescription = b.label
                scaleType = android.widget.ImageView.ScaleType.CENTER
                background = pressable(this@MainActivity, 12f)
                imageTintList = ColorStateList.valueOf(ICON)
                setOnClickListener { onToolButton(b, this) }
            }
            b.tool?.let { toolBtns[it] = v }
            if (b == Btn.SHAPES) shapesBtn = v
            tools.addView(v, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginStart = dp(1); marginEnd = dp(1) })
        }
        collapseBtn = icon(R.drawable.ic_expand_less, "הסתרת אפשרויות", size = 40) {
            collapsed = !collapsed; prefs.toolbarCollapsed = collapsed; refresh()
        }
        tools.addView(collapseBtn)
        // Explicit wrap_content: with the default match_parent a narrow options row squeezed the tool row.
        box.addView(tools, LinearLayout.LayoutParams(-2, -2))
        optionsDivider = View(this).apply { setBackgroundColor(LINE) }
        box.addView(optionsDivider, LinearLayout.LayoutParams(-1, 1).apply { topMargin = dp(2) })
        optionsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        box.addView(optionsRow, LinearLayout.LayoutParams(-2, dp(54)))
        return box
    }

    private fun onToolButton(b: Btn, v: View) {
        val t = b.tool
        if (t == null) {
            when (b) {
                Btn.INSERT -> insertMenu(v)
                Btn.SHAPES -> shapesPopover(v)
                Btn.STICKY -> notePanel(v, null)
                Btn.TEXT -> addTextBox()
                else -> Toast.makeText(this, "${b.label}: הכלי הזה עוד לא מוכן, הוא יגיע באחד השלבים הבאים", Toast.LENGTH_SHORT).show()
            }
            return
        }
        if (t == canvas.tool) { collapsed = !collapsed; prefs.toolbarCollapsed = collapsed; refresh(); return }   // 2nd tap toggles the options row
        selectTool(t)
    }

    private lateinit var rootFrame: FrameLayout

    /** "הדבקה" at a screen point, when something was copied. */
    private fun pasteMenuAt(x: Float, y: Float) {
        if (!canvas.canPaste) return
        val root = rootFrame
        val a = View(this)
        root.addView(a, FrameLayout.LayoutParams(1, 1, Gravity.TOP or Gravity.LEFT).apply { leftMargin = x.toInt(); topMargin = y.toInt() })
        a.post {
            showMenu(a, listOf(MenuItem("הדבקה", glyph = Glyph.PASTE) { canvas.paste(x, y) }), minWidthDp = 140)
            a.postDelayed({ root.removeView(a) }, 400)
        }
    }

    /** Finger double tap (owner, 2026-12-12): lasso <-> the tool used before it. */
    private var beforeLasso = Tool.PEN
    private fun applyDoubleTap() {
        canvas.onFingerDoubleTap = when (Prefs(this).doubleTap) {
            "lasso" -> ({
                if (canvas.tool == Tool.LASSO) selectTool(beforeLasso)
                else { beforeLasso = canvas.tool; selectTool(Tool.LASSO) }
            })
            "undo" -> ({ canvas.undo() })
            else -> null
        }
    }

    private fun selectTool(t: Tool) {
        if (t == Tool.LASSO && canvas.tool != Tool.LASSO) beforeLasso = canvas.tool
        if (t == Tool.ERASER && canvas.tool != Tool.ERASER) prevTool = canvas.tool
        if (t != Tool.LASSO) canvas.clearSelection()
        canvas.tool = t
        if (inkFor(t) != null) prefs.putStr("tool", t.name)
        applyColor(); refresh()
    }

    private fun applyColor() {
        inkFor(canvas.tool)?.takeIf { it !== hlInk }?.let { canvas.penColor = it.color; canvas.penSize = it.size }
        canvas.hlColor = (HL_ALPHA shl 24) or (hlInk.color and 0xFFFFFF)
        canvas.hlSize = hlInk.size
    }

    private var shapesBtn: android.widget.ImageView? = null

    private fun refresh() {
        shapesBtn?.let { sb ->
            val on = canvas.lineTool != null
            sb.background = pressable(this, 10f, if (on) ACCENT_SOFT else Color.TRANSPARENT)
            sb.imageTintList = ColorStateList.valueOf(if (on) ACCENT else ICON)
        }
        for ((t, b) in toolBtns) {
            val on = t == canvas.tool
            b.background = pressable(this, 10f, if (on) ACCENT_SOFT else Color.TRANSPARENT)
            val ti = toolIcon(t)
            if (ti != null) { b.imageTintList = null; b.setImageDrawable(ToolIconDrawable(ti, if (on) ACCENT else ICON, dp(26))) }
            else b.imageTintList = ColorStateList.valueOf(if (on) ACCENT else ICON)
            b.mark = inkFor(t)?.color ?: 0
            b.invalidate()
        }
        val vis = if (collapsed) View.GONE else View.VISIBLE
        optionsRow.visibility = vis; optionsDivider.visibility = vis
        collapseBtn.setImageResource(if (collapsed) R.drawable.ic_expand_more else R.drawable.ic_expand_less)
        collapseBtn.contentDescription = if (collapsed) "הצגת אפשרויות" else "הסתרת אפשרויות"
        if (!collapsed) buildOptions()
        refreshHistory()
    }

    private fun dotRadius(ink: InkSettings, step: Int) = 2f + 7.5f * (step - 1) / (ink.steps - 1f)

    private fun buildOptions() {
        optionsRow.removeAllViews(); slotViews.clear(); styleBtnPreview = null
        when (canvas.tool) {
            Tool.LASSO -> {
                optionsRow.addView(chip("חופשי", canvas.lassoMode == NoteCanvasView.LassoMode.FREEFORM) { canvas.lassoMode = NoteCanvasView.LassoMode.FREEFORM; refresh() })
                optionsRow.addView(chip("מלבן", canvas.lassoMode == NoteCanvasView.LassoMode.RECT) { canvas.lassoMode = NoteCanvasView.LassoMode.RECT; refresh() })
                optionsRow.addView(vDivider())
                val all = canvas.lassoKinds.size == NoteCanvasView.SelKind.values().size
                lateinit var filterChip: View
                filterChip = chip(if (all) "בוחר הכול ▾" else "בוחר ${canvas.lassoKinds.size} סוגים ▾", !all) { lassoFilter(filterChip) }
                optionsRow.addView(filterChip)
            }
            Tool.ERASER -> {
                // 3 size slots like the pen's widths (owner, 2026-12-07): tap = use, tap the selected one = size
                // scale; the new size stays in that slot.
                val sizes = eraserSizes()
                for (k in 0..2) {
                    val dot = WidthDot(this, eraserDot(sizes[k]), k == eraserSel(), 0xFF9AA3AF.toInt())
                    dot.contentDescription = "גודל מחק ${sizes[k]}"
                    dot.setOnClickListener {
                        if (k == eraserSel()) showWidthPopover(dot, ERASER_STEPS, sizes[k], "גודל מחק") { v ->
                            sizes[k] = v; prefs.putStr("eraser.sizes", sizes.joinToString(",")); applyEraser()
                            dot.dotRadiusDp = eraserDot(v); dot.invalidate()
                        } else { prefs.putInt("eraser.sel", k); applyEraser(); refresh() }
                    }
                    optionsRow.addView(dot, LinearLayout.LayoutParams(dp(42), dp(48)))
                }
                optionsRow.addView(vDivider())
                optionsRow.addView(chip("מחיקת קו שלם", canvas.eraserMode == EraserMode.WHOLE) { canvas.eraserMode = EraserMode.WHOLE; refresh() })
                optionsRow.addView(chip("מחיקה חלקית", canvas.eraserMode == EraserMode.PARTIAL) { canvas.eraserMode = EraserMode.PARTIAL; refresh() })
            }
            else -> {
                val ink = inkFor(canvas.tool) ?: return
                // Colour slots: tap = use, tap the selected one = colour popover, long-press = change / remove.
                ink.slots.forEachIndexed { i, c ->
                    val sel = i == ink.slot
                    val sw = SwatchView(this, c, sel)
                    sw.setOnClickListener { if (sel) openColors(ink, sw) else { ink.slot = i; ink.save(prefs); applyColor(); refresh() } }
                    sw.setOnLongClickListener { slotMenu(ink, i, sw); true }
                    slotViews += sw
                    optionsRow.addView(sw, LinearLayout.LayoutParams(dp(42), dp(48)))
                }
                if (ink.slots.size < MAX_SLOTS) {
                    val add = ImageButton(this).apply {
                        setImageResource(R.drawable.ic_add); imageTintList = ColorStateList.valueOf(ICON)
                        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFE9ECF1.toInt()) }
                        contentDescription = "הוספת צבע"
                    }
                    add.setOnClickListener {
                        ink.slots.add(ink.color); ink.slot = ink.slots.lastIndex; ink.save(prefs); applyColor(); refresh()
                        optionsRow.post { slotViews.getOrNull(ink.slot)?.let { openColors(ink, it) } }
                    }
                    optionsRow.addView(add, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginStart = dp(6); marginEnd = dp(6) })
                }
                optionsRow.addView(vDivider())
                // Width presets: tap = use, tap the selected one = width slider.
                for (k in 0..2) {
                    val dot = WidthDot(this, dotRadius(ink, ink.widths[k]), k == ink.widthIdx, ink.color)
                    dot.contentDescription = "עובי ${ink.widths[k]}"
                    dot.setOnClickListener {
                        if (k == ink.widthIdx) showWidthPopover(dot, ink.steps, ink.widths[k]) { v ->
                            ink.widths[k] = v; ink.save(prefs); applyColor()
                            dot.dotRadiusDp = dotRadius(ink, v); dot.invalidate()
                        } else { ink.widthIdx = k; ink.save(prefs); applyColor(); refresh() }
                    }
                    optionsRow.addView(dot, LinearLayout.LayoutParams(dp(42), dp(48)))
                }
                if (canvas.tool == Tool.PEN) { optionsRow.addView(vDivider()); optionsRow.addView(styleButton()) }
                if (canvas.tool == Tool.HIGHLIGHTER) { optionsRow.addView(vDivider()); optionsRow.addView(hlStyleButton()) }
                if (canvas.tool == Tool.FOUNTAIN) { optionsRow.addView(vDivider()); optionsRow.addView(fountainStyleButton()) }
            }
        }
    }

    // ---- eraser size slots (prefs "eraser.sizes" = 3 steps, "eraser.sel" = the slot in use) ----
    private fun eraserSizes(): IntArray {
        val v = prefs.str("eraser.sizes", "3,6,12").split(',').mapNotNull { it.trim().toIntOrNull() }
        return if (v.size == 3) v.map { it.coerceIn(1, ERASER_STEPS) }.toIntArray() else intArrayOf(3, 6, 12)
    }
    private fun eraserSel() = prefs.int("eraser.sel", 1).coerceIn(0, 2)
    private fun eraserDot(step: Int) = 2f + 9f * (step - 1) / (ERASER_STEPS - 1f)
    private fun applyEraser() { canvas.eraserRadiusDp = 2f * eraserSizes()[eraserSel()] }

    override fun onBackPressed() {
        if (dismissPopovers()) return
        @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun setInkColor(ink: InkSettings, c: Int) {
        ink.slots[ink.slot] = c; ink.save(prefs); prefs.addRecentColor(c); applyColor(); refresh()
    }

    private fun openColors(ink: InkSettings, anchor: View) {
        val pages = if (ink === hlInk) listOf(HL_PALETTE) + COLOR_PAGES.drop(1) else COLOR_PAGES
        ColorPopover(this, pages, ink.color,
            onPick = { c -> setInkColor(ink, c) },
            onEyedropper = {
                Toast.makeText(this, "גע בקו בדף כדי לקחת את הצבע שלו", Toast.LENGTH_SHORT).show()
                canvas.onColorPicked = { c ->
                    if (c != null) setInkColor(ink, c)
                    else Toast.makeText(this, "לא נמצא קו במקום הזה", Toast.LENGTH_SHORT).show()
                }
                canvas.startColorPick()
            },
            onCustom = { ColorPickerDialog(this, ink.color) { c -> setInkColor(ink, c) }.show() },
        ).show(anchor)
    }

    private fun slotMenu(ink: InkSettings, i: Int, anchor: View) {
        showMenu(anchor, listOf(
            MenuItem("שינוי הצבע…", glyph = Glyph.STYLE) { ink.slot = i; applyColor(); refresh(); optionsRow.post { slotViews.getOrNull(i)?.let { openColors(ink, it) } } },
            MenuItem("הסרת הצבע", glyph = Glyph.DELETE, danger = true, enabled = ink.slots.size > 1) {
                ink.slots.removeAt(i)
                if (ink.slot >= i && ink.slot > 0) ink.slot--
                ink.slot = ink.slot.coerceIn(0, ink.slots.lastIndex)
                ink.save(prefs); applyColor(); refresh()
            },
        ), minWidthDp = 180)
    }

    /** The "~ ⌄" button that opens the pen style popover; shows the current line type and effect. */
    private fun styleButton(): View {
        val b = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = pressable(this@MainActivity, 18f, 0xFFF1F3F6.toInt()); setPadding(dp(10), 0, dp(6), 0)
            contentDescription = "סגנון העט"
        }
        val prev = StylePreview(this, canvas.penType, canvas.penEffect, penInk.color, wave = true, strokeDp = 2.4f)
        styleBtnPreview = prev
        b.addView(prev, LinearLayout.LayoutParams(dp(46), dp(26)))
        b.addView(android.widget.ImageView(this).apply { setImageResource(R.drawable.ic_expand_more); imageTintList = ColorStateList.valueOf(SUB) },
            LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginStart = dp(2) })
        b.setOnClickListener {
            PenStylePopover(this, canvas.penType, canvas.penEffect, canvas.stabilization,
                onType = { t -> canvas.penType = t; prefs.putStr("pen.type", t.name); updateStylePreview() },
                onEffect = { e -> canvas.penEffect = e; prefs.putStr("pen.effect", e.name); updateStylePreview() },
                onStab = { s -> canvas.stabilization = s; prefs.putInt("pen.stab", s) },
                press = canvas.pressAmount,
                onPress = { v -> canvas.pressAmount = v; prefs.putInt("pen.press", v) },
            ).show(b)
        }
        b.layoutParams = LinearLayout.LayoutParams(-2, dp(38)).apply { marginStart = dp(6); marginEnd = dp(4) }
        return b
    }

    /** The "~ ⌄" button of the highlighter: shows the current tip, opens the highlighter style popover. */
    private fun hlStyleButton(): View {
        val b = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = pressable(this@MainActivity, 18f, 0xFFF1F3F6.toInt()); setPadding(dp(10), 0, dp(6), 0)
            contentDescription = "סגנון המרקר"
        }
        val prev = HlTipPreview(this, canvas.hlTip, canvas.hlAngle, hlInk.color, bandDp = 7f)
        b.addView(prev, LinearLayout.LayoutParams(dp(46), dp(30)))
        b.addView(android.widget.ImageView(this).apply { setImageResource(R.drawable.ic_expand_more); imageTintList = ColorStateList.valueOf(SUB) },
            LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginStart = dp(2) })
        b.setOnClickListener {
            HlStylePopover(this, canvas.hlTip, canvas.hlAngle, canvas.hlStab, hlInk.color) { tip, angle, stab ->
                canvas.hlTip = tip; canvas.hlAngle = angle; canvas.hlStab = stab
                prefs.putStr("hl.tip", tip.name); prefs.putInt("hl.angle", angle); prefs.putInt("hl.stab", stab)
                prev.tip = tip; prev.angle = angle; prev.invalidate()
            }.show(b)
        }
        b.layoutParams = LinearLayout.LayoutParams(-2, dp(38)).apply { marginStart = dp(6); marginEnd = dp(4) }
        return b
    }

    /** The fountain pen's "~ ⌄" button: shows the nib's slant, opens its style (slant + pressure). */
    private fun fountainStyleButton(): View {
        val b = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = pressable(this@MainActivity, 18f, 0xFFF1F3F6.toInt()); setPadding(dp(10), 0, dp(6), 0)
            contentDescription = "סגנון העט הנובע"
        }
        val prev = HlTipPreview(this, HlTip.SLANTED, canvas.fountainAngle, fountainInk.color or 0xFF000000.toInt(), bandDp = 7f)
        b.addView(prev, LinearLayout.LayoutParams(dp(46), dp(30)))
        b.addView(android.widget.ImageView(this).apply { setImageResource(R.drawable.ic_expand_more); imageTintList = ColorStateList.valueOf(SUB) },
            LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginStart = dp(2) })
        b.setOnClickListener {
            FountainStylePopover(this, canvas.fountainAngle, canvas.pressAmount, fountainInk.color,
                onAngle = { a -> canvas.fountainAngle = a; prefs.putInt("fountain.angle", a); prev.angle = a; prev.invalidate() },
                onPress = { v -> canvas.pressAmount = v; prefs.putInt("pen.press", v) },
            ).show(b)
        }
        b.layoutParams = LinearLayout.LayoutParams(-2, dp(38)).apply { marginStart = dp(6); marginEnd = dp(4) }
        return b
    }

    private fun updateStylePreview() {
        styleBtnPreview?.apply { type = canvas.penType; effect = canvas.penEffect; inkColor = penInk.color; invalidate() }
    }

    /** What the lasso may select: one switch per kind of thing on the page. */
    private fun lassoFilter(anchor: View) {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = "מה הלאסו בוחר"; textSize = 17f; setTextColor(INK); typeface = Fonts.medium
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        })
        col.addView(TextView(this).apply {
            text = "מספיק לגעת בקצה של משהו כדי לבחור אותו"; textSize = 12f; setTextColor(SUB); textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        }, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(6) })
        val kinds = listOf(
            NoteCanvasView.SelKind.HANDWRITING to "כתב יד",
            NoteCanvasView.SelKind.HIGHLIGHTER to "מרקר הדגשה",
            NoteCanvasView.SelKind.SHAPE to "צורות",
            NoteCanvasView.SelKind.PICTURE to "תמונות ומדבקות",
            NoteCanvasView.SelKind.NOTE to "פתקים דביקים",
        )
        for ((k, label) in kinds) col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
            addView(TextView(this@MainActivity).apply { text = label; textSize = 15f; setTextColor(INK) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(android.widget.Switch(this@MainActivity).apply {
                isChecked = k in canvas.lassoKinds; accent()
                setOnCheckedChangeListener { _, on ->
                    if (on) canvas.lassoKinds.add(k) else canvas.lassoKinds.remove(k)
                    prefs.putStr("lasso.kinds", canvas.lassoKinds.joinToString(",") { it.name }.ifEmpty { "NONE" })
                    canvas.clearSelection()
                }
            })
        }, LinearLayout.LayoutParams(dp(260), -2))
        val pw = showPopover(anchor, col)
        pw.setOnDismissListener { refresh() }
    }

    private fun chip(text: String, on: Boolean, onClick: () -> Unit) = TextView(this).apply {
        this.text = text; textSize = 14f; gravity = Gravity.CENTER
        setTextColor(if (on) ACCENT else ICON)
        background = rounded(if (on) ACCENT_SOFT else Color.TRANSPARENT, 16f).apply { if (on) setStroke(dp(1), ACCENT) else setStroke(dp(1), LINE) }
        setPadding(dp(14), dp(6), dp(14), dp(6))
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4); marginEnd = dp(4) }
    }

    /** Colour grid for recolouring the lasso selection. */
    // ================= handwriting -> text (lessons round 8) =================
    /** Reads the selected handwriting (Hebrew by default), shows what it read, and only then replaces / adds. */
    private fun convertSelectionToText() {
        val lines = canvas.selectionInkLines()
        if (lines.isEmpty()) { Toast.makeText(this, "בבחירה אין כתב יד", Toast.LENGTH_SHORT).show(); return }
        val bounds = canvas.selectionWorldBounds(); val color = canvas.selectionInkColor()
        val lang = prefs.str("hw.lang", "he")
        val wait = android.app.AlertDialog.Builder(this).setMessage("קורא את כתב היד…").setCancelable(true).show()
        fun run() {
            HandwritingReader.recognize(lang, lines) { res, err ->
                wait.dismiss()
                if (res == null) { Toast.makeText(this, err ?: "הזיהוי נכשל", Toast.LENGTH_LONG).show(); return@recognize }
                showRecognized(res, lang, bounds, color, lines.size)
            }
        }
        HandwritingReader.isDownloaded(lang) { ok ->
            if (ok) run()
            else {
                wait.setMessage(if (lang == "he") "מוריד את מודל זיהוי כתב היד בעברית (פעם אחת, צריך אינטרנט)…" else "Downloading the English handwriting model (once)…")
                HandwritingReader.download(lang) { e -> if (e != null) { wait.dismiss(); Toast.makeText(this, e, Toast.LENGTH_LONG).show() } else run() }
            }
        }
    }

    private fun showRecognized(res: List<List<String>>, lang: String, bounds: android.graphics.RectF, color: Int, nLines: Int) {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val langs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        lateinit var dlg: android.app.AlertDialog
        for ((tag, label) in listOf("he" to "עברית", "en" to "English")) langs.addView(chip(label, tag == lang) {
            if (tag != lang) { prefs.putStr("hw.lang", tag); dlg.dismiss(); convertSelectionToText() }
        })
        col.addView(langs)
        val input = android.widget.EditText(this).apply {
            setText(res.joinToString("\n") { it.firstOrNull() ?: "" }); textDirection = View.TEXT_DIRECTION_FIRST_STRONG_RTL
            minLines = 2; gravity = Gravity.TOP or Gravity.START
        }
        if (res.size == 1 && res[0].size > 1) {      // one line: the other readings as chips
            col.addView(TextView(this).apply { text = "אפשרויות נוספות:"; textSize = 12f; setTextColor(SUB) }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
            val alts = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in res[0]) alts.addView(chip(c, false) { input.setText(c); input.setSelection(c.length) })
            col.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(alts) })
        }
        col.addView(TextView(this).apply { text = "אפשר לתקן לפני ההחלפה:"; textSize = 12f; setTextColor(SUB) }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
        col.addView(input)
        fun place(keepInk: Boolean) {
            val t = input.text.toString().trim(); if (t.isEmpty()) return
            // Keep the handwriting's size and colour: the paragraph style closest to its letter height.
            val target = bounds.height() / nLines * 0.6f
            val style = TEXT_STYLES.indices.minByOrNull { kotlin.math.abs(TEXT_STYLES[it].second - target) } ?: 3
            val w = maxOf(bounds.width() + 20f, 180f)
            val h = TextArt.height(t, style, w)
            val top = if (keepInk) bounds.bottom + 12f else bounds.top
            val item = PageItem(java.util.UUID.randomUUID().toString(), ItemType.TEXT, bounds.left + w / 2, top + h / 2, w, h, text = t, color = color).also { it.style = style }
            canvas.replaceSelectionWithItem(item, keepInk)
        }
        dlg = android.app.AlertDialog.Builder(this).setTitle("כתב יד → טקסט").setView(col)
            .setPositiveButton("החלפה") { _, _ -> place(false) }
            .setNeutralButton("הוספה מתחת") { _, _ -> place(true) }
            .setNegativeButton("ביטול", null).create()
        dlg.show()
    }

    /** Saves the selection to my stickers (owner, 2026-12-12 #1): the picture is only the picker's preview; the sticker
     *  itself is kept as ink + items, so placed again it stays sharp and can be erased or edited. */
    private fun saveSelectionAsSticker() {
        val bmp = canvas.selectionBitmap() ?: return
        val f = MyStickers.save(this, bmp)
        canvas.saveTargetsAsSticker(MyStickers.dir(this), f.nameWithoutExtension, store)
        Toast.makeText(this, "נשמר במדבקות שלי", Toast.LENGTH_SHORT).show()
    }

    /** Style of the selection: colour and pen width (lessons: Notability's Style changes both at once). */
    /**
     * Style of a lasso selection (owner, 2026-12-12): like the pens' own row — colour swatches (the pen's slots and
     * recent colours) with the full colour popover behind the wheel, and the width scale of the pen width slider.
     * Changes show at once; dragging the scale is one undo step.
     */
    private fun showRecolor(anchor: View) {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL }
        fun title(t: String) = TextView(this).apply {
            text = t; textSize = 13f; setTextColor(SUB); textAlignment = View.TEXT_ALIGNMENT_VIEW_START; setPadding(dp(4), dp(10), dp(4), dp(4))
        }
        col.addView(TextView(this).apply { text = "סגנון"; textSize = 17f; setTextColor(INK); typeface = Fonts.medium; textAlignment = View.TEXT_ALIGNMENT_VIEW_START })
        // colour
        col.addView(title("צבע"))
        val colors = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        var dotRef: WidthDot? = null
        fun pick(c: Int) { canvas.recolorSelectionLive(c, null); prefs.addRecentColor(c); dotRef?.let { it.dotColor = c; it.invalidate() } }
        fun buildColors() {
            colors.removeAllViews()
            val cur = canvas.selectionColors().firstOrNull() ?: INK
            val list = (listOf(cur) + penInk.slots.toList() + prefs.recentColors).distinct().take(8)
            for (c in list) colors.addView(SwatchView(this, c, c == cur, chevron = false).apply {
                setOnClickListener { pick(c); buildColors() }
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
            colors.addView(FrameLayout(this).apply {
                background = pressable(this@MainActivity, 12f); contentDescription = "עוד צבעים"
                addView(HueWheel(this@MainActivity), FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
                setOnClickListener { v ->
                    ColorPopover(this@MainActivity, COLOR_PAGES, cur,
                        onPick = { c -> pick(c); buildColors() },
                        onEyedropper = {
                            Toast.makeText(this@MainActivity, "גע בקו בדף כדי לקחת את הצבע שלו", Toast.LENGTH_SHORT).show()
                            canvas.onColorPicked = { c -> if (c != null) { pick(c); buildColors() } }
                            canvas.startColorPick()
                        },
                        onCustom = { ColorPickerDialog(this@MainActivity, cur) { c -> pick(c); buildColors() }.show() },
                    ).show(v)
                }
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
        }
        buildColors()
        col.addView(colors)
        // width: the pen width scale
        val step0 = canvas.selectionWidthStep()
        val wTitle = title("עובי: $step0")
        col.addView(wTitle)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val dot = WidthDot(this, dotRadius(penInk, step0), true, canvas.selectionColors().firstOrNull() ?: INK)
        dotRef = dot
        row.addView(StepSlider(this, PEN_WIDTHS.size, step0) { v ->
            wTitle.text = "עובי: $v"; dot.dotRadiusDp = dotRadius(penInk, v); dot.invalidate()
            canvas.setSelectionWidthStep(v, "selwidth")
        }, LinearLayout.LayoutParams(dp(300), -2))
        row.addView(dot, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(10) })
        col.addView(row)
        showPopover(anchor, col, innerPadDp = 16)
    }

    /** Tool icon with a small bar under it in the tool's current colour (pens / highlighter). */
    private inner class ToolButton : ImageButton(this@MainActivity) {
        var mark = 0
        private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
        private val barEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f * d; color = 0x33000000 }
        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            if (mark == 0) return
            bar.color = mark or 0xFF000000.toInt()
            val w = 14 * d; val h = 3.5f * d; val cx = width / 2f; val y = height - 6.5f * d
            c.drawRoundRect(cx - w / 2, y, cx + w / 2, y + h, h / 2, h / 2, bar)
            if (Color.luminance(bar.color) > 0.8f) c.drawRoundRect(cx - w / 2, y, cx + w / 2, y + h, h / 2, h / 2, barEdge)
        }
    }

    // ================= insert: pictures, stickers, sticky notes, ready shapes =================
    private var cameraFile: java.io.File? = null

    private fun insertMenu(anchor: View) {
        showMenu(anchor, listOf(
            MenuItem("תמונה מהגלריה", glyph = Glyph.IMAGE) { pickImage() },
            MenuItem("צילום תמונה", glyph = Glyph.CAMERA) { takePhoto() },
            MenuItem("מדבקה…", glyph = Glyph.STICKER) { stickerPicker(anchor) },
            MenuItem("פתק דביק…", glyph = Glyph.NOTE) { notePanel(anchor, null) },
            MenuItem("תיבת טקסט", glyph = Glyph.TEXTBOX) { addTextBox() },
            MenuItem("נוסחה / כימיה…", glyph = Glyph.FORMULA, sub = "LaTeX ו־\\ce{} לתגובות") { mathDialog(null) },
            MenuItem("מצגת הרצאה / PDF…", glyph = Glyph.PDF, separatorBefore = true, sub = "כל שקף הופך לעמוד") { pickPdf() },
            MenuItem("הדבקה", glyph = Glyph.PASTE, enabled = canvas.canPaste, separatorBefore = true) { canvas.paste() },
        ), minWidthDp = 230)
    }

    private fun pickPdf() {
        val i = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).setType("application/pdf").addCategory(android.content.Intent.CATEGORY_OPENABLE)
        runCatching { startActivityForResult(i, REQ_PDF) }.onFailure { Toast.makeText(this, "לא נמצא בוחר קבצים", Toast.LENGTH_SHORT).show() }
    }

    /** Copies the PDF into the note (in the background) and puts its pages after the last used page. */
    private fun importPdf(uri: android.net.Uri) {
        Toast.makeText(this, "מייבא PDF…", Toast.LENGTH_SHORT).show()
        val dir = store.mediaDir(meta.id)
        Thread {
            val res = PdfImport.copyIn(this, uri, dir)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (res == null) { Toast.makeText(this, "לא הצלחתי לפתוח את ה-PDF (אולי הוא מוגן בסיסמה)", Toast.LENGTH_LONG).show(); return@runOnUiThread }
                val start = canvas.importPdf(res.second)
                val n = res.second.size
                Toast.makeText(this, if (n == 1) "נוסף עמוד אחד (עמוד ${start + 1})" else "נוספו $n עמודים (מעמוד ${start + 1})", Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    private fun pickImage() {
        val i = android.content.Intent(android.content.Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(android.content.Intent.CATEGORY_OPENABLE)
        runCatching { startActivityForResult(i, REQ_GALLERY) }.onFailure { Toast.makeText(this, "לא נמצאה גלריה", Toast.LENGTH_SHORT).show() }
    }

    private fun takePhoto() {
        val f = java.io.File(cacheDir, "camera/shot.jpg").apply { parentFile?.mkdirs(); delete() }
        cameraFile = f
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", f)
        val i = android.content.Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
            .putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION or android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivityForResult(i, REQ_CAMERA) }.onFailure { Toast.makeText(this, "לא נמצאה אפליקציית מצלמה", Toast.LENGTH_SHORT).show() }
    }

    @Deprecated("Activity result API is enough for two simple requests")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            REQ_GALLERY -> data?.data?.let { uri -> importImage { contentResolver.openInputStream(uri) } }
            REQ_CAMERA -> cameraFile?.takeIf { it.exists() }?.let { f -> importImage { f.inputStream() } }
            REQ_PDF -> data?.data?.let { importPdf(it) }
        }
    }

    /** Copies a picture into the note (scaled down to at most 2048 px, turned upright) and places it. */
    private fun importImage(open: () -> java.io.InputStream?) {
        val bmp = runCatching {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open()?.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
            var sample = 1; while (maxOf(o.outWidth, o.outHeight) / sample > 2048) sample *= 2
            var b = open()?.use { android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) }
                ?: return@runCatching null
            val turn = open()?.use { s ->
                when (android.media.ExifInterface(s).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                    6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f
                }
            } ?: 0f
            if (turn != 0f) b = android.graphics.Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { postRotate(turn) }, true)
            b
        }.getOrNull()
        if (bmp == null) { Toast.makeText(this, "לא הצלחתי לפתוח את התמונה", Toast.LENGTH_SHORT).show(); return }
        val png = bmp.hasAlpha()
        val name = java.util.UUID.randomUUID().toString() + if (png) ".png" else ".jpg"
        java.io.File(store.mediaDir(meta.id), name).outputStream().use {
            bmp.compress(if (png) android.graphics.Bitmap.CompressFormat.PNG else android.graphics.Bitmap.CompressFormat.JPEG, 90, it)
        }
        val k = minOf(600f / bmp.width, 520f / bmp.height)
        val c = canvas.freeSpot(bmp.width * k, bmp.height * k)
        canvas.addItem(PageItem(java.util.UUID.randomUUID().toString(), ItemType.IMAGE, c[0], c[1], bmp.width * k, bmp.height * k, file = name))
    }

    // ================= stickers (lessons round 5) =================
    private fun stickerList(key: String) = prefs.str(key, "").split('\u0001').filter { it.isNotEmpty() }
    private fun putStickerList(key: String, v: List<String>) = prefs.putStr(key, v.joinToString("\u0001"))

    /** Places one sticker ("file:<name>" = one of my stickers) on a free spot and remembers it as recent. */
    private fun insertSticker(key: String) {
        putStickerList("stk.recent", (listOf(key) + stickerList("stk.recent").filter { it != key }).take(24))
        if (key.startsWith("file:")) {
            val src = java.io.File(MyStickers.dir(this), key.removePrefix("file:"))
            if (!src.exists()) return
            // Saved as ink (since 2026-12-12): placed as strokes and items, sharp at any size and erasable.
            if (java.io.File(MyStickers.dir(this), src.nameWithoutExtension + ".ink").exists() &&
                canvas.placeInkSticker(MyStickers.dir(this), src.nameWithoutExtension, store)) return
            val name = java.util.UUID.randomUUID().toString() + ".png"
            src.copyTo(java.io.File(store.mediaDir(meta.id), name), overwrite = true)
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(src.path, o)
            val k = minOf(240f / o.outWidth.coerceAtLeast(1), 240f / o.outHeight.coerceAtLeast(1))
            val w = o.outWidth * k; val h = o.outHeight * k
            val c = canvas.freeSpot(w, h)
            canvas.addItem(PageItem(java.util.UUID.randomUUID().toString(), ItemType.IMAGE, c[0], c[1], w, h, file = name))
            return
        }
        val sz = StickerArt.pageSize(key)
        val c = canvas.freeSpot(sz[0], sz[1])     // each new sticker finds its own free spot: several never pile up
        canvas.addItem(PageItem(java.util.UUID.randomUUID().toString(), ItemType.STICKER, c[0], c[1], sz[0], sz[1], sticker = key))
    }

    /**
     * Sticker picker: tabs (favourites, recent, mine, topics) and a grid. A tap places a sticker and the picker
     * stays open; a long press starts multi-select ("N נבחרו": add them all, add to / remove from favourites).
     */
    private fun stickerPicker(anchor: View) {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = "מדבקות"; textSize = 17f; setTextColor(INK); typeface = Fonts.medium
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        })
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chipScroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }
        val grid = GridLayout(this).apply { columnCount = 5 }
        val gridScroll = android.widget.ScrollView(this).apply { addView(grid) }
        // Multi-select actions (lessons 2026-12-12 #2): a count line, then the action chips in their own row that
        // scrolls sideways, so a chip is never squeezed until its label disappears.
        val bar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val barRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        // Built once: show() only refills barRow (re-adding it to a new scroller crashed: "child already has a parent").
        bar.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(barRow) },
            LinearLayout.LayoutParams(-1, -2))
        val tabs = listOf("★ מועדפים", "אחרונים", "שלי") + STICKERS.map { it.first }
        var cat = if (stickerList("stk.fav").isNotEmpty()) 0 else 3
        val picked = LinkedHashSet<String>()
        lateinit var show: () -> Unit
        fun keys(): List<String> = when (cat) {
            0 -> stickerList("stk.fav"); 1 -> stickerList("stk.recent")
            2 -> MyStickers.list(this).map { "file:" + it.name }
            else -> STICKERS[cat - 3].second
        }
        fun cell(key: String): View {
            val on = key in picked
            val v: View = when {
                key.startsWith("file:") -> android.widget.ImageView(this).apply {
                    setImageBitmap(android.graphics.BitmapFactory.decodeFile(java.io.File(MyStickers.dir(this@MainActivity), key.removePrefix("file:")).path))
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER; setPadding(dp(6), dp(6), dp(6), dp(6))
                }
                key.startsWith("label:") || key.startsWith("num:") || key.startsWith("asset:") || key.startsWith("art:") -> android.widget.ImageView(this).apply {
                    setImageBitmap(StickerArt.bitmap(key)); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER; setPadding(dp(4), dp(10), dp(4), dp(10))
                }
                else -> TextView(this).apply { text = key; textSize = 28f; gravity = Gravity.CENTER }
            }
            v.background = if (on) rounded(ACCENT_SOFT, 12f).apply { setStroke(dp(2), ACCENT) } else pressable(this, 12f)
            v.layoutParams = GridLayout.LayoutParams().apply { width = dp(72); height = dp(56) }
            v.setOnClickListener {
                if (picked.isNotEmpty()) { if (!picked.remove(key)) picked.add(key); show() } else insertSticker(key)
            }
            v.setOnLongClickListener { if (!picked.remove(key)) picked.add(key); show(); true }
            return v
        }
        show = {
            chips.removeAllViews()
            tabs.forEachIndexed { i, name -> chips.addView(chip(name, i == cat) { cat = i; picked.clear(); show() }) }
            grid.removeAllViews()
            val ks = keys()
            if (ks.isEmpty()) grid.addView(TextView(this).apply {
                text = when (cat) { 0 -> "עוד אין מועדפים. לחיצה ארוכה על מדבקה ← ☆"; 1 -> "עוד לא נוספו מדבקות"
                    else -> "בוחרים משהו בלאסו ← עוד ← שמירה כמדבקה" }
                textSize = 13f; setTextColor(SUB); setPadding(dp(8), dp(16), dp(8), dp(16))
            })
            for (k in ks) grid.addView(cell(k))
            barRow.removeAllViews()
            bar.visibility = if (picked.isEmpty()) View.GONE else View.VISIBLE
            (gridScroll.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                val h = dp(if (picked.isEmpty()) 300 else 252); if (lp.height != h) { lp.height = h; gridScroll.layoutParams = lp }
            }
            if (picked.isNotEmpty()) {
                // One line (the popover has no room for two): the count, then the chips; it scrolls sideways if needed.
                barRow.addView(TextView(this).apply {
                    text = "${picked.size} נבחרו"; textSize = 14f; setTextColor(INK); setPadding(dp(6), 0, dp(6), 0)
                })
                barRow.addView(chip("➕ הוספה", true) { val ks2 = picked.toList(); picked.clear(); for (k in ks2) insertSticker(k); show() })
                if (cat == 0) barRow.addView(chip("הסרה מהמועדפים", false) {
                    putStickerList("stk.fav", stickerList("stk.fav").filter { it !in picked }); picked.clear(); show() })
                else barRow.addView(chip("☆ למועדפים", false) {
                    putStickerList("stk.fav", stickerList("stk.fav") + picked.filter { it !in stickerList("stk.fav") }); picked.clear()
                    Toast.makeText(this, "נוסף למועדפים", Toast.LENGTH_SHORT).show(); show() })
                if (cat == 2) barRow.addView(chip("מחיקה", false) {
                    for (k in picked) { val f = java.io.File(MyStickers.dir(this), k.removePrefix("file:")); f.delete()
                        java.io.File(f.parentFile, f.nameWithoutExtension + ".ink").delete(); java.io.File(f.parentFile, f.nameWithoutExtension + ".json").delete() }; picked.clear(); show() })
                barRow.addView(chip("ביטול", false) { picked.clear(); show() })
            }
        }
        show()
        col.addView(chipScroll, LinearLayout.LayoutParams(dp(72 * 5), -2).apply { topMargin = dp(8); bottomMargin = dp(6) })
        // The multi-select bar sits above the grid (owner, 2026-12-12 #2): at the bottom the popover's height cut its
        // chips to empty outlines. While it shows, the grid gives up the same height, so the popover keeps its size.
        col.addView(bar, LinearLayout.LayoutParams(dp(72 * 5), -2).apply { bottomMargin = dp(6) })
        col.addView(gridScroll, LinearLayout.LayoutParams(dp(72 * 5), dp(300)))
        col.addView(TextView(this).apply { text = "מדבקות 3D: Fluent Emoji של Microsoft (רישיון MIT)"; textSize = 10f; setTextColor(SUB) },
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) })
        showPopover(anchor, col)
    }

    // ================= text boxes and formulas (lessons round 7) =================
    private val TEXT_COLORS = intArrayOf(INK, 0xFF1E63D6.toInt(), 0xFFE53935.toInt(), 0xFF2E7D32.toInt(), 0xFF7B3FC4.toInt(), 0xFFF57C00.toInt())

    /**
     * Text box style (owner, 2026-12-12 #5): colour and size in one popover, like the pens' row: colour swatches
     * (+ the full colour popover), a size scale like the pen width slider, bold, and the paragraph styles.
     * Every change shows at once on the selected text box.
     */
    private fun textStylePopover(anchor: View) {
        val item = canvas.selItem?.takeIf { it.type == ItemType.TEXT } ?: return
        fun sizeOf(it: PageItem) = if (it.size > 0f) it.size else TEXT_STYLES[it.style.coerceIn(0, TEXT_STYLES.size - 1)].second
        fun boldOf(it: PageItem) = if (it.bold >= 0) it.bold == 1 else TEXT_STYLES[it.style.coerceIn(0, TEXT_STYLES.size - 1)].third
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL }
        fun title(t: String) = TextView(this).apply {
            text = t; textSize = 13f; setTextColor(SUB); textAlignment = View.TEXT_ALIGNMENT_VIEW_START; setPadding(dp(4), dp(10), dp(4), dp(4))
        }
        col.addView(TextView(this).apply { text = "סגנון טקסט"; textSize = 17f; setTextColor(INK); typeface = Fonts.medium; textAlignment = View.TEXT_ALIGNMENT_VIEW_START })
        // colour
        col.addView(title("צבע"))
        val colors = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun buildColors() {
            colors.removeAllViews()
            val cur = canvas.selItem?.color ?: item.color
            val list = (listOf(cur) + prefs.recentColors + TEXT_COLORS.toList()).distinct().take(8)
            for (c in list) colors.addView(SwatchView(this, c, c == cur, chevron = false, radiusDp = 12f).apply {
                setOnClickListener { canvas.changeSelectedItem { it.color = c }; prefs.addRecentColor(c); buildColors() }
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
            colors.addView(FrameLayout(this).apply {
                background = pressable(this@MainActivity, 12f); contentDescription = "עוד צבעים"
                addView(HueWheel(this@MainActivity), FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
                setOnClickListener { v ->
                    ColorPopover(this@MainActivity, COLOR_PAGES, cur,
                        onPick = { c -> canvas.changeSelectedItem { it.color = c }; prefs.addRecentColor(c); buildColors() },
                        onEyedropper = {
                            canvas.onColorPicked = { c -> if (c != null) { canvas.changeSelectedItem { it.color = c }; buildColors() } }
                            canvas.startColorPick()
                        },
                        onCustom = { ColorPickerDialog(this@MainActivity, cur) { c -> canvas.changeSelectedItem { it.color = c }; buildColors() }.show() },
                    ).show(v)
                }
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
        }
        buildColors()
        col.addView(colors)
        // size: the same step scale as the pen widths (steps of 2 page units, 10..88)
        val sizeTitle = title("")
        fun sizeLabel(v: Float) { sizeTitle.text = "גודל: " + v.toInt() }
        sizeLabel(sizeOf(item))
        col.addView(sizeTitle)
        val sizeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val slider = StepSlider(this, 40, ((sizeOf(item) - 8f) / 2f).toInt().coerceIn(1, 40)) { v ->
            val sz = 8f + v * 2f; sizeLabel(sz)
            canvas.changeSelectedItem("size") { it.size = sz; it.fitTextHeight() }
        }
        sizeRow.addView(slider, LinearLayout.LayoutParams(dp(300), -2))
        lateinit var boldChip: TextView
        fun paintBold() {
            val on = boldOf(canvas.selItem ?: item)
            boldChip.setTextColor(if (on) ACCENT else ICON)
            boldChip.background = rounded(if (on) ACCENT_SOFT else Color.TRANSPARENT, R_SMALL).apply { setStroke(dp(1), if (on) ACCENT else LINE) }
        }
        boldChip = TextView(this).apply {
            text = "B"; textSize = 16f; typeface = Fonts.bold; gravity = Gravity.CENTER
            setOnClickListener { canvas.changeSelectedItem { it.bold = if (boldOf(it)) 0 else 1; it.fitTextHeight() }; paintBold() }
        }
        sizeRow.addView(boldChip, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(10) })
        paintBold()
        col.addView(sizeRow)
        // paragraph styles: a starting point; the scale and B fine-tune it
        col.addView(title("סגנון פסקה"))
        val styles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun buildStyles() {
            styles.removeAllViews()
            val cur = canvas.selItem ?: item
            TEXT_STYLES.forEachIndexed { i, st -> styles.addView(chip(st.first, i == cur.style && cur.size == 0f) {
                canvas.changeSelectedItem { it.style = i; it.size = 0f; it.bold = -1; it.fitTextHeight() }
                sizeLabel(st.second); paintBold(); buildStyles()
            }) }
        }
        buildStyles()
        col.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(styles) })
        showPopover(anchor, col, innerPadDp = 16)
    }

    private fun colorRow(cur: Int, onPick: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun build(sel: Int) {
            row.removeAllViews()
            for (c in TEXT_COLORS) row.addView(SwatchView(this, c, c == sel, chevron = false, radiusDp = 12f).apply {
                setOnClickListener { onPick(c); build(c) }
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
        }
        build(cur)
        return row
    }

    private fun addTextBox() {
        val w = 440f; val h = TextArt.height("", 3, w)
        val c = canvas.freeSpot(w, h)
        val item = PageItem(java.util.UUID.randomUUID().toString(), ItemType.TEXT, c[0], c[1], w, h, color = INK)
        canvas.addItem(item)
        editText(item, isNew = true)
    }

    /** Text box editor: the text, a paragraph style and a colour. Hebrew and English mix correctly (right-aligned). */
    private fun editText(item: PageItem, isNew: Boolean) {
        var style = item.style; var color = item.color
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val styles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun buildStyles() {
            styles.removeAllViews()
            TEXT_STYLES.forEachIndexed { i, st -> styles.addView(chip(st.first, i == style) { style = i; buildStyles() }) }
        }
        buildStyles()
        col.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(styles) })
        col.addView(colorRow(color) { color = it }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
        val input = android.widget.EditText(this).apply {
            setText(item.text); setSelection(text.length); textDirection = View.TEXT_DIRECTION_FIRST_STRONG_RTL
            minLines = 3; gravity = Gravity.TOP or Gravity.START; hint = "כתוב כאן…"
        }
        col.addView(input, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        val dlg = android.app.AlertDialog.Builder(this).setTitle("טקסט").setView(col)
            .setPositiveButton("שמירה") { _, _ ->
                val t = input.text.toString()
                if (t.isBlank() && isNew) { canvas.deleteSelectedItem(); return@setPositiveButton }
                canvas.changeSelectedItem { if (style != it.style) { it.size = 0f; it.bold = -1 }
                    it.text = t; it.style = style; it.color = color; it.fitTextHeight() }
            }
            .setNegativeButton("ביטול") { _, _ -> if (isNew && item.text.isBlank()) canvas.deleteSelectedItem() }
            .create()
        dlg.setOnShowListener { input.requestFocus() }
        dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dlg.show()
    }

    /**
     * Formula editor: LaTeX with a live preview, plus \ce{} for chemistry (our own, see Chem.kt) and quick
     * buttons. [item] = the formula to change, or null for a new one.
     */
    private fun mathDialog(item: PageItem?) {
        var color = item?.color ?: INK
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val preview = android.widget.ImageView(this).apply { scaleType = android.widget.ImageView.ScaleType.FIT_CENTER; minimumHeight = dp(90) }
        val err = TextView(this).apply { textSize = 12f; setTextColor(0xFFE53935.toInt()); visibility = View.GONE; text = "יש שגיאה בנוסחה" }
        val input = android.widget.EditText(this).apply {
            setText(item?.text ?: ""); textDirection = View.TEXT_DIRECTION_LTR; layoutDirection = View.LAYOUT_DIRECTION_LTR
            hint = "\\ce{[Co(NH3)6]^3+}   או   \\frac{a}{b}"; minLines = 2; typeface = Typeface.MONOSPACE
        }
        fun update() {
            val b = MathArt.bitmap(input.text.toString(), color)
            preview.setImageBitmap(b); err.visibility = if (b == null && input.text.isNotBlank()) View.VISIBLE else View.GONE
        }
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(e: android.text.Editable?) = update()
            override fun beforeTextChanged(p0: CharSequence?, p1: Int, p2: Int, p3: Int) {}
            override fun onTextChanged(p0: CharSequence?, p1: Int, p2: Int, p3: Int) {}
        })
        col.addView(preview, LinearLayout.LayoutParams(-1, dp(110)))
        col.addView(err)
        col.addView(input, LinearLayout.LayoutParams(-1, -2))
        // Quick inserts: (label, text, cursor offset from the end)
        val quick = listOf(Triple("כימיה \\ce", "\\ce{}", 1), Triple("שבר", "\\frac{}{}", 3), Triple("x²", "^{}", 1), Triple("x₂", "_{}", 1),
            Triple("√", "\\sqrt{}", 1), Triple("⇌", " <=> ", 0), Triple("→", " -> ", 0), Triple("Δ", "\\Delta ", 0), Triple("α", "\\alpha ", 0),
            Triple("μ", "\\mu ", 0), Triple("π", "\\pi ", 0), Triple("·", "\\cdot ", 0), Triple("±", "\\pm ", 0), Triple("∞", "\\infty ", 0))
        val qrow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutDirection = View.LAYOUT_DIRECTION_LTR }
        for ((label, ins, back) in quick) qrow.addView(chip(label, false) {
            val st = input.selectionStart.coerceAtLeast(0)
            input.text.insert(st, ins); input.setSelection((st + ins.length - back).coerceIn(0, input.text.length))
        })
        col.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(qrow) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        col.addView(colorRow(color) { color = it; update() }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
        col.addView(TextView(this).apply {
            text = "בכימיה: \\ce{2H2 + O2 -> 2H2O}, \\ce{SO4^2-}, \\ce{N2 + 3H2 <=> 2NH3}, \\ce{CaCO3 ->[Δ] CaO + CO2}"
            textSize = 12f; setTextColor(SUB); textDirection = View.TEXT_DIRECTION_FIRST_STRONG_RTL
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        update()
        android.app.AlertDialog.Builder(this).setTitle("נוסחה").setView(col)
            .setPositiveButton(if (item == null) "הוספה" else "שמירה") { _, _ ->
                val t = input.text.toString().trim()
                val b = MathArt.bitmap(t, color)
                if (t.isEmpty() || b == null) { if (t.isNotEmpty()) Toast.makeText(this, "יש שגיאה בנוסחה, לא נשמר", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                val w = b.width * MathArt.UNIT; val h = b.height * MathArt.UNIT
                if (item == null) {
                    val c = canvas.freeSpot(w, h)
                    canvas.addItem(PageItem(java.util.UUID.randomUUID().toString(), ItemType.MATH, c[0], c[1], w, h, text = t, color = color))
                } else canvas.changeSelectedItem {
                    // Keep the scale the user gave it (it may have been resized): new size = old scale x new picture.
                    val old = MathArt.bitmap(it.text, it.color); val k = if (old != null) it.w / old.width else MathArt.UNIT
                    it.text = t; it.color = color; it.w = b.width * k; it.h = b.height * k
                }
            }
            .setNegativeButton("ביטול", null).show()
    }

    /**
     * Sticky notes (owner, 2026-12-08, like Notability): a panel with 6 colours and 13 papers (blank, lined, grid,
     * dots; dense to sparse). A tap places a note on a free spot (no text box: you write on it with the pen) and the
     * panel stays open. With [target] it recolours / re-papers that note instead.
     */
    private fun notePanel(anchor: View, target: PageItem?) {
        var color = target?.color ?: prefs.int("note.color", NOTE_COLORS[0])
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = if (target == null) "פתקים דביקים" else "צבע ותבנית"; textSize = 17f; setTextColor(INK)
            typeface = Fonts.medium; textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        })
        val colors = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val grid = GridLayout(this).apply { columnCount = 4 }
        lateinit var build: () -> Unit
        // The note this panel just placed (owner, 2026-12-12 #4): it stays selected with its handles, and while it
        // is still selected every colour / paper tap in the panel restyles it instead of adding another note.
        // A touch anywhere else on the page deselects it; the next tap then adds a new note.
        var placed: PageItem? = null
        fun placedLive() = placed?.takeIf { p -> canvas.selItem === p }
        fun place(tpl: Int) {
            if (target != null) { canvas.changeSelectedItem { it.color = color; it.style = tpl }; build(); return }
            prefs.putInt("note.color", color); prefs.putInt("note.tpl", tpl)
            if (placedLive() != null) { canvas.changeSelectedItem { it.color = color; it.style = tpl }; build(); return }
            val sz = NoteTemplate.BASE_W
            val c = canvas.freeSpot(sz, sz)
            val note = PageItem(java.util.UUID.randomUUID().toString(), ItemType.NOTE, c[0], c[1], sz, sz, color = color).also { it.style = tpl }
            canvas.addItem(note)           // selected with handles; the pen still writes on it (write-unless-rest)
            placed = note; build()
        }
        build = {
            colors.removeAllViews()
            for (c in NOTE_COLORS) colors.addView(SwatchView(this, c, c == color, chevron = false, radiusDp = 13f).apply {
                setOnClickListener {
                    color = c
                    if (target != null || placedLive() != null) { canvas.changeSelectedItem { it.color = c }; prefs.putInt("note.color", c) }
                    build()
                }
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
            grid.removeAllViews()
            val cur = target?.style ?: placedLive()?.style ?: -1
            for (t in 0..12) grid.addView(object : View(this) {
                val fill = Paint(Paint.ANTI_ALIAS_FLAG); val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = 0x33000000; strokeWidth = 1f * d }
                val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; this.color = ACCENT; strokeWidth = 2.5f * d }
                override fun onDraw(cv: Canvas) {
                    val r = android.graphics.RectF(3 * d, 3 * d, width - 3 * d, height - 3 * d)
                    fill.color = color; cv.drawRoundRect(r, 4 * d, 4 * d, fill)
                    cv.save(); cv.clipRect(r); NoteTemplate.draw(cv, r, if (t == 0) 0 else t, line, r.width()); cv.restore()
                    if (t == cur) cv.drawRoundRect(r, 4 * d, 4 * d, ring)
                }
            }.apply {
                contentDescription = when (NoteTemplate.kind(t)) { 1 -> "שורות"; 2 -> "משבצות"; 3 -> "נקודות"; else -> "ריק" }
                setOnClickListener { place(t) }
                layoutParams = GridLayout.LayoutParams().apply {
                    width = if (t == 0) dp(76 * 4) else dp(76); height = dp(if (t == 0) 56 else 72)
                    if (t == 0) columnSpec = GridLayout.spec(0, 4)
                }
            })
        }
        build()
        col.addView(colors, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
        col.addView(grid, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
        showPopover(anchor, col)
    }

    private fun editNote(item: PageItem) {
        val input = android.widget.EditText(this).apply {
            setText(item.text); setSelection(text.length); textDirection = View.TEXT_DIRECTION_FIRST_STRONG_RTL
            minLines = 4; gravity = Gravity.TOP or Gravity.START; hint = "כתוב כאן…"
        }
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(input) }
        android.app.AlertDialog.Builder(this).setTitle("פתק").setView(box)
            .setPositiveButton("שמירה") { _, _ -> canvas.changeSelectedItem { it.text = input.text.toString() } }
            .setNegativeButton("ביטול", null).show()
    }


    /** The shapes tool: a grid of ready perfect shapes; a tap places one with the pen's colour and width. */
    private fun shapesPopover(anchor: View) {
        val list: List<Pair<String, (Float, Float) -> Shape>> = listOf(
            "קו" to { x, y -> LineShape(x - 160, y, x + 160, y) },
            "חץ" to { x, y -> LineShape(x + 160, y, x - 160, y, 70f) },
            "ריבוע" to { x, y -> RectShape(x, y, 220f, 220f, 0f) },
            "מלבן" to { x, y -> RectShape(x, y, 320f, 200f, 0f) },
            "עיגול" to { x, y -> EllipseShape(x, y, 120f, 120f, 0f) },
            "אליפסה" to { x, y -> EllipseShape(x, y, 170f, 105f, 0f) },
            "משולש" to { x, y -> RegularShape(3, x, y + 20, 140f, (-Math.PI / 2).toFloat()) },
            "ישר זווית" to { x, y -> PolyShape(floatArrayOf(x - 130, y + 100, x + 130, y + 100, x - 130, y - 100), true, "משולש ישר זווית") },
            "מעוין" to { x, y -> PolyShape(floatArrayOf(x, y - 140, x + 110, y, x, y + 140, x - 110, y), true, "מעוין") },
            "טרפז" to { x, y -> PolyShape(floatArrayOf(x - 170, y + 90, x + 170, y + 90, x + 100, y - 90, x - 100, y - 90), true, "טרפז שווה שוקיים") },
            "מקבילית" to { x, y -> PolyShape(floatArrayOf(x - 170, y + 90, x + 110, y + 90, x + 170, y - 90, x - 110, y - 90), true, "מקבילית") },
            "מחומש" to { x, y -> RegularShape(5, x, y, 140f, (-Math.PI / 2).toFloat()) },
            "משושה" to { x, y -> RegularShape(6, x, y, 140f, 0f) },
        )
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = "צורות"; textSize = 17f; setTextColor(INK); typeface = Fonts.medium
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        })
        col.addView(TextView(this).apply {
            text = "או: מציירים ועוצרים רגע עם העט"; textSize = 12f; setTextColor(SUB); textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        })
        val grid = GridLayout(this).apply { columnCount = 4 }
        var pw: PopupWindow? = null
        for ((name, make) in list) grid.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; background = pressable(this@MainActivity, 14f)
            setPadding(dp(4), dp(8), dp(4), dp(6))
            addView(ShapeIcon(make(0f, 0f)), LinearLayout.LayoutParams(dp(56), dp(44)))
            addView(TextView(this@MainActivity).apply { text = name; textSize = 12f; setTextColor(ICON); gravity = Gravity.CENTER })
            layoutParams = GridLayout.LayoutParams().apply { width = dp(78) }
            setOnClickListener {
                pw?.dismiss()
                if (canvas.tool != Tool.PEN && canvas.tool != Tool.HIGHLIGHTER) selectTool(Tool.PEN)
                val b = make(0f, 0f).bounds(); val c = canvas.freeSpot(b.width(), b.height()); canvas.addShape(make(c[0], c[1]))
            }
        })
        col.addView(grid, LinearLayout.LayoutParams(dp(78 * 4), -2).apply { topMargin = dp(8) })
        col.addView(View(this).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(-1, 1).apply { topMargin = dp(8); bottomMargin = dp(8) })
        col.addView(lineToolPanel { pw?.dismiss() })
        pw = showPopover(anchor, col)
    }

    // ---- line / arrow tool (lessons 2026-12): kind + the mark at each end; a pen drag draws it ----
    /** New connectors (the blue arrows) use the line tool's ends; a straight kind becomes an elbow when bent. */
    private fun connectorStyle() = lineStyle()

    private fun lineStyle() = LineShape(0f, 0f, 0f, 0f, kind = prefs.int("line.kind", LineKind.STRAIGHT),
        startEnd = prefs.int("line.se", LineEnd.NONE), endEnd = prefs.int("line.ee", LineEnd.ARROW))

    private fun lineToolPanel(close: () -> Unit): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = "קו / חץ"; textSize = 15f; setTextColor(INK); typeface = Fonts.medium
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        })
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(body)
        fun build() {
            body.removeAllViews()
            val st = lineStyle()
            // A change also restyles the line that shows its handles, like Notability.
            fun apply(k: String, v: Int) { prefs.putInt(k, v); canvas.restyleEditedLine(lineStyle()); build() }
            val kinds = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            for ((label, k) in listOf("ישר" to LineKind.STRAIGHT, "מרפקי" to LineKind.ELBOW, "מעוגל" to LineKind.CURVED))
                kinds.addView(chip(label, st.kind == k) { apply("line.kind", k) })
            body.addView(kinds, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
            fun endRow(title: String, key: String, cur: Int, atStart: Boolean) {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                row.addView(TextView(this).apply { text = title; textSize = 12f; setTextColor(SUB); minWidth = dp(44) })
                for (e in 0..4) {
                    // Preview: a short line with that mark at its left end (RTL: the start side).
                    val sample = if (atStart) LineShape(0f, 0f, 120f, 0f, 34f, startEnd = e, endEnd = LineEnd.NONE) else LineShape(120f, 0f, 0f, 0f, 34f, endEnd = e)
                    row.addView(FrameLayout(this).apply {
                        background = rounded(if (e == cur) ACCENT_SOFT else Color.TRANSPARENT, 10f).apply { setStroke(dp(1), if (e == cur) ACCENT else LINE) }
                        addView(ShapeIcon(sample), FrameLayout.LayoutParams(-1, -1))
                        contentDescription = listOf("בלי", "חץ", "משולש", "עיגול", "מעוין")[e]
                        setOnClickListener { apply(key, e) }
                    }, LinearLayout.LayoutParams(dp(46), dp(32)).apply { marginEnd = dp(4) })
                }
                body.addView(row, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
            }
            endRow("התחלה", "line.se", st.startEnd, true)
            endRow("סוף", "line.ee", st.endEnd, false)
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            actions.addView(chip("⇄ החלפת כיוון", false) {
                val se = prefs.int("line.se", LineEnd.NONE); val ee = prefs.int("line.ee", LineEnd.ARROW)
                prefs.putInt("line.se", ee); prefs.putInt("line.ee", se); canvas.restyleEditedLine(lineStyle()); build()
            })
            actions.addView(chip("צייר קו בעט", true) {
                close()
                if (canvas.tool != Tool.PEN && canvas.tool != Tool.HIGHLIGHTER) selectTool(Tool.PEN)
                canvas.lineTool = lineStyle(); refresh()
                Toast.makeText(this, "גוררים עם העט מנקודה לנקודה. בחירת כלי אחר מסיימת.", Toast.LENGTH_SHORT).show()
            })
            body.addView(actions, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
        }
        build()
        return col
    }

    /** Small outline picture of a shape (fitted into the view). */
    private inner class ShapeIcon(private val shape: Shape) : View(this@MainActivity) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * d; color = ICON; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
        private val path = Path()
        override fun onDraw(c: Canvas) {
            val o = shape.outline(4f); val b = shape.bounds()
            val pad = 6 * d
            val k = minOf((width - 2 * pad) / b.width().coerceAtLeast(1f), (height - 2 * pad) / b.height().coerceAtLeast(1f))
            val ox = width / 2f - b.centerX() * k; val oy = height / 2f - b.centerY() * k
            path.reset(); path.moveTo(o[0] * k + ox, o[1] * k + oy)
            var i = 2; while (i < o.size) { path.lineTo(o[i] * k + ox, o[i + 1] * k + oy); i += 2 }
            c.drawPath(path, p)
        }
    }

    // ================= left action rail =================
    private fun rail(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = card(); elevation = ELEV_FLOAT * d
            setPadding(dp(4), dp(6), dp(4), dp(6))
        }
        undoBtn = icon(R.drawable.ic_undo, "ביטול") { canvas.undo() }
        redoBtn = icon(R.drawable.ic_redo, "חזרה") { canvas.redo() }
        col.addView(undoBtn); col.addView(redoBtn)
        col.addView(View(this).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(dp(26), 1).apply { topMargin = dp(6); bottomMargin = dp(6) })
        col.addView(icon(R.drawable.ic_pages, "עמודים") { togglePages() })
        col.addView(icon(R.drawable.ic_grid_on, "תבנית נייר") { showPaperDialog() })
        val more = icon(R.drawable.ic_more_vert, "עוד") {}
        more.setOnClickListener { showMoreMenu(more) }
        col.addView(more)
        return col
    }

    private fun refreshHistory() {
        undoBtn.isEnabled = canvas.canUndo; undoBtn.alpha = if (canvas.canUndo) 1f else 0.3f
        redoBtn.isEnabled = canvas.canRedo; redoBtn.alpha = if (canvas.canRedo) 1f else 0.3f
    }

    private fun showPaperDialog() {
        PaperDialog(this, canvas.paper, canvas.paperColor) { p, c -> canvas.paper = p; canvas.paperColor = c; metaDirty = true; scheduleAutosave() }.show()
    }

    /** The ⋮ menu. Toggles are saved, so they match the settings screen and survive a restart. */
    private fun showMoreMenu(anchor: View) {
        val p = Prefs(this)
        showMenu(anchor, listOf(
            MenuItem("שינוי שם…", glyph = Glyph.EDIT) { renameDialog() },
            MenuItem("תבנית נייר…", glyph = Glyph.PAPER) { showPaperDialog() },
            MenuItem("צורות בהחזקת העט", glyph = Glyph.SHAPES, checked = p.snapLines, separatorBefore = true) { p.snapLines = !p.snapLines; applyPrefs() },
            MenuItem("חזרה אוטומטית מהמחק", glyph = Glyph.ERASER, checked = p.autoDeselectEraser) { p.autoDeselectEraser = !p.autoDeselectEraser; applyPrefs() },
            MenuItem("אצבע כותבת", glyph = Glyph.FINGER, checked = p.fingerDraws) { p.fingerDraws = !p.fingerDraws; applyPrefs() },
            MenuItem("סרגל כלים קבוע", glyph = Glyph.TOOLBAR, checked = p.dockedToolbar) { p.dockedToolbar = !p.dockedToolbar; applyPrefs() },
            MenuItem("הגדרות…", glyph = Glyph.SETTINGS, separatorBefore = true) { startActivity(android.content.Intent(this, SettingsActivity::class.java)) },
            MenuItem("נתוני עט", glyph = Glyph.PULSE, checked = showDiag) { showDiag = !showDiag; renderDiag() },
        ), minWidthDp = 240)
    }

    private fun renderDiag() {
        diag.visibility = if (showDiag) View.VISIBLE else View.GONE
        if (!showDiag) return
        val refreshHz = display?.refreshRate?.toInt() ?: 0
        diag.text = buildString {
            appendLine("קלט: " + canvas.diagTool + "   לחץ: " + "%.2f".format(canvas.diagPressure))
            appendLine("דגימה: " + (if (canvas.diagHz > 0) "${canvas.diagHz} Hz" else "—") + "   מסך: $refreshHz Hz")
            append("השהיה מוערכת: " + (if (canvas.diagLatencyMs > 0) "%.1f ms".format(canvas.diagLatencyMs) else "—") +
                "   מגעי יד שנחסמו: " + canvas.diagBlocked)
        }
    }

    // ================= updates =================
    private fun checkForUpdate(manual: Boolean) {
        Updater.check { rel ->
            pending = rel
            if (rel != null) {
                updateChip.text = "עדכון זמין · גרסה " + rel.versionCode
                updateChip.visibility = View.VISIBLE
            } else {
                updateChip.visibility = View.GONE
                if (manual) Toast.makeText(this, "יש לך את הגרסה האחרונה (" + BuildConfig.VERSION_CODE + ")", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun installUpdate() {
        val rel = pending ?: return
        save()   // installing replaces the running app
        Updater.install(this, rel) { msg -> updateChip.text = msg }
    }
}
