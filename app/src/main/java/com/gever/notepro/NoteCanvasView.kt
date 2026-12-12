@file:OptIn(androidx.ink.authoring.ExperimentalLatencyDataApi::class)

package com.gever.notepro

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.FrameLayout
import android.widget.OverScroller
import androidx.ink.authoring.InProgressStrokeId
import androidx.ink.authoring.InProgressStrokesFinishedListener
import androidx.ink.authoring.InProgressStrokesView
import androidx.ink.authoring.latency.LatencyData
import androidx.ink.authoring.latency.LatencyDataCallback
import androidx.ink.brush.Brush
import androidx.ink.brush.InputToolType
import androidx.ink.brush.StockBrushes
import androidx.ink.geometry.ImmutableBox
import androidx.ink.geometry.ImmutableVec
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import androidx.input.motionprediction.MotionEventPredictor
import java.util.IdentityHashMap
import kotlin.math.floor
import kotlin.math.min

/**
 * The note surface: white pages stacked vertically on a grey desk.
 * Pen writes; fingers scroll (one finger) and zoom (pinch). Strokes are stored in "world" units:
 * a page is PAGE_W x PAGE_H world units, independent of screen size and zoom.
 */
class NoteCanvasView(ctx: Context) : FrameLayout(ctx) {

    enum class Tool { PEN, FOUNTAIN, PENCIL, HIGHLIGHTER, ERASER, LASSO }
    enum class LassoMode { FREEFORM, RECT }
    enum class Paper { LINED, GRID, DOTS, BLANK }
    /** WHOLE removes touched strokes; PARTIAL cuts them, the remaining pieces stay normal strokes. */
    enum class EraserMode { WHOLE, PARTIAL }

    companion object {
        const val PAGE_W = 1000f
        const val PAGE_H = 1414f          // A4 proportions
        const val GAP = 36f               // grey space between pages
        const val RULE = 34f              // line / grid spacing
        private const val DESK = BG
        /** How long the pen must rest before a stroke snaps to a shape. */
        private const val HOLD_MS = 420L
        /** A pen resting this long on a handle / selected item grabs it; moving sooner just writes. */
        private const val GRAB_MS = 300L
        private const val NO_DRAG = -1
        private const val BODY = -2
        private const val ROTATE = -3
        /** The blue "add a connected copy" arrows: ADD_0 - side (0 right, 1 bottom, 2 left, 3 top). */
        private const val ADD_0 = -10
    }

    // ---- settings driven by the toolbar ----
    var tool = Tool.PEN
        set(v) { field = v; exitEdit(); deselectItem(); lineTool = null }
    /** The line / arrow tool: while set, a pen drag draws this kind of line from point to point. */
    var lineTool: LineShape? = null
    var penColor = 0xFF1F1F24.toInt()
    var penSize = 4f
    var hlColor = 0x66FFE14D
    var hlSize = 28f
    var usePressure = true
    var usePrediction = true
    var fingerDraws = false
    var paper = Paper.LINED
        set(v) { field = v; layer.invalidate() }
    var paperColor = Color.WHITE
        set(v) { field = v; layer.invalidate() }
    /** Per-page picture cache for smooth scrolling (⋮ menu can switch it off). */
    var pageCacheOn = true
        set(v) { field = v; if (!v) layer.clearCache(); layer.invalidate() }
    var eraserMode = EraserMode.WHOLE
    /** Eraser radius in screen dp (independent of zoom). */
    var eraserRadiusDp = 12f
    /** Screen y where the first page's top edge sits when scrolled to the start (below the toolbar). */
    var topInset = 0f
        set(v) {
            val atStart = width == 0 || ty >= maxTy() - 1f
            field = v
            if (atStart) ty = maxTy()
            if (width > 0) clampAndApply()
        }
    /** Screen pixels kept free on each side at the fit zoom (room for the side rail). */
    var sideInset = 16f
    var onHistoryChanged: (() -> Unit)? = null
    /** (current page, page count), 1-based. */
    var onPageChanged: ((Int, Int) -> Unit)? = null
    /** Called when an eraser stroke ends; true if it came from the eraser tool (not the pen button). */
    var onEraseEnded: ((Boolean) -> Unit)? = null
    /** A finger rested on the page (screen point): offers "paste". */
    var onLongPressAt: ((Float, Float) -> Unit)? = null

    // ---- document ----
    private val strokes = mutableListOf<Stroke>()
    private val bounds = IdentityHashMap<Stroke, RectF>()
    var pages = 1; private set
    /** Bookmarked pages (0-based). */
    val bookmarks = sortedSetOf<Int>()
    /** Pages whose background is a page of an imported PDF (lecture slides). */
    private val pdfBg = HashMap<Int, PdfBg>()
    private val pdf = PdfBackgrounds({ mediaDir }) { layer.invalidate() }

    private sealed class Act {
        class Add(val s: Stroke) : Act()
        /** An eraser pass or page operation: strokes removed (with their old index) and strokes added. */
        class Edit(val removed: List<Pair<Stroke, Int>>, val added: List<Stroke>,
                   val pagesBefore: Int = -1, val pagesAfter: Int = -1,
                   val marksBefore: Set<Int>? = null, val marksAfter: Set<Int>? = null,
                   val bgBefore: Map<Int, PdfBg>? = null, val bgAfter: Map<Int, PdfBg>? = null,
                   /** true = [removed] is a removal log (each index as it was at that moment, e.g. an eraser pass);
                    *  false = original indices, restored in ascending order. */
                   val log: Boolean = false) : Act()
        /** A change to the page items (pictures, stickers, notes): the whole list before and after. */
        class Items(val before: List<PageItem>, val after: List<PageItem>) : Act()
        /** The drawing order of the strokes changed (layer order): the whole list before and after. */
        class Order(val before: List<Stroke>, val after: List<Stroke>) : Act()
        /** Several changes made by one action (e.g. moving a lasso selection of ink and pictures). */
        class Group(val acts: List<Act>) : Act()
    }
    private val undoS = ArrayDeque<Act>()
    private val redoS = ArrayDeque<Act>()
    val canUndo get() = undoS.isNotEmpty()
    val canRedo get() = redoS.isNotEmpty()

    // ---- view transform: screen = world * s + (tx, ty) ----
    private val d = resources.displayMetrics.density
    private var s = 1f; private var tx = 0f; private var ty = 0f
    private var fitScale = 1f
    private val m = Matrix(); private val inv = Matrix()
    private val identity = Matrix()

    // ---- children ----
    private val layer = PaperLayer(ctx)
    private val cursor = EraserCursor(ctx)
    val ink = InProgressStrokesView(ctx)
    private val predictor = MotionEventPredictor.newInstance(ink)

    // ---- input state ----
    private var penPointer = -1
    private var currentId: InProgressStrokeId? = null
    private var erasing = false
    private var eraseFromTool = false
    private val erasedNow = mutableListOf<Pair<Stroke, Int>>()
    private val addedNow = mutableListOf<Stroke>()
    private var gesturing = false

    // ---- diagnostics ----
    var diagPressure = 0f; private set
    var diagTool = "—"; private set
    var diagHz = 0; private set
    @Volatile var diagLatencyMs = 0.0; private set
    var diagBlocked = 0; private set
    private var strokeStart = 0L; private var samples = 0

    init {
        setBackgroundColor(DESK)
        addView(layer, LayoutParams(-1, -1))
        addView(ink, LayoutParams(-1, -1))
        addView(cursor, LayoutParams(-1, -1))
        ink.addFinishedStrokesListener(object : InProgressStrokesFinishedListener {
            override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
                for (st in strokes.values) commit(st)
                layer.invalidate()
                ink.removeFinishedStrokes(strokes.keys)
            }
        })
        // Latency hook isn't exposed to Kotlin in Ink 1.0.0; set it reflectively, ignore if missing.
        try {
            val cb = object : LatencyDataCallback {
                override fun onLatencyData(data: LatencyData) {
                    val ms = (data.estimatedPixelPresentationTime - data.osDetectsEvent) / 1e6
                    if (ms > 0 && ms < 500) diagLatencyMs = if (diagLatencyMs == 0.0) ms else diagLatencyMs * 0.95 + ms * 0.05
                }
            }
            InProgressStrokesView::class.java.getMethod("setLatencyDataCallback", LatencyDataCallback::class.java).invoke(ink, cb)
        } catch (_: Throwable) {}
        ink.setOnTouchListener { _, e -> onInput(e) }
        ink.setOnHoverListener { _, e -> onHover(e); false }
    }

    // ---- eraser cursor (owner, 2026-12-07): a white dot with a thin black outline, the eraser's real size ----
    private inner class EraserCursor(ctx: Context) : View(ctx) {
        var cx = 0f; var cy = 0f; var on = false
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6FFFFFF.toInt() }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.BLACK; strokeWidth = 0.8f * resources.displayMetrics.density }
        init { isClickable = false; isFocusable = false }
        override fun onDraw(c: Canvas) {
            if (!on) return
            val r = eraserRadiusDp * resources.displayMetrics.density
            c.drawCircle(cx, cy, r, fill); c.drawCircle(cx, cy, r, edge)
        }
    }

    private fun showEraserAt(x: Float, y: Float) { cursor.cx = x; cursor.cy = y; cursor.on = true; cursor.invalidate() }
    private fun hideEraser() { if (cursor.on) { cursor.on = false; cursor.invalidate() } }

    /** S Pen hovering: show the eraser dot when the eraser tool is on or the side button is held. */
    private fun onHover(e: MotionEvent) {
        val type = e.getToolType(0)
        if (type != MotionEvent.TOOL_TYPE_STYLUS && type != MotionEvent.TOOL_TYPE_ERASER) return
        val button = type == MotionEvent.TOOL_TYPE_ERASER || (e.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
        when (e.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> if (tool == Tool.ERASER || button) showEraserAt(e.x, e.y) else hideEraser()
            MotionEvent.ACTION_HOVER_EXIT -> hideEraser()
        }
    }

    // ================= geometry =================
    private fun pageTop(i: Int) = GAP + i * (PAGE_H + GAP)
    /** Largest allowed ty: the first page's top edge exactly at [topInset]. */
    private fun maxTy() = topInset - GAP * s
    private fun docHeight() = GAP + pages * (PAGE_H + GAP)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w == 0) return
        val worldTop = if (oldw == 0) 0f else (0f - ty) / s
        val rel = if (oldw == 0) 1f else s / fitScale          // keep the user's zoom when the view only resizes
        val pageScreenW = min(w - 2 * sideInset, 980 * d)
        fitScale = pageScreenW / PAGE_W
        s = fitScale * rel
        tx = (w - PAGE_W * s) / 2f
        ty = if (oldw == 0) maxTy() else -worldTop * s
        clampAndApply()
        if (oldw == 0) pendingView?.let { pendingView = null; applyViewState(it) }
    }

    // ---- reopen where the note was left (owner, 2026-12-12) ----
    private var pendingView: String? = null

    /** "zoom,worldX,worldY": the zoom relative to fit and the page point at the screen's top-left corner. */
    fun viewState(): String = "${s / fitScale},${-tx / s},${-ty / s}"

    /** Restores [viewState]; before the first layout it waits for the size. */
    fun restoreViewState(v: String?) {
        if (v.isNullOrEmpty()) return
        if (width == 0 || fitScale == 0f) { pendingView = v; return }
        applyViewState(v)
    }

    private fun applyViewState(v: String) {
        val p = v.split(',').mapNotNull { it.toFloatOrNull() }
        if (p.size != 3) return
        s = fitScale * p[0].coerceIn(0.5f, 5f)
        tx = -p[1] * s; ty = -p[2] * s
        clampAndApply(); layer.invalidate()
    }

    private fun clampAndApply() {
        val w = width.toFloat(); val h = height.toFloat()
        val docW = PAGE_W * s; val docH = docHeight() * s; val pad = 16 * d
        tx = if (docW <= w) (w - docW) / 2f else tx.coerceIn(w - docW - pad, pad)
        val top = maxTy()
        ty = if (docH <= h - top) top else ty.coerceIn(h - docH, top)
        m.setScale(s, s); m.postTranslate(tx, ty); m.invert(inv)
        layer.invalidate()
        reportPage()
        if (!selEmpty() && drag == Drag.NONE) notifySelection()
        if (selItem != null) notifyItem()
    }

    private var lastReported = -1L
    private fun reportPage() {
        val centerWorld = (height / 2f - ty) / s
        val cur = (floor((centerWorld - GAP / 2) / (PAGE_H + GAP)).toInt() + 1).coerceIn(1, pages)
        val key = cur.toLong() shl 32 or pages.toLong()
        if (key != lastReported) { lastReported = key; onPageChanged?.invoke(cur, pages) }
    }

    private fun toWorld(x: Float, y: Float): FloatArray = floatArrayOf(x, y).also { inv.mapPoints(it) }

    // ================= input =================
    private fun isPen(toolType: Int) = toolType == MotionEvent.TOOL_TYPE_STYLUS ||
        toolType == MotionEvent.TOOL_TYPE_ERASER || toolType == MotionEvent.TOOL_TYPE_MOUSE ||
        (fingerDraws && toolType == MotionEvent.TOOL_TYPE_FINGER)

    private fun brush(): Brush = when (tool) {
        Tool.HIGHLIGHTER -> Brush.createWithColorIntArgb(Families.of(Families.hlCode(hlTip, hlAngle, hlStab)), hlColor, hlSize, 0.1f)
        Tool.FOUNTAIN -> Brush.createWithColorIntArgb(Families.of(Families.fountainCode(pressAmount, fountainAngle)), penColor, penSize, 0.05f)
        Tool.PENCIL -> Brush.createWithColorIntArgb(Families.of(Families.K_PENCIL), penColor, penSize, 0.05f)
        else -> {
            val type = if (penType == PenType.PRESSURE && !usePressure) PenType.MARKER else penType
            // Rainbow turns the hue along the stroke, which needs a saturated start colour (black has no hue).
            val color = if (penEffect == PenEffect.RAINBOW) 0xFFE53935.toInt() else penColor
            Brush.createWithColorIntArgb(Families.of(Families.penCode(type, penEffect, stabilization, pressAmount)), color, penSize, 0.05f)
        }
    }

    // Regular pen style (the pen's style popover).
    var penType = PenType.PRESSURE
    var penEffect = PenEffect.NONE
    /** 0..10 = stabilization 0.0..1.0 (input smoothing). */
    var stabilization = 0

    // Highlighter style (the highlighter's style popover).
    var hlTip = HlTip.SLANTED
    /** Slant of the SLANTED tip, −60..60 degrees. */
    var hlAngle = Families.HL_DEFAULT_ANGLE
    /** 0..10, like the pen's stabilization. */
    var hlStab = 0

    // ---- eyedropper: the next touch on the page reports the colour of the ink under it ----
    /** Called with the colour under the touch, or null when the touch hit no ink. */
    var onColorPicked: ((Int?) -> Unit)? = null
    private var picking = false
    private var pickSwallow = false
    fun startColorPick() { picking = true }

    private fun colorAt(sx: Float, sy: Float): Int? {
        val p = toWorld(sx, sy)
        val r = 8 * d / s
        val box = ImmutableBox.fromCenterAndDimensions(ImmutableVec(p[0], p[1]), 2 * r, 2 * r)
        for (k in strokes.indices.reversed()) {
            val st = strokes[k]; val b = boundsOf(st)
            if (p[0] < b.left - r || p[0] > b.right + r || p[1] < b.top - r || p[1] > b.bottom + r) continue
            if (st.shape.computeCoverageIsGreaterThan(box, 0f)) return st.brush.colorIntArgb or 0xFF000000.toInt()
        }
        return null
    }
    /** Draw, rest the pen ~0.4 s: the stroke turns into a straight line or a perfect shape while the pen is still down. */
    var snapLines = true
    /** How much the width follows the pressure (pen and fountain pen): 0..10, -1 = the default pressure pen. */
    var pressAmount = -1
    /** Fountain nib slant, −60..+60 (0 = upright, + = top leans right); −45 = the original nib. */
    var fountainAngle = Families.FOUNTAIN_DEFAULT_ANGLE
    /** Highlighter: resting the pen straightens the stroke (owner, 2026-12-12). */
    var hlStraighten = true

    private fun onInput(e: MotionEvent): Boolean {
        val action = e.actionMasked
        // The pen touching the page stops a running fling at once (owner, lessons 2026-12-12 #8, like Notability):
        // a finger already did, the pen did not, so the page kept scrolling under fresh ink.
        if ((action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) &&
            isPen(e.getToolType(e.actionIndex)) && !scroller.isFinished) {
            scroller.forceFinished(true); removeCallbacks(flingStep)
        }
        if (picking && action == MotionEvent.ACTION_DOWN) {
            picking = false; pickSwallow = true
            onColorPicked?.invoke(colorAt(e.x, e.y))
            return true
        }
        if (pickSwallow) {   // the rest of the eyedropper touch must not draw or scroll
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) pickSwallow = false
            return true
        }
        // The pen (not a finger) on a handle or a selected item (owner's rule, lessons 2026-12): the button or the
        // eraser always erases; an ink tool writes, and grabs the handle only if the pen rests there GRAB_MS.
        if (action == MotionEvent.ACTION_DOWN && penPointer == -1 && !gesturing && dragStroke == null && iDrag == IDrag.NONE) {
            val type = e.getToolType(0)
            if (type != MotionEvent.TOOL_TYPE_FINGER && isPen(type)) {
                val button = type == MotionEvent.TOOL_TYPE_ERASER || (e.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
                if (button || tool == Tool.ERASER) { exitEdit(); deselectItem() }
                else if (isInkTool()) {
                    // Right on a handle dot (owner, 2026-12-08, like Notability): the pen grabs it at once.
                    val near = if (editShape != null) hitTest(e.x, e.y, 18 * d) else NO_DRAG
                    if (near <= ADD_0) { addConnected(ADD_0 - near); pickSwallow = true; return true }   // a button: no delay
                    val nearItem = if (near == NO_DRAG && selItem != null) itemHit(e.x, e.y, 18 * d) else IDrag.NONE
                    // Something picked on purpose (finger tap, lasso, paste ...): the pen moves it at once (owner, 2026-12-08).
                    if ((near != NO_DRAG && (near != BODY || shapePicked)) || nearItem == IDrag.CORNER || nearItem == IDrag.EDGE ||
                        nearItem == IDrag.ROTATE || (nearItem == IDrag.MOVE && itemPicked)) {
                        if (near != NO_DRAG && near != BODY) { editPointer = e.getPointerId(0); editBegin(near, e.x, e.y) }
                        else beginItemDrag(nearItem, e.getPointerId(0), e.x, e.y)
                        return true
                    }
                    // Near a handle, on the outline or inside a selected item: write, unless the pen rests (GRAB_MS).
                    val eh = if (editShape != null) hitTest(e.x, e.y) else NO_DRAG
                    val ih = if (eh == NO_DRAG && selItem != null) itemHit(e.x, e.y) else IDrag.NONE
                    if (eh != NO_DRAG || ih != IDrag.NONE) {
                        startPen(e, 0, type)
                        grabEdit = eh; grabItem = ih; grabX = e.x; grabY = e.y; grabPending = true
                        removeCallbacks(grabCheck); postDelayed(grabCheck, GRAB_MS)
                        return true
                    }
                }
            }
        }
        // A shape showing handles: touches on a handle / its outline edit it; anything else hides them.
        // Pictures, stickers and notes: drag the selected one; the selection tool picks them up.
        if (penPointer == -1 && !gesturing && handleItemTouch(e)) return true
        if ((editShape != null || dragStroke != null) && penPointer == -1 && handleEditTouch(e)) return true
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            val idx = e.actionIndex
            val type = e.getToolType(idx)
            if (isPen(type)) {
                if (penPointer != -1) return true
                if (gesturing) cancelGesture(e)
                startPen(e, idx, type)
                return true
            }
            if (penPointer != -1) { diagBlocked++; return true }   // palm while writing
            if (!gesturing) { tapStart = e.eventTime; tapMaxPointers = 0; tapMoved = false; tapX = e.getX(idx); tapY = e.getY(idx) }
            gesturing = true
            scroller.forceFinished(true)
        }

        if (penPointer != -1) { penEvent(e); return true }

        if (gesturing) {
            tapMaxPointers = maxOf(tapMaxPointers, e.pointerCount)
            if (action == MotionEvent.ACTION_MOVE && kotlin.math.hypot(e.getX(0) - tapX, e.getY(0) - tapY) > 18 * d) tapMoved = true
            scaleDetector.onTouchEvent(e)
            gestureDetector.onTouchEvent(e)
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                gesturing = false
                if (action == MotionEvent.ACTION_UP && !tapMoved && e.eventTime - tapStart < 350) {
                    if (tapMaxPointers == 1) oneFingerTap(e.eventTime)
                    else if (tapGestures && tapMaxPointers == 2) undo() else if (tapGestures && tapMaxPointers == 3) redo()
                }
            }
        }
        return true
    }

    /** Two-finger tap = undo, three-finger tap = redo. */
    var tapGestures = true
    /** One-finger double tap (owner, 2026-12-12): called with the tap point; null = off. */
    var onFingerDoubleTap: (() -> Unit)? = null
    /** A tap with the lasso on an empty spot, nothing selected before it: offers "paste" there. */
    var onEmptyLassoTap: ((Float, Float) -> Unit)? = null
    private var lastTapAt = 0L; private var lastTapX = 0f; private var lastTapY = 0f
    private var pendingEmptyTap: Runnable? = null

    private fun oneFingerTap(time: Long) {
        val dbl = onFingerDoubleTap != null && time - lastTapAt < 320 && kotlin.math.hypot(tapX - lastTapX, tapY - lastTapY) < 48 * d
        if (dbl) {
            lastTapAt = 0L
            pendingEmptyTap?.let { removeCallbacks(it) }; pendingEmptyTap = null
            onFingerDoubleTap?.invoke(); return
        }
        lastTapAt = time; lastTapX = tapX; lastTapY = tapY
        val hadSel = !selEmpty()
        if (selectShapeAt(tapX, tapY)) return                    // tap a shape = show its handles
        if (selectItemAt(tapX, tapY)) return
        if (tool == Tool.LASSO && !hadSel) {
            val x = tapX; val y = tapY
            val r = Runnable { pendingEmptyTap = null; onEmptyLassoTap?.invoke(x, y) }
            pendingEmptyTap = r
            postDelayed(r, if (onFingerDoubleTap != null) 330L else 0L)   // wait: it may be the first half of a double tap
        } else if (tool == Tool.LASSO && hadSel) clearSelection()
    }
    private var tapStart = 0L; private var tapMaxPointers = 0; private var tapMoved = false
    private var tapX = 0f; private var tapY = 0f

    // ---- pending grab: pen down on a handle / selected item ----
    private var grabPending = false
    private var grabEdit = NO_DRAG
    private var grabItem = IDrag.NONE
    private var grabX = 0f; private var grabY = 0f
    private val grabCheck = Runnable { grabNow() }

    private fun cancelGrab() { grabPending = false; removeCallbacks(grabCheck) }

    /** The pen rested on the handle: drop the stroke just started and drag the handle / item instead. */
    private fun grabNow() {
        if (!grabPending) return
        grabPending = false
        if (penPointer == -1 || live != null || erasing || lassoActive) return
        removeCallbacks(holdCheck)
        currentId?.let { ink.cancelStroke(it) }; currentId = null
        livePts.clear(); livePress.clear()
        val p = penPointer; penPointer = -1
        if (grabEdit != NO_DRAG) { editPointer = p; editBegin(grabEdit, grabX, grabY) }
        else beginItemDrag(grabItem, p, grabX, grabY)
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        layer.invalidate()
    }

    private fun startPen(e: MotionEvent, idx: Int, type: Int) {
        penPointer = e.getPointerId(idx)
        ink.requestUnbufferedDispatch(e)
        diagTool = toolName(type)
        strokeStart = e.eventTime; samples = 1
        val button = type == MotionEvent.TOOL_TYPE_ERASER || (e.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
        if (!button && (tool == Tool.LASSO || (tool != Tool.ERASER && onSelection(e.getX(idx), e.getY(idx))))) {
            lassoActive = true; lassoDown(e.getX(idx), e.getY(idx)); return
        }
        if (!selEmpty()) clearSelection()          // writing / erasing elsewhere ends the selection
        freeAfterSnap = false; snapLine = false
        erasing = tool == Tool.ERASER || button
        eraseFromTool = tool == Tool.ERASER && !button
        val lt = lineTool
        if (!erasing && lt != null) {      // line tool: drag the new line's end until the pen lifts
            val w = toWorld(e.getX(idx), e.getY(idx))
            val sh = lt.copy() as LineShape
            sh.id = Shape.newId(); sh.x1 = w[0]; sh.y1 = w[1]; sh.x2 = w[0]; sh.y2 = w[1]
            strokeBrush = brush(); livePressure = 0.6f
            live = sh; dragH = 1; dragOffX = 0f; dragOffY = 0f
            targets = collectTargets(null)
            return
        }
        if (erasing) { erasedNow.clear(); addedNow.clear(); showEraserAt(e.getX(idx), e.getY(idx)); eraseAt(e.getX(idx), e.getY(idx)) }
        else {
            predictor.record(e)
            val b = brush(); strokeBrush = b
            currentId = ink.startStroke(e, penPointer, b, Matrix(inv), identity)
            livePts.clear(); livePress.clear(); addLive(e.getX(idx), e.getY(idx), e.getPressure(idx))
            armHold(e.getX(idx), e.getY(idx))
        }
    }

    private fun penEvent(e: MotionEvent) {
        if (lassoActive) {
            val idx = e.findPointerIndex(penPointer)
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> if (idx >= 0) {
                    for (h in 0 until e.historySize) lassoMove(e.getHistoricalX(idx, h), e.getHistoricalY(idx, h))
                    lassoMove(e.getX(idx), e.getY(idx))
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                    if (e.actionMasked == MotionEvent.ACTION_CANCEL || e.getPointerId(e.actionIndex) == penPointer) {
                        lassoUp(); lassoActive = false; penPointer = -1
                    }
                }
            }
            return
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val idx = e.findPointerIndex(penPointer)
                if (idx < 0) return
                diagPressure = e.getPressure(idx)
                samples += e.historySize + 1
                val dt = e.eventTime - strokeStart
                if (dt > 80) diagHz = (samples * 1000L / dt).toInt()
                if (erasing) {
                    for (h in 0 until e.historySize) eraseAt(e.getHistoricalX(idx, h), e.getHistoricalY(idx, h))
                    eraseAt(e.getX(idx), e.getY(idx))
                    showEraserAt(e.getX(idx), e.getY(idx))
                } else if (live != null) {
                    for (h in 0 until e.historySize) addLive(e.getHistoricalX(idx, h), e.getHistoricalY(idx, h), e.getHistoricalPressure(idx, h))
                    addLive(e.getX(idx), e.getY(idx), e.getPressure(idx))
                    if (snapLine && leftCorner(e.getX(idx), e.getY(idx))) unsnap(e.getX(idx), e.getY(idx))
                    else liveMove(e.getX(idx), e.getY(idx))          // snapped: the pen now shapes the shape
                } else if (freeAfterSnap) {
                    // A corner pause had snapped the first side: the pen went on drawing, so this is ink again.
                    for (h in 0 until e.historySize) addLive(e.getHistoricalX(idx, h), e.getHistoricalY(idx, h), e.getHistoricalPressure(idx, h))
                    addLive(e.getX(idx), e.getY(idx), e.getPressure(idx))
                    preview = rawStroke(); layer.invalidate()
                    if (kotlin.math.hypot(e.getX(idx) - holdX, e.getY(idx) - holdY) > 6 * d) armHold(e.getX(idx), e.getY(idx))
                } else {
                    val id = currentId ?: return
                    if (grabPending && kotlin.math.hypot(e.getX(idx) - grabX, e.getY(idx) - grabY) > 6 * d) {
                        cancelGrab(); exitEdit(); deselectItem()      // the pen moved on: it is writing, hide the handles
                    }
                    for (h in 0 until e.historySize) addLive(e.getHistoricalX(idx, h), e.getHistoricalY(idx, h), e.getHistoricalPressure(idx, h))
                    addLive(e.getX(idx), e.getY(idx), e.getPressure(idx))
                    // Restart the "pen is resting" timer whenever the pen really moves.
                    if (kotlin.math.hypot(e.getX(idx) - holdX, e.getY(idx) - holdY) > 6 * d) armHold(e.getX(idx), e.getY(idx))
                    predictor.record(e)
                    val predicted = if (usePrediction) predictor.predict() else null
                    try { ink.addToStroke(e, penPointer, id, predicted) } finally { predicted?.recycle() }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (e.getPointerId(e.actionIndex) == penPointer)
                    endPen(e, canceled = (e.flags and MotionEvent.FLAG_CANCELED) != 0)
            }
            MotionEvent.ACTION_CANCEL -> endPen(e, canceled = true)
        }
    }

    private fun endPen(e: MotionEvent, canceled: Boolean) {
        removeCallbacks(holdCheck)
        // A short tap on a handle neither grabs nor leaves a dot; the handles stay.
        val cancel = canceled || grabPending
        cancelGrab()
        if (freeAfterSnap) {
            freeAfterSnap = false; snapLine = false
            val st = if (canceled) null else rawStroke()
            preview = null
            if (st != null) { strokes.add(st); growPagesFor(listOf(st)); push(Act.Add(st)) }
            currentId = null; penPointer = -1; layer.invalidate()
            return
        }
        if (live != null) {
            snapLine = false
            if (canceled) cancelLive() else commitLive()
            currentId = null; penPointer = -1
            return
        }
        if (erasing) {
            if (erasedNow.isNotEmpty() || addedNow.isNotEmpty()) push(Act.Edit(erasedNow.toList(), addedNow.toList(), log = true))
            erasedNow.clear(); addedNow.clear(); erasing = false
            hideEraser()
            onEraseEnded?.invoke(eraseFromTool)
        } else currentId?.let { id ->
            if (cancel) ink.cancelStroke(id, e) else { predictor.record(e); ink.finishStroke(e, penPointer, id) }
        }
        currentId = null; penPointer = -1
    }

    private fun toolName(t: Int) = when (t) {
        MotionEvent.TOOL_TYPE_STYLUS -> "עט"
        MotionEvent.TOOL_TYPE_ERASER -> "קצה מחק"
        MotionEvent.TOOL_TYPE_FINGER -> "אצבע"
        MotionEvent.TOOL_TYPE_MOUSE -> "עכבר"
        else -> "לא ידוע"
    }

    // ---- finger gestures: scroll, fling, pinch-zoom ----
    private val scroller = OverScroller(ctx)
    private val flingStep = object : Runnable {
        override fun run() {
            if (scroller.computeScrollOffset()) {
                tx = scroller.currX.toFloat(); ty = scroller.currY.toFloat()
                clampAndApply(); postOnAnimation(this)
            }
        }
    }
    private val gestureDetector = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onLongPress(e: MotionEvent) { if (!scaleDetector.isInProgress) onLongPressAt?.invoke(e.x, e.y) }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            tx -= dx; ty -= dy; clampAndApply(); return true
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (scaleDetector.isInProgress) return false
            val w = width; val h = height
            val docW = (PAGE_W * s).toInt(); val docH = (docHeight() * s).toInt(); val pad = (16 * d).toInt()
            val minX = if (docW <= w) tx.toInt() else w - docW - pad
            val maxX = if (docW <= w) tx.toInt() else pad
            val maxY = maxTy().toInt()
            val minY = if (docH <= h - maxY) maxY else h - docH
            scroller.fling(tx.toInt(), ty.toInt(), vx.toInt(), vy.toInt(), minX, maxX, minY, maxY)
            postOnAnimation(flingStep)
            return true
        }
    })
    private val scaleDetector = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(det: ScaleGestureDetector): Boolean {
            val ns = (s * det.scaleFactor).coerceIn(fitScale * 0.5f, fitScale * 5f)
            val f = ns / s
            tx = det.focusX - (det.focusX - tx) * f
            ty = det.focusY - (det.focusY - ty) * f
            s = ns; clampAndApply(); return true
        }
    })

    private fun cancelGesture(e: MotionEvent) {
        val c = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }
        scaleDetector.onTouchEvent(c); gestureDetector.onTouchEvent(c); c.recycle()
        scroller.forceFinished(true); gesturing = false
    }

    // ================= document edits =================
    private fun boundsOf(st: Stroke): RectF = bounds.getOrPut(st) {
        val b = st.shape.computeBoundingBox()
        if (b == null) RectF() else RectF(b.xMin, b.yMin, b.xMax, b.yMax)
    }

    private fun commit(raw: Stroke) {
        val st = raw
        strokes.add(st)
        val b = boundsOf(st)
        val lastPageTouched = floor((b.bottom - GAP) / (PAGE_H + GAP)).toInt()
        if (lastPageTouched >= pages - 1) { pages = lastPageTouched + 2; clampAndApply() }
        push(Act.Add(st))
    }

    private fun eraseAt(x: Float, y: Float) {
        val p = toWorld(x, y)
        val r = eraserRadiusDp * d / s
        val box = ImmutableBox.fromCenterAndDimensions(ImmutableVec(p[0], p[1]), 2 * r, 2 * r)
        val partial = eraserMode == EraserMode.PARTIAL && eraseFromTool
        var changed = false
        fun hits(st: Stroke): Boolean {
            val b = boundsOf(st)
            if (p[0] < b.left - r || p[0] > b.right + r || p[1] < b.top - r || p[1] > b.bottom + r) return false
            return st.shape.computeCoverageIsGreaterThan(box, 0f)
        }
        // Where a highlight lies over handwriting, the eraser takes the highlight first (owner, round 5).
        val hlOnly = strokes.any { Families.isHighlighter(it.brush.family) && hits(it) }
        for (k in strokes.indices.reversed()) {
            val st = strokes[k]
            if (hlOnly && !Families.isHighlighter(st.brush.family)) continue
            if (st in lockedStrokes) continue             // locked ink cannot be erased
            if (!hits(st)) continue
            val pieces = if (partial) cut(st, p[0], p[1], r) else emptyList()
            if (partial && pieces.size == 1 && pieces[0] === st) continue   // no input point inside: nothing to cut
            strokes.removeAt(k)
            // A piece created earlier in this same pass just disappears; otherwise remember the original.
            if (!addedNow.remove(st)) erasedNow.add(st to k)
            for ((j, piece) in pieces.withIndex()) { strokes.add(k + j, piece); addedNow.add(piece) }
            changed = true
        }
        if (changed) layer.invalidate()
    }

    /** Splits a stroke into the runs of input points that lie outside the eraser circle. */
    private fun cut(st: Stroke, cx: Float, cy: Float, r: Float): List<Stroke> {
        val inputs = st.inputs
        val n = inputs.size
        val pt = StrokeInput()
        val runs = mutableListOf<MutableStrokeInputBatch>()
        var cur: MutableStrokeInputBatch? = null
        var removedAny = false
        val r2 = r * r
        for (i in 0 until n) {
            inputs.populate(i, pt)
            val dx = pt.x - cx; val dy = pt.y - cy
            if (dx * dx + dy * dy <= r2) { removedAny = true; cur = null; continue }
            val batch = cur ?: MutableStrokeInputBatch().also { runs.add(it); cur = it }
            batch.add(pt)
        }
        if (!removedAny) return listOf(st)
        return runs.filter { it.size >= 2 }.map { Stroke(st.brush, it.toImmutable()) }
    }

    private fun push(a: Act) {
        // Connectors follow the shapes they join, in the same undo step.
        val ch = rerouteConnectors()
        val act = if (ch.isEmpty()) a else Act.Group(listOf(a, connEdit(ch.map { it.first to it.second })))
        undoS.addLast(act); redoS.clear(); dirty = true; lastMergeKey = null; onHistoryChanged?.invoke()
    }

    // ================= connectors (lessons round 3) =================
    /** Line style for new connectors (the line tool's kind and ends). Set by the activity. */
    var connectorStyle: () -> LineShape = { LineShape(0f, 0f, 0f, 0f, kind = LineKind.ELBOW, endEnd = LineEnd.ARROW) }

    /** An undo step that swaps connector strokes back: (index, stroke before). The strokes now at those indices are the "after". */
    private fun connEdit(before: List<Pair<Int, Stroke>>): Act.Edit {
        val sorted = before.sortedBy { it.first }
        return Act.Edit(sorted.map { it.second to it.first }, sorted.map { strokes[it.first] })
    }

    private fun anchor(sh: Shape, side: Int): FloatArray {
        val b = sh.bounds()
        return when (side) {
            0 -> floatArrayOf(b.right, b.centerY()); 1 -> floatArrayOf(b.centerX(), b.bottom)
            2 -> floatArrayOf(b.left, b.centerY()); else -> floatArrayOf(b.centerX(), b.top)
        }
    }

    private fun facing(dx: Float, dy: Float) =
        if (kotlin.math.abs(dx) >= kotlin.math.abs(dy)) (if (dx >= 0) 0 else 2) else (if (dy >= 0) 1 else 3)

    /** Puts the connector's attached ends on the facing sides of its shapes; a bent route becomes an elbow. */
    private fun route(c: LineShape, a: Shape?, b: Shape?) {
        val ca = a?.center() ?: floatArrayOf(c.x1, c.y1); val cb = b?.center() ?: floatArrayOf(c.x2, c.y2)
        val dx = cb[0] - ca[0]; val dy = cb[1] - ca[1]
        if (a != null) { c.fromSide = facing(dx, dy); val p = anchor(a, c.fromSide); c.x1 = p[0]; c.y1 = p[1] }
        if (b != null) { c.toSide = facing(-dx, -dy); val p = anchor(b, c.toSide); c.x2 = p[0]; c.y2 = p[1] }
        if (a != null && b != null && c.kind == LineKind.STRAIGHT &&
            kotlin.math.abs(c.x2 - c.x1) > 2f && kotlin.math.abs(c.y2 - c.y1) > 2f) c.kind = LineKind.ELBOW
    }

    /** Re-routes every connector whose shapes moved, in place. Returns (index, old stroke, new stroke). */
    private fun rerouteConnectors(): List<Triple<Int, Stroke, Stroke>> {
        var any = false
        val byId = HashMap<Long, Shape>()
        for (st in strokes) { val sh = shapes[st] ?: continue
            if (sh is LineShape) { if (sh.fromId != 0L || sh.toId != 0L) any = true } else if (sh.closed) byId[sh.id] = sh }
        if (!any) return emptyList()
        val out = ArrayList<Triple<Int, Stroke, Stroke>>()
        for (k in strokes.indices) {
            val st = strokes[k]; val c = shapes[st] as? LineShape ?: continue
            if (c.fromId == 0L && c.toId == 0L) continue
            val a = byId[c.fromId]; val b = byId[c.toId]
            if (a == null && b == null) continue
            val n = c.copy() as LineShape
            route(n, a, b)
            if (kotlin.math.abs(n.x1 - c.x1) < 0.01f && kotlin.math.abs(n.y1 - c.y1) < 0.01f && kotlin.math.abs(n.x2 - c.x2) < 0.01f &&
                kotlin.math.abs(n.y2 - c.y2) < 0.01f && n.kind == c.kind) continue
            val nst = strokeOf(n, st.brush, pressureOf(st)) ?: continue
            strokes[k] = nst; shapes[nst] = n.copy(); out += Triple(k, st, nst)
            if (editStroke === st) { editStroke = nst; editShape = n }
        }
        if (out.isNotEmpty()) growPagesFor(out.map { it.third })
        return out
    }

    /** Ends of [c] that sit on a closed shape get attached to it (a free end gets detached). */
    private fun attachEnds(c: LineShape, ends: IntArray) {
        for (e in ends) {
            val x = if (e == 0) c.x1 else c.x2; val y = if (e == 0) c.y1 else c.y2
            var hit: Shape? = null
            for (st in strokes.asReversed()) {
                val sh = shapes[st] ?: continue
                if (!sh.closed) continue
                val b = sh.bounds(); val pad = 14 * u
                if (x >= b.left - pad && x <= b.right + pad && y >= b.top - pad && y <= b.bottom + pad) { hit = sh; break }
            }
            if (e == 0) { c.fromId = hit?.id ?: 0L; if (hit == null) c.fromSide = -1 } else { c.toId = hit?.id ?: 0L; if (hit == null) c.toSide = -1 }
        }
    }

    /** Screen positions of the four blue "add connected copy" arrows (right, bottom, left, top). */
    private fun addArrows(sh: Shape): FloatArray {
        val r = RectF(sh.bounds()); m.mapRect(r)
        val g = 30 * d
        return floatArrayOf(r.right + g, r.centerY(), r.centerX(), r.bottom + 36 * d + 40 * d, r.left - g, r.centerY(), r.centerX(), r.top - g)
    }

    /** A copy of the shape that shows its handles, [side] of it, joined to it by a connector (a flow chart in two taps). */
    private fun addConnected(side: Int) {
        val st = editStroke ?: return; val sh = editShape ?: return
        val b = sh.bounds(); val gap = 90f
        val copy = sh.copy(); copy.id = Shape.newId()
        copy.translate(when (side) { 0 -> b.width() + gap; 2 -> -(b.width() + gap); else -> 0f },
            when (side) { 1 -> b.height() + gap; 3 -> -(b.height() + gap); else -> 0f })
        val nst = strokeOf(copy, st.brush, pressureOf(st)) ?: return
        val conn = connectorStyle().copy() as LineShape
        conn.id = Shape.newId(); conn.fromId = sh.id; conn.toId = copy.id; conn.head = 0f
        route(conn, sh, copy)
        val cst = strokeOf(conn, st.brush, pressureOf(st)) ?: return
        strokes.add(nst); strokes.add(cst); shapes[nst] = copy.copy(); shapes[cst] = conn.copy()
        growPagesFor(listOf(nst, cst)); push(Act.Edit(emptyList(), listOf(nst, cst)))
        bringIntoView(boundsOf(nst))
        editStroke = nst; editShape = copy
        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
        layer.invalidate()
    }

    // ================= persistence =================
    /** True when strokes changed since the last load / markSaved(). */
    var dirty = false; private set
    fun markSaved() { dirty = false }
    fun strokesSnapshot(): List<Stroke> = strokes.toList()

    fun load(list: List<Stroke>) {
        exitEdit(); strokes.clear(); bounds.clear(); undoS.clear(); redoS.clear(); shapes.clear(); pdfBg.clear()
        strokes.addAll(list)
        var lastPage = 0
        for (st in list) lastPage = maxOf(lastPage, floor((boundsOf(st).bottom - GAP) / (PAGE_H + GAP)).toInt())
        pages = lastPage + 2
        dirty = false
        if (width > 0) clampAndApply()
        layer.invalidate(); onHistoryChanged?.invoke()
    }

    /** Renders one page (paper + ink) into a small bitmap (library card, pages panel). */
    fun renderThumbnail(widthPx: Int, pageIndex: Int = 0): android.graphics.Bitmap {
        val sc = widthPx / PAGE_W
        val top = pageTop(pageIndex)
        val bmp = android.graphics.Bitmap.createBitmap(widthPx, (PAGE_H * sc).toInt(), android.graphics.Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val tm = Matrix().apply { setScale(sc, sc); postTranslate(0f, -top * sc) }
        c.concat(tm)
        val page = RectF(0f, top, PAGE_W, top + PAGE_H)
        c.drawRect(page, Paint().apply { color = paperColor })
        layer.drawBackground(c, pageIndex, page, widthPx)
        for (it in items) { val b = it.bounds(); if (b.bottom > page.top && b.top < page.bottom) itemPainter.draw(c, it) }
        for (hlPass in booleanArrayOf(true, false)) for (st in strokes) {
            if (Families.isHighlighter(st.brush.family) != hlPass) continue
            val b = boundsOf(st); if (b.bottom > page.top && b.top < page.bottom) layer.renderer.draw(c, st, tm)
        }
        return bmp
    }

    // ================= pages =================
    fun currentPage(): Int = (floor(((height / 2f - ty) / s - GAP / 2) / (PAGE_H + GAP)).toInt()).coerceIn(0, pages - 1)

    fun scrollToPage(i: Int) {
        scroller.forceFinished(true)
        ty = topInset - pageTop(i) * s
        clampAndApply()
    }

    private fun pageOf(st: Stroke): Int { val b = boundsOf(st); return floor(((b.top + b.bottom) / 2 - GAP / 2) / (PAGE_H + GAP)).toInt() }

    fun pageHasInk(i: Int) = strokes.any { pageOf(it) == i }

    private fun moved(st: Stroke, dy: Float): Stroke {
        val inputs = st.inputs; val p = StrokeInput(); val batch = MutableStrokeInputBatch()
        for (k in 0 until inputs.size) {
            inputs.populate(k, p)
            p.update(p.x, p.y + dy, p.elapsedTimeMillis, p.toolType, p.strokeUnitLengthCm, p.pressure, p.tiltRadians, p.orientationRadians)
            batch.add(p)
        }
        // A moved shape stays an editable shape.
        return Stroke(st.brush, batch.toImmutable()).also { n -> shapes[st]?.let { shapes[n] = it.copy().apply { translate(0f, dy) } } }
    }

    /**
     * Generic page edit, undoable as one step. [shiftFrom]/[shift]: pages >= shiftFrom move by [shift] pages.
     * [dropPage]: strokes on this page are removed. [copyPage]: strokes on it are copied onto copyPage + 1.
     */
    private fun pageEdit(newPages: Int, shiftFrom: Int, shift: Int, dropPage: Int = -1, copyPage: Int = -1) {
        exitEdit()
        clearSelection()
        val step = PAGE_H + GAP
        val removed = mutableListOf<Pair<Stroke, Int>>(); val added = mutableListOf<Stroke>()
        val marksBefore = bookmarks.toSet()
        for ((k, st) in strokes.withIndex()) {
            val pg = pageOf(st)
            when {
                pg == dropPage -> removed += st to k
                pg >= shiftFrom && shift != 0 -> { removed += st to k; added += moved(st, shift * step) }
            }
            if (pg == copyPage) added += moved(st, step)
        }
        for (r in removed.asReversed()) strokes.removeAt(r.second)
        strokes.addAll(added)
        val newMarks = bookmarks.mapNotNull { b -> when { b == dropPage -> null; b >= shiftFrom -> b + shift; else -> b } }.toSet()
        bookmarks.clear(); bookmarks.addAll(newMarks)
        val bgBefore = pdfBg.toMap()
        val newBg = HashMap<Int, PdfBg>()
        for ((p, bg) in bgBefore) when { p == dropPage -> Unit; p >= shiftFrom -> newBg[p + shift] = bg; else -> newBg[p] = bg }
        if (copyPage >= 0) bgBefore[copyPage]?.let { newBg[copyPage + 1] = it }
        pdfBg.clear(); pdfBg.putAll(newBg)
        // Page items (pictures, stickers, notes, text, formulas) follow their page like the ink does.
        val itemsBefore = snapshotItems()
        val newItems = ArrayList<PageItem>(); val copies = ArrayList<PageItem>()
        for (it in items) {
            val pg = itemPage(it)
            if (pg == copyPage) copies += it.copy(java.util.UUID.randomUUID().toString()).apply { cy += step; locked = false }
            when {
                pg == dropPage -> Unit
                pg >= shiftFrom && shift != 0 -> newItems += it.apply { cy += shift * step }
                else -> newItems += it
            }
        }
        newItems += copies
        val itemsChanged = newItems.size != items.size || itemsBefore.indices.any { itemsBefore[it].cy != newItems.getOrNull(it)?.cy }
        items.clear(); items.addAll(newItems)
        val before = pages
        pages = maxOf(1, newPages)
        val edit = Act.Edit(removed, added, before, pages, marksBefore, bookmarks.toSet(), bgBefore, pdfBg.toMap())
        push(if (itemsChanged) Act.Group(listOf(edit, Act.Items(itemsBefore, snapshotItems()))) else edit)
        clampAndApply(); layer.invalidate()
    }

    private fun itemPage(it: PageItem) = floor((it.cy - GAP / 2) / (PAGE_H + GAP)).toInt()

    fun insertPageAfter(i: Int) = pageEdit(pages + 1, i + 1, 1)
    fun duplicatePage(i: Int) = pageEdit(pages + 1, i + 1, 1, copyPage = i)
    fun clearPage(i: Int) = pageEdit(pages, Int.MAX_VALUE, 0, dropPage = i)
    fun deletePage(i: Int) = pageEdit(pages - 1, i + 1, -1, dropPage = i)
    fun toggleBookmark(i: Int) { if (!bookmarks.remove(i)) bookmarks.add(i); dirty = true }

    /** Restores pages / bookmarks saved with the note (after load()). */
    fun restorePages(count: Int, marks: Collection<Int>) {
        pages = maxOf(pages, count); bookmarks.clear(); bookmarks.addAll(marks.filter { it < pages })
        if (width > 0) clampAndApply()
    }

    // ---- imported PDF pages ----
    fun pdfJson(): String = PdfBg.mapToJson(pdfBg)

    /** Restores the note's PDF page backgrounds (after load()). */
    fun restorePdf(json: String?) {
        pdfBg.clear(); pdfBg.putAll(PdfBg.mapFromJson(json))
        pdfBg.keys.maxOrNull()?.let { pages = maxOf(pages, it + 2) }
        if (width > 0) clampAndApply()
        layer.invalidate()
    }

    /** The page after the last one with anything on it (ink, items or a PDF page); 0 for an empty note. */
    fun firstFreePage(): Int {
        var last = -1
        for (st in strokes) last = maxOf(last, pageOf(st))
        for (it in items) last = maxOf(last, floor((it.cy - GAP / 2) / (PAGE_H + GAP)).toInt())
        pdfBg.keys.maxOrNull()?.let { last = maxOf(last, it) }
        return last + 1
    }

    /** Puts the PDF's pages on the pages after the last used one, one undo step. Returns the first page. */
    fun importPdf(list: List<PdfBg>): Int {
        exitEdit(); deselectItem(); clearSelection()
        val start = firstFreePage()
        val bgBefore = pdfBg.toMap(); val before = pages
        list.forEachIndexed { k, bg -> pdfBg[start + k] = bg }
        pages = maxOf(pages, start + list.size + 1)
        push(Act.Edit(emptyList(), emptyList(), before, pages, null, null, bgBefore, pdfBg.toMap()))
        clampAndApply(); layer.invalidate()
        scrollToPage(start)
        return start
    }

    /** Closes the PDF files (activity is going away). */
    fun releasePdf() = pdf.close()

    fun undo() {
        exitEdit(); deselectItem()
        clearSelection()
        val a = undoS.removeLastOrNull() ?: return
        undoAct(a)
        redoS.addLast(a); dirty = true; layer.invalidate(); onHistoryChanged?.invoke()
    }

    private fun undoAct(a: Act) {
        when (a) {
            is Act.Add -> strokes.remove(a.s)
            is Act.Edit -> {
                for (s in a.added) strokes.remove(s)
                val order = if (a.log) a.removed.asReversed() else a.removed.sortedBy { it.second }
                for (p in order) strokes.add(p.second.coerceAtMost(strokes.size), p.first)
                if (a.pagesBefore > 0) pages = a.pagesBefore
                a.marksBefore?.let { bookmarks.clear(); bookmarks.addAll(it) }
                a.bgBefore?.let { pdfBg.clear(); pdfBg.putAll(it) }
                if (a.pagesBefore > 0) clampAndApply()
            }
            is Act.Items -> { items.clear(); items.addAll(a.before.map { it.copy() }) }
            is Act.Order -> { strokes.clear(); strokes.addAll(a.before) }
            is Act.Group -> for (x in a.acts.asReversed()) undoAct(x)
        }
    }

    private fun redoAct(a: Act) {
        when (a) {
            is Act.Add -> strokes.add(a.s)
            is Act.Edit -> {
                for (p in a.removed) strokes.remove(p.first)
                strokes.addAll(a.added)
                if (a.pagesAfter > 0) pages = a.pagesAfter
                a.marksAfter?.let { bookmarks.clear(); bookmarks.addAll(it) }
                a.bgAfter?.let { pdfBg.clear(); pdfBg.putAll(it) }
                if (a.pagesAfter > 0) clampAndApply()
            }
            is Act.Items -> { items.clear(); items.addAll(a.after.map { it.copy() }) }
            is Act.Order -> { strokes.clear(); strokes.addAll(a.after) }
            is Act.Group -> for (x in a.acts) redoAct(x)
        }
    }

    fun redo() {
        exitEdit(); deselectItem()
        clearSelection()
        val a = redoS.removeLastOrNull() ?: return
        redoAct(a)
        undoS.addLast(a); dirty = true; layer.invalidate(); onHistoryChanged?.invoke()
    }

    // ================= shapes: draw + hold = a perfect shape, then handles to edit it =================
    /** Geometry of strokes that are snapped shapes (kept so they stay editable). */
    private val shapes = IdentityHashMap<Stroke, Shape>()
    private val livePts = ArrayList<Float>()      // page x,y of the stroke being drawn
    private val livePress = ArrayList<Float>()
    private var holdX = 0f; private var holdY = 0f
    private var strokeBrush: Brush? = null
    private val holdCheck = Runnable { trySnap() }
    /** Page units per dp at the current zoom. */
    private val u get() = d / s

    /** The shape being shaped while the pen is still down (after the hold). */
    private var live: Shape? = null
    private var livePressure = 0.5f
    /** The shape whose handles are shown after the pen lifted. */
    private var editStroke: Stroke? = null
    private var editShape: Shape? = null
    /** Active handle index, or BODY (move) / ROTATE, during a live or edit drag. */
    private var dragH = NO_DRAG
    private var dragOffX = 0f; private var dragOffY = 0f
    private var dragStartX = 0f; private var dragStartY = 0f
    private var dragBase: Shape? = null
    private var dragStroke: Stroke? = null           // non-null while an edit drag runs
    private var dragIdx = -1
    private var dragChanged = false
    private val dragConnBefore = HashMap<Int, Stroke>()
    private var editPointer = -1
    private var preview: Stroke? = null
    /** Smart guides while dragging: page segments x1,y1,x2,y2, and a magnet ring. */
    private val guides = ArrayList<Float>()
    private var magnet: FloatArray? = null
    private var targets: SnapTargets? = null

    private class SnapTargets(
        val xs: FloatArray,      // (x, y0, y1) triples: vertical alignment lines
        val ys: FloatArray,      // (y, x0, x1) triples: horizontal alignment lines
        val pts: FloatArray,     // magnet points
        val lines: FloatArray,   // straight edges for "parallel" guides
    )

    private fun isInkTool() = tool == Tool.PEN || tool == Tool.FOUNTAIN || tool == Tool.PENCIL || tool == Tool.HIGHLIGHTER

    private fun addLive(sx: Float, sy: Float, pr: Float) {
        val w = toWorld(sx, sy); livePts.add(w[0]); livePts.add(w[1]); livePress.add(pr)
    }

    private fun armHold(sx: Float, sy: Float) {
        holdX = sx; holdY = sy
        removeCallbacks(holdCheck)
        if ((snapLines && isInkTool()) || (tool == Tool.HIGHLIGHTER && hlStraighten)) postDelayed(holdCheck, HOLD_MS)
    }

    /** The pen has rested: if the stroke so far looks like a shape, replace it by the perfect one. */
    private fun trySnap() {
        val id = currentId
        if (id == null && !freeAfterSnap) return
        if (penPointer == -1 || live != null || erasing || livePts.size < 12) return
        // Highlighter (owner, 2026-12-12, as in Notability): resting straightens the band from its start to the pen.
        val hlLine = tool == Tool.HIGHLIGHTER && hlStraighten
        val sh = if (hlLine) {
            val x0 = livePts[0]; val y0 = livePts[1]; val x1 = livePts[livePts.size - 2]; val y1 = livePts[livePts.size - 1]
            if (kotlin.math.hypot(x1 - x0, y1 - y0) < 16 * u) return
            LineShape(x0, y0, x1, y1)
        } else if (!snapLines) return else ShapeRecognizer.recognize(livePts.toFloatArray(), u) ?: return
        if (id != null) ink.cancelStroke(id)
        currentId = null; freeAfterSnap = false
        live = sh
        // A plain straight line may only be the first side of a polygon with a pause at the corner: remember where
        // the pen was and the line's direction, so going on to draw the next side turns it back into ink (unsnap).
        // The same for an open broken line (a pause at the 2nd, 3rd ... corner): its last side gives the direction.
        val lastSide: FloatArray? = when {
            sh is LineShape && sh.kind == LineKind.STRAIGHT && sh.startEnd == LineEnd.NONE && sh.endEnd == LineEnd.NONE ->
                floatArrayOf(sh.x1, sh.y1, sh.x2, sh.y2)
            sh is PolyShape && !sh.closed && sh.pts.size >= 6 -> sh.pts.let { q -> floatArrayOf(q[q.size - 4], q[q.size - 3], q[q.size - 2], q[q.size - 1]) }
            else -> null
        }
        snapLine = lastSide != null && !hlLine
        if (snapLine && lastSide != null) {
            snapPX = livePts[livePts.size - 2]; snapPY = livePts[livePts.size - 1]
            val len = kotlin.math.hypot(lastSide[2] - lastSide[0], lastSide[3] - lastSide[1]).coerceAtLeast(1e-3f)
            snapDX = (lastSide[2] - lastSide[0]) / len; snapDY = (lastSide[3] - lastSide[1]) / len
        }
        livePressure = livePress.sorted().let { if (it.isEmpty()) 0.5f else it[it.size / 2] }.coerceIn(0.05f, 1f)
        // The pen now holds the nearest handle: moving it changes that dimension until the pen lifts.
        val px = livePts[livePts.size - 2]; val py = livePts[livePts.size - 1]
        val hs = sh.handles(); var best = 0; var bd = Float.MAX_VALUE
        for (k in 0 until hs.size / 2) { val dd = kotlin.math.hypot(hs[2 * k] - px, hs[2 * k + 1] - py); if (dd < bd) { bd = dd; best = k } }
        dragH = best; dragOffX = hs[2 * best] - px; dragOffY = hs[2 * best + 1] - py
        targets = collectTargets(null)
        preview = strokeOf(sh, strokeBrush ?: brush(), livePressure)
        performHapticFeedback(if (android.os.Build.VERSION.SDK_INT >= 30) android.view.HapticFeedbackConstants.CONFIRM
            else android.view.HapticFeedbackConstants.VIRTUAL_KEY)
        layer.invalidate()
    }

    private fun liveMove(sx: Float, sy: Float) {
        val sh = live ?: return
        val w = toWorld(sx, sy)
        dragHandle(sh, dragH, w[0] + dragOffX, w[1] + dragOffY)
        preview = strokeOf(sh, strokeBrush ?: brush(), livePressure)
        layer.invalidate()
    }

    /** Pen lifted after a snap: the shape becomes a stroke and keeps its handles for editing. */
    private fun commitLive() {
        val sh = live ?: return
        if (sh is LineShape && kotlin.math.hypot(sh.x2 - sh.x1, sh.y2 - sh.y1) < 10 * u) { cancelLive(); return }   // a tap, not a line
        live = null; preview = null; guides.clear(); magnet = null; dragH = NO_DRAG
        if (sh is LineShape) attachEnds(sh, intArrayOf(0, 1))
        val st = strokeOf(sh, strokeBrush ?: brush(), livePressure)
        if (st != null) {
            strokes.add(st); shapes[st] = sh.copy()
            growPagesFor(listOf(st)); push(Act.Add(st))
            if (tool != Tool.HIGHLIGHTER) { editStroke = st; editShape = sh }   // a straightened highlight gets no handles
        }
        layer.invalidate()
    }

    private fun cancelLive() { live = null; preview = null; guides.clear(); magnet = null; dragH = NO_DRAG; layer.invalidate() }

    // ---- corner pause (lessons 2026-12-12 #7): a line snapped by resting at a corner turns back into ink ----
    /** True after an unsnap: the stroke goes on as ink (raw points in livePts, shown as [preview]). */
    private var freeAfterSnap = false
    /** The live shape is a plain straight line snapped by a rest (could be a polygon's first side). */
    private var snapLine = false
    private var snapPX = 0f; private var snapPY = 0f; private var snapDX = 1f; private var snapDY = 0f

    /** The pen went on, far from where it rested and clearly off the line's direction: the next side of a shape. */
    private fun leftCorner(sx: Float, sy: Float): Boolean {
        val w = toWorld(sx, sy)
        val vx = w[0] - snapPX; val vy = w[1] - snapPY
        val dist = kotlin.math.hypot(vx, vy)
        if (dist < 48 * u) return false
        val side = kotlin.math.abs(vx * snapDY - vy * snapDX) / dist     // sin of the angle to the line
        return side > 0.57f                                               // more than ~35 degrees off
    }

    private fun unsnap(sx: Float, sy: Float) {
        live = null; snapLine = false; guides.clear(); magnet = null; dragH = NO_DRAG
        freeAfterSnap = true
        preview = rawStroke()
        armHold(sx, sy)
        layer.invalidate()
    }

    /** The raw pen path so far as one ink stroke (constant pressure, like a snapped shape's outline). */
    private fun rawStroke(): Stroke? =
        if (livePts.size < 4) null else strokeOf(PolyShape(livePts.toFloatArray(), false, ""), strokeBrush ?: brush(), livePressure)

    /** Builds the ink stroke of a shape: its outline as inputs with one constant pressure. */
    private fun strokeOf(sh: Shape, brush0: Brush, pressure: Float): Stroke? = runCatching {
        // Same look as the pen, but without input smoothing: it bent the start of perfect circles.
        val brush = Brush.createWithColorIntArgb(Families.exact(brush0.family), brush0.colorIntArgb, brush0.size, brush0.epsilon)
        if (sh is LineShape) sh.fillWidth = brush0.size
        val o = sh.outline(4f)
        val batch = MutableStrokeInputBatch(); val p = StrokeInput()
        val unitCm = s / (resources.displayMetrics.xdpi / 2.54f)
        for (k in 0 until o.size / 2) {
            p.update(o[2 * k], o[2 * k + 1], k * 4L, InputToolType.STYLUS, unitCm, pressure)
            batch.add(p)
        }
        Stroke(brush, batch.toImmutable())
    }.getOrNull()

    private fun pressureOf(st: Stroke): Float {
        if (st.inputs.size == 0) return 0.5f
        val p = StrokeInput(); st.inputs.populate(0, p)
        return if (p.pressure.isNaN() || p.pressure < 0f) 0.5f else p.pressure
    }

    // ---------------- edit mode ----------------
    /** Touches while a shape shows its handles. Returns true when the touch was used for editing. */
    private fun handleEditTouch(e: MotionEvent): Boolean {
        val action = e.actionMasked
        if (dragStroke != null) {
            val idx = e.findPointerIndex(editPointer)
            when (action) {
                MotionEvent.ACTION_MOVE -> if (idx >= 0) editMove(e.getX(idx), e.getY(idx))
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> if (e.getPointerId(e.actionIndex) == editPointer) editEnd()
                MotionEvent.ACTION_CANCEL -> editEnd()
            }
            return true
        }
        if (action == MotionEvent.ACTION_DOWN && editShape != null) {
            val h = hitTest(e.x, e.y)
            if (h <= ADD_0) { addConnected(ADD_0 - h); pickSwallow = true; return true }
            if (h != NO_DRAG) { editPointer = e.getPointerId(0); editBegin(h, e.x, e.y); return true }
            exitEdit()
        }
        return false
    }

    private fun screen(p: FloatArray) = p.copyOf().also { m.mapPoints(it) }

    private fun rotHandle(sh: Shape): FloatArray {
        val r = RectF(sh.bounds()); m.mapRect(r)
        return floatArrayOf(r.centerX(), r.bottom + 36 * d)
    }

    private fun hitTest(sx: Float, sy: Float, handleR: Float = 26 * d): Int {
        val sh = editShape ?: return NO_DRAG
        val hs = screen(sh.handles())
        var best = NO_DRAG; var bd = handleR
        for (k in 0 until hs.size / 2) { val dd = kotlin.math.hypot(hs[2 * k] - sx, hs[2 * k + 1] - sy); if (dd < bd) { bd = dd; best = k } }
        if (best != NO_DRAG) return best
        if (sh.closed && live == null) {
            val a = addArrows(sh)
            for (k in 0 until 4) if (kotlin.math.hypot(a[2 * k] - sx, a[2 * k + 1] - sy) < 20 * d) return ADD_0 - k
        }
        if (sh.rotatable) { val r = rotHandle(sh); if (kotlin.math.hypot(r[0] - sx, r[1] - sy) < handleR) return ROTATE }
        val o = screen(sh.outline(6f))
        var i = 0
        while (i + 3 < o.size) { if (segDist(sx, sy, o[i], o[i + 1], o[i + 2], o[i + 3]) < 18 * d) return BODY; i += 2 }
        return NO_DRAG
    }

    private fun segDist(x: Float, y: Float, x0: Float, y0: Float, x1: Float, y1: Float): Float {
        val dx = x1 - x0; val dy = y1 - y0; val l2 = dx * dx + dy * dy
        val t = if (l2 < 1e-6f) 0f else (((x - x0) * dx + (y - y0) * dy) / l2).coerceIn(0f, 1f)
        return kotlin.math.hypot(x - (x0 + t * dx), y - (y0 + t * dy))
    }

    private fun editBegin(h: Int, sx: Float, sy: Float) {
        val st = editStroke ?: return; val sh = editShape ?: return
        dragIdx = strokes.indexOf(st)
        if (dragIdx < 0) { exitEdit(); return }
        dragStroke = st; dragBase = sh.copy(); dragH = h; dragChanged = false
        val w = toWorld(sx, sy); dragStartX = w[0]; dragStartY = w[1]
        if (h >= 0) { val hs = sh.handles(); dragOffX = hs[2 * h] - w[0]; dragOffY = hs[2 * h + 1] - w[1] }
        targets = collectTargets(st)
        layer.invalidate()
    }

    private fun editMove(sx: Float, sy: Float) {
        val base = dragBase ?: return; val from = dragStroke ?: return
        val w = toWorld(sx, sy)
        val sh = base.copy()
        guides.clear(); magnet = null
        when (dragH) {
            BODY -> { val t = snapTranslate(sh, w[0] - dragStartX, w[1] - dragStartY); sh.translate(t[0], t[1]) }
            ROTATE -> {
                val c = base.center()
                var a = kotlin.math.atan2(w[1] - c[1], w[0] - c[0]) - kotlin.math.atan2(dragStartY - c[1], dragStartX - c[0])
                val step = (Math.PI / 12).toFloat()                      // 15° steps snap within 2.5°
                val k = kotlin.math.round(a / step); if (kotlin.math.abs(a - k * step) < 0.044f) a = k * step
                sh.rotate(a, c[0], c[1])
            }
            else -> dragHandle(sh, dragH, w[0] + dragOffX, w[1] + dragOffY)
        }
        val st = strokeOf(sh, from.brush, pressureOf(from)) ?: return
        val prevSt = editStroke
        if (dragIdx in strokes.indices) strokes[dragIdx] = st
        editStroke = st; editShape = sh; dragChanged = true
        // Connectors follow while dragging; the strokes they had before go into the drag's undo step.
        shapes[st] = sh.copy()
        if (prevSt !== from && prevSt !== st) shapes.remove(prevSt)
        if (sh !is LineShape) for ((k, old, _) in rerouteConnectors()) if (k !in dragConnBefore) dragConnBefore[k] = old
        editStroke = st; editShape = sh
        layer.invalidate()
    }

    private fun editEnd() {
        val from = dragStroke
        if (from != null && dragChanged) {
            var st = editStroke!!
            val sh = editShape!!
            // A connector end dragged onto a shape attaches to it; dragged off, it comes loose.
            if (sh is LineShape && (dragH == 0 || dragH == 1)) {
                attachEnds(sh, intArrayOf(dragH))
                val k = strokes.indexOf(st)
                if (k >= 0) strokeOf(sh, st.brush, pressureOf(st))?.let { n -> strokes[k] = n; st = n; editStroke = n }
            }
            shapes[st] = sh.copy()
            val edit = Act.Edit(listOf(from to dragIdx), listOf(st))
            push(if (dragConnBefore.isEmpty()) edit else Act.Group(listOf(edit, connEdit(dragConnBefore.map { it.key to it.value }))))
            growPagesFor(listOf(st))
        }
        dragConnBefore.clear()
        dragStroke = null; dragBase = null; dragH = NO_DRAG; dragChanged = false; editPointer = -1
        guides.clear(); magnet = null
        layer.invalidate()
    }

    /** A finger tap on a shape's outline brings its handles back, so older shapes can be edited too. */
    private fun selectShapeAt(sx: Float, sy: Float): Boolean {
        for (k in strokes.indices.reversed()) {
            val st = strokes[k]; val sh = shapes[st] ?: continue
            val o = screen(sh.outline(6f))
            var i = 0
            while (i + 3 < o.size) {
                if (segDist(sx, sy, o[i], o[i + 1], o[i + 2], o[i + 3]) < 16 * d) {
                    editStroke = st; editShape = sh.copy(); shapePicked = true; layer.invalidate(); return true
                }
                i += 2
            }
        }
        return false
    }

    /** Replaces the shape that shows its handles by a changed copy (one undo step). */
    fun changeEditedShape(change: (Shape) -> Unit) {
        if (dragStroke != null) return
        val st = editStroke ?: return; val sh = editShape?.copy() ?: return
        val idx = strokes.indexOf(st); if (idx < 0) return
        change(sh)
        val nst = strokeOf(sh, st.brush, pressureOf(st)) ?: return
        strokes[idx] = nst; shapes[nst] = sh.copy()
        push(Act.Edit(listOf(st to idx), listOf(nst)))
        editStroke = nst; editShape = sh
        layer.invalidate()
    }

    /** The line tool's kind / end marks applied to the line that shows its handles, if any. */
    fun restyleEditedLine(style: LineShape) {
        if (editShape !is LineShape) { lineTool?.let { lineTool = style }; return }
        changeEditedShape { (it as LineShape).apply { kind = style.kind; startEnd = style.startEnd; endEnd = style.endEnd } }
        lineTool?.let { lineTool = style }
    }

    /** Hides the shape handles (another touch, tool change, undo ...). */
    fun exitEdit() {
        if (dragStroke != null) editEnd()
        shapePicked = false
        if (editShape == null && editStroke == null) return
        editStroke = null; editShape = null; layer.invalidate()
    }

    // ---------------- smart guides ----------------
    /** Moves one handle, snapping to nearby points, alignments and (for lines) angles. */
    private fun dragHandle(sh: Shape, i: Int, x0: Float, y0: Float) {
        guides.clear(); magnet = null
        // 1) a magnet point wins, 2) for lines an angle (level, upright, 45°, parallel), 3) else alignment.
        magnetPoint(x0, y0)?.let { magnet = it; sh.moveHandle(i, it[0], it[1]); return }
        if (sh is LineShape && i < 2 && sh.kind == LineKind.STRAIGHT) angleSnap(sh, i, x0, y0)?.let { sh.moveHandle(i, it[0], it[1]); return }
        if (sh is LineShape && i >= 2) { sh.moveHandle(i, x0, y0); return }      // the middle handle: no point snapping
        val p = snapPoint(x0, y0)
        sh.moveHandle(i, p[0], p[1])
    }

    /** Line end rotated onto a level / upright / diagonal / parallel direction when close; null if none. */
    private fun angleSnap(sh: LineShape, i: Int, x0: Float, y0: Float): FloatArray? {
        var x = x0; var y = y0
        run {
            val fx = if (i == 0) sh.x2 else sh.x1; val fy = if (i == 0) sh.y2 else sh.y1
            val a = kotlin.math.atan2(y - fy, x - fx); val len = kotlin.math.hypot(x - fx, y - fy)
            var bestA = Float.NaN; var bestD = 0.06f                 // ~3.5°
            val q = (Math.PI / 4).toFloat()
            val k = kotlin.math.round(a / q); if (kotlin.math.abs(a - k * q) < bestD) { bestD = kotlin.math.abs(a - k * q); bestA = k * q }
            var parallel: Int = -1
            val ls = targets?.lines ?: FloatArray(0)
            var j = 0
            while (j < ls.size) {
                var la = kotlin.math.atan2(ls[j + 3] - ls[j + 1], ls[j + 2] - ls[j])
                var dd = a - la
                while (dd > Math.PI / 2) { dd -= Math.PI.toFloat(); la += Math.PI.toFloat() }
                while (dd < -Math.PI / 2) { dd += Math.PI.toFloat(); la -= Math.PI.toFloat() }
                if (kotlin.math.abs(dd) < 0.05f && kotlin.math.abs(dd) < bestD) { bestD = kotlin.math.abs(dd); bestA = la; parallel = j }
                j += 4
            }
            if (bestA.isNaN()) return null
            x = fx + len * kotlin.math.cos(bestA); y = fy + len * kotlin.math.sin(bestA)
            if (parallel >= 0) { for (t in 0 until 4) guides.add(ls[parallel + t]); guides.add(fx); guides.add(fy); guides.add(x); guides.add(y) }
            else {   // level / upright / diagonal: a guide through the line, across the page
                val ext = 3000f
                clipToPage(fx - ext * kotlin.math.cos(bestA), fy - ext * kotlin.math.sin(bestA),
                    fx + ext * kotlin.math.cos(bestA), fy + ext * kotlin.math.sin(bestA))?.let { for (v in it) guides.add(v) }
            }
        }
        return floatArrayOf(x, y)
    }

    /** The part of a segment inside the current page (Liang–Barsky), or null. */
    private fun clipToPage(x1: Float, y1: Float, x2: Float, y2: Float): FloatArray? {
        val top = pageTop(currentPage())
        var t0 = 0f; var t1 = 1f
        val dx = x2 - x1; val dy = y2 - y1
        val p = floatArrayOf(-dx, dx, -dy, dy)
        val q = floatArrayOf(x1 - 0f, PAGE_W - x1, y1 - top, top + PAGE_H - y1)
        for (k in 0 until 4) {
            if (p[k] == 0f) { if (q[k] < 0) return null; continue }
            val r = q[k] / p[k]
            if (p[k] < 0) { if (r > t1) return null; if (r > t0) t0 = r } else { if (r < t0) return null; if (r < t1) t1 = r }
        }
        return floatArrayOf(x1 + t0 * dx, y1 + t0 * dy, x1 + t1 * dx, y1 + t1 * dy)
    }

    /** The nearest magnet point (another shape's corner, end, centre ...) within reach, or null. */
    private fun magnetPoint(x: Float, y: Float): FloatArray? {
        val t = targets ?: return null
        var best = -1; var bd = 12 * u
        for (k in 0 until t.pts.size / 2) { val dd = kotlin.math.hypot(t.pts[2 * k] - x, t.pts[2 * k + 1] - y); if (dd < bd) { bd = dd; best = k } }
        return if (best >= 0) floatArrayOf(t.pts[2 * best], t.pts[2 * best + 1]) else null
    }

    /** Lines a point up with other things' edges and centres (vertical / horizontal guides). */
    private fun snapPoint(x: Float, y: Float): FloatArray {
        val t = targets ?: return floatArrayOf(x, y)
        var rx = x; var ry = y
        val tol = 7 * u
        var bx = -1; var bdx = tol
        for (k in 0 until t.xs.size / 3) { val dd = kotlin.math.abs(t.xs[3 * k] - x); if (dd < bdx) { bdx = dd; bx = k } }
        if (bx >= 0) { rx = t.xs[3 * bx]; guides.add(rx); guides.add(min(y, t.xs[3 * bx + 1])); guides.add(rx); guides.add(kotlin.math.max(y, t.xs[3 * bx + 2])) }
        var by = -1; var bdy = tol
        for (k in 0 until t.ys.size / 3) { val dd = kotlin.math.abs(t.ys[3 * k] - y); if (dd < bdy) { bdy = dd; by = k } }
        if (by >= 0) { ry = t.ys[3 * by]; guides.add(min(x, t.ys[3 * by + 1])); guides.add(ry); guides.add(kotlin.math.max(x, t.ys[3 * by + 2])); guides.add(ry) }
        return floatArrayOf(rx, ry)
    }

    /** Snaps a whole-shape move: its points to other points, else its edges / centre to other things'. */
    private fun snapTranslate(sh: Shape, dx0: Float, dy0: Float): FloatArray {
        val t = targets ?: return floatArrayOf(dx0, dy0)
        val kp = sh.keyPoints()
        var bd = 10 * u; var mdx = 0f; var mdy = 0f; var hit = false
        for (k in 0 until kp.size / 2) {
            val px = kp[2 * k] + dx0; val py = kp[2 * k + 1] + dy0
            for (j in 0 until t.pts.size / 2) {
                val dd = kotlin.math.hypot(t.pts[2 * j] - px, t.pts[2 * j + 1] - py)
                if (dd < bd) { bd = dd; mdx = t.pts[2 * j] - px; mdy = t.pts[2 * j + 1] - py; hit = true; magnet = floatArrayOf(t.pts[2 * j], t.pts[2 * j + 1]) }
            }
        }
        if (hit) return floatArrayOf(dx0 + mdx, dy0 + mdy)
        val b = sh.bounds(); b.offset(dx0, dy0)
        var dx = dx0; var dy = dy0
        val tol = 7 * u
        var bestX = tol; var gx = -1; var gxv = 0f
        for (v in floatArrayOf(b.left, b.centerX(), b.right)) for (k in 0 until t.xs.size / 3) {
            val dd = t.xs[3 * k] - v; if (kotlin.math.abs(dd) < bestX) { bestX = kotlin.math.abs(dd); gx = k; gxv = dd }
        }
        if (gx >= 0) { dx += gxv; val x = t.xs[3 * gx]; guides.add(x); guides.add(min(b.top, t.xs[3 * gx + 1])); guides.add(x); guides.add(kotlin.math.max(b.bottom, t.xs[3 * gx + 2])) }
        var bestY = tol; var gy = -1; var gyv = 0f
        for (v in floatArrayOf(b.top, b.centerY(), b.bottom)) for (k in 0 until t.ys.size / 3) {
            val dd = t.ys[3 * k] - v; if (kotlin.math.abs(dd) < bestY) { bestY = kotlin.math.abs(dd); gy = k; gyv = dd }
        }
        if (gy >= 0) { dy += gyv; val y = t.ys[3 * gy]; guides.add(min(b.left, t.ys[3 * gy + 1])); guides.add(y); guides.add(kotlin.math.max(b.right, t.ys[3 * gy + 2])); guides.add(y) }
        return floatArrayOf(dx, dy)
    }

    /** What the moving shape can line up with: other strokes on screen, other shapes' points and edges, the page centre. */
    private fun collectTargets(exclude: Stroke?): SnapTargets {
        val xs = ArrayList<Float>(); val ys = ArrayList<Float>(); val pts = ArrayList<Float>(); val lines = ArrayList<Float>()
        val visTop = (0f - ty) / s; val visBottom = (height - ty) / s
        fun box(r: RectF) {
            for (x in floatArrayOf(r.left, r.centerX(), r.right)) { xs += x; xs += r.top; xs += r.bottom }
            for (y in floatArrayOf(r.top, r.centerY(), r.bottom)) { ys += y; ys += r.left; ys += r.right }
        }
        for (st in strokes) {
            if (st === exclude) continue
            val b = boundsOf(st)
            if (b.bottom < visTop || b.top > visBottom) continue
            val sh = shapes[st]
            if (sh != null) { pts.addAll(sh.keyPoints().toList()); lines.addAll(sh.edges().toList()); box(sh.bounds()) } else box(b)
        }
        val top = pageTop(currentPage())
        xs += PAGE_W / 2; xs += top; xs += top + PAGE_H
        return SnapTargets(xs.toFloatArray(), ys.toFloatArray(), pts.toFloatArray(), lines.toFloatArray())
    }

    // ---------------- persistence ----------------
    /** Shapes as JSON keyed by stroke index (stored beside ink.bin). */
    fun shapesJson(): String {
        val a = org.json.JSONArray()
        for ((i, st) in strokes.withIndex()) {
            shapes[st]?.let { a.put(it.toJson().put("i", i)) }
            val g = strokeGroup[st]; val lk = st in lockedStrokes
            if (g != null || lk) a.put(org.json.JSONObject().put("t", "meta").put("i", i).apply { if (g != null) put("g", g); if (lk) put("lock", true) })
        }
        return a.toString()
    }

    fun restoreShapes(json: String?) {
        shapes.clear(); strokeGroup.clear(); lockedStrokes.clear()
        if (json.isNullOrEmpty()) return
        runCatching {
            val a = org.json.JSONArray(json)
            for (k in 0 until a.length()) {
                val o = a.getJSONObject(k); val i = o.getInt("i")
                if (i !in strokes.indices) continue
                if (o.optString("t") == "meta") {
                    if (o.has("g")) strokeGroup[strokes[i]] = o.getLong("g")
                    if (o.optBoolean("lock")) lockedStrokes.add(strokes[i])
                } else Shape.fromJson(o)?.let { shapes[strokes[i]] = it }
            }
        }
    }

    // ================= page items: pictures, stickers, sticky notes =================
    val items = mutableListOf<PageItem>()
    /** Where this note's pictures are stored (set by the editor). */
    var mediaDir: java.io.File? = null
    private val bitmaps = HashMap<String, android.graphics.Bitmap?>()
    private val itemPainter = ItemPainter { name -> bitmaps.getOrPut(name) { decodeMedia(name) } }
    /** Selected item and its screen bounds (for the floating menu), or nulls. */
    var onItemSelected: ((PageItem?, RectF?) -> Unit)? = null
    var selItem: PageItem? = null; private set
    private enum class IDrag { NONE, MOVE, CORNER, EDGE, ROTATE }
    /** Side being dragged (0 top, 1 right, 2 bottom, 3 left of the item's own frame). */
    private var iEdge = 0
    /** The item was picked on purpose (finger tap, duplicate ...), not just placed: the pen drags it at once. */
    private var itemPicked = false
    private var iDrag = IDrag.NONE
    private var iPointer = -1
    private var iBefore: List<PageItem>? = null
    private var iStart: PageItem? = null
    private var iStartX = 0f; private var iStartY = 0f
    private var iCorner = 0
    private var iChanged = false

    private fun decodeMedia(name: String): android.graphics.Bitmap? {
        val f = java.io.File(mediaDir ?: return null, name)
        if (!f.exists()) return null
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(f.path, o)
        var sample = 1; while (maxOf(o.outWidth, o.outHeight) / sample > 1600) sample *= 2
        return android.graphics.BitmapFactory.decodeFile(f.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun snapshotItems() = items.map { it.copy() }

    /** Records an items change as one undo step. */
    private fun pushItems(before: List<PageItem>) { push(Act.Items(before, snapshotItems())); notifyItem(); layer.invalidate() }

    /** Centre of what is on screen now (clamped to the pages), for placing new things. */
    fun visibleCenter(): FloatArray {
        val p = toWorld(width / 2f, (topInset + height) / 2f)
        p[0] = p[0].coerceIn(120f, PAGE_W - 120f)
        return p
    }

    /**
     * A free spot near the middle of the screen for something w x h big: tries the centre, then around it,
     * so a new sticker / note / shape does not land on top of what is already there.
     */
    fun freeSpot(w: Float, h: Float): FloatArray {
        val c = visibleCenter()
        val sx = w + 40f; val sy = h + 40f
        val offs = listOf(0f to 0f, 1f to 0f, -1f to 0f, 0f to 1f, 0f to -1f, 1f to 1f, -1f to 1f, 1f to -1f, -1f to -1f, 2f to 0f, -2f to 0f, 0f to 2f)
        val taken = items.map { it.bounds() } + strokes.map { boundsOf(it) }
        val a = toWorld(0f, topInset); val b = toWorld(width.toFloat(), height.toFloat())
        val screen = RectF(a[0], a[1], b[0], b[1])
        // First only spots fully on screen, then anywhere around (the view then scrolls to it).
        for (onScreen in listOf(true, false)) for ((ox, oy) in offs) {
            val x = c[0] + ox * sx; val y = c[1] + oy * sy
            if (x - w / 2 < 10f || x + w / 2 > PAGE_W - 10f) continue
            val r = RectF(x - w / 2 - 10, y - h / 2 - 10, x + w / 2 + 10, y + h / 2 + 10)
            if (onScreen && !screen.contains(r)) continue
            if (taken.none { RectF.intersects(it, r) }) return floatArrayOf(x, y)
        }
        return c
    }

    fun addItem(it: PageItem) {
        exitEdit(); clearSelection()
        val before = snapshotItems()
        items.add(it)
        growPagesForRect(it.bounds())
        bringIntoView(it.bounds())
        selItem = it; itemPicked = false        // just placed: the pen writes on it (a sticky note)
        pushItems(before)
    }

    /** Scrolls so that the world rect r is on screen (when it is not already). */
    private fun bringIntoView(r: RectF) {
        val v = RectF(r); m.mapRect(v)
        val margin = 24 * d
        val dy = when {
            v.top < topInset + margin -> topInset + margin - v.top
            v.bottom > height - margin -> height - margin - v.bottom
            else -> 0f
        }
        if (dy == 0f) return
        scroller.forceFinished(true); ty += dy; clampAndApply()
    }

    /** Changes the selected item (text, colour ...) as one undo step. */
    /** Changes the selected item, one undo step. [merge]: joins the previous step if it was the same kind of change
     *  to the same item (a slider being dragged makes one undo step, not dozens). */
    fun changeSelectedItem(merge: String? = null, f: (PageItem) -> Unit) {
        val it = selItem ?: return
        val key = merge?.let { k -> k + "|" + it.id }
        val last = undoS.lastOrNull()
        if (key != null && key == lastMergeKey && last is Act.Items) {
            f(it); undoS.removeLast(); undoS.addLast(Act.Items(last.before, snapshotItems())); dirty = true
            notifyItem(); layer.invalidate(); return
        }
        val before = snapshotItems(); f(it); pushItems(before)
        lastMergeKey = key
    }
    private var lastMergeKey: String? = null

    fun deleteSelectedItem() {
        val it = selItem ?: return
        val before = snapshotItems()
        val ink = if (it.type == ItemType.NOTE) inkOnNote(it) else emptyList()   // a sticky note goes with its ink
        items.remove(it); selItem = null
        val removed = ink.mapNotNull { st -> strokes.indexOf(st).takeIf { i -> i >= 0 }?.let { i -> st to i } }.sortedBy { p -> p.second }
        for (r in removed.asReversed()) strokes.removeAt(r.second)
        push(if (removed.isEmpty()) Act.Items(before, snapshotItems()) else Act.Group(listOf(Act.Items(before, snapshotItems()), Act.Edit(removed, emptyList()))))
        notifyItem(); layer.invalidate()
    }

    fun duplicateSelectedItem() {
        val it = selItem ?: return
        val before = snapshotItems()
        val c = it.copy(java.util.UUID.randomUUID().toString()).apply { cx += 30f; cy += 30f; locked = false }
        items.add(c); selItem = c; itemPicked = true
        // A sticky note is copied with what is written on it.
        val ink = if (it.type == ItemType.NOTE) inkOnNote(it).map { st -> transformed(st, 0f, 0f, 1f, 30f, 30f) } else emptyList()
        strokes.addAll(ink)
        push(if (ink.isEmpty()) Act.Items(before, snapshotItems()) else Act.Group(listOf(Act.Items(before, snapshotItems()), Act.Edit(emptyList(), ink))))
        notifyItem(); layer.invalidate()
    }

    // ---- sticky notes carry their ink (owner, 2026-12-08, like Notability) ----
    /** Strokes written on a sticky note move / resize / rotate / duplicate / delete with it. */
    private var noteInk: List<Stroke> = emptyList()
    private var noteInkM: Matrix? = null

    /** Ink lying on the note: the stroke's middle inside the note and the stroke not much bigger than the note. */
    private fun inkOnNote(n: PageItem): List<Stroke> = strokes.filter { st ->
        val b = boundsOf(st)
        n.contains(b.centerX(), b.centerY()) && b.width() <= n.w * 1.15f + 20f && b.height() <= n.h * 1.15f + 20f && shapes[st] == null ||
            (shapes[st] != null && n.contains(b.centerX(), b.centerY()) && b.width() <= n.w && b.height() <= n.h)
    }

    /** Page transform that takes the note from [a] to [b] (move, size per axis, turn). */
    private fun noteMatrix(a: PageItem, b: PageItem): Matrix = Matrix().apply {
        postTranslate(-a.cx, -a.cy)
        postRotate(Math.toDegrees(-a.rot.toDouble()).toFloat())
        postScale(b.w / a.w.coerceAtLeast(1f), b.h / a.h.coerceAtLeast(1f))
        postRotate(Math.toDegrees(b.rot.toDouble()).toFloat())
        postTranslate(b.cx, b.cy)
    }

    /** At the end of a note drag: the note's ink replaced by its moved copy (an undo step), or null. */
    private fun commitNoteInk(): Act? {
        val mtx = noteInkM; val list = noteInk
        noteInk = emptyList(); noteInkM = null
        if (mtx == null || list.isEmpty()) return null
        val vals = FloatArray(9); mtx.getValues(vals)
        val k = kotlin.math.sqrt(kotlin.math.abs(vals[0] * vals[4] - vals[1] * vals[3]))
        val removed = list.mapNotNull { st -> strokes.indexOf(st).takeIf { it >= 0 }?.let { st to it } }.sortedBy { it.second }
        for (r in removed.asReversed()) strokes.removeAt(r.second)
        val pt = FloatArray(2); val p = StrokeInput()
        val added = removed.map { (st, _) ->
            val batch = MutableStrokeInputBatch()
            for (i in 0 until st.inputs.size) {
                st.inputs.populate(i, p); pt[0] = p.x; pt[1] = p.y; mtx.mapPoints(pt)
                p.update(pt[0], pt[1], p.elapsedTimeMillis, p.toolType, p.strokeUnitLengthCm, p.pressure, p.tiltRadians, p.orientationRadians)
                batch.add(p)
            }
            val br = st.brush
            Stroke(Brush.createWithColorIntArgb(br.family, br.colorIntArgb, br.size * k, br.epsilon), batch.toImmutable())
        }
        strokes.addAll(added); growPagesFor(added)
        return Act.Edit(removed, added)
    }

    /** Draws the note's ink where the note is being dragged to (it is left out of the normal drawing meanwhile). */
    private fun drawMovingNoteInk(c: Canvas) {
        val mtx = noteInkM ?: return
        val full = Matrix(m).apply { preConcat(mtx) }
        c.save(); c.concat(full)
        for (st in noteInk) layer.renderer.draw(c, st, full)
        c.restore()
    }

    fun deselectItem() { if (selItem == null) return; endItemDrag(); selItem = null; notifyItem(); layer.invalidate() }

    private fun notifyItem() {
        val it = selItem
        if (it == null || iDrag != IDrag.NONE) { onItemSelected?.invoke(null, null); return }
        val r = it.bounds(); m.mapRect(r); onItemSelected?.invoke(it, r)
    }

    private fun growPagesForRect(r: RectF) {
        val last = floor((r.bottom - GAP) / (PAGE_H + GAP)).toInt()
        if (last + 2 > pages) { pages = last + 2; clampAndApply() }
    }

    private fun itemAt(sx: Float, sy: Float): PageItem? {
        val w = toWorld(sx, sy)
        return items.lastOrNull { it.contains(w[0], w[1]) }
    }

    private fun rotHandleOf(it: PageItem): FloatArray {
        val r = it.bounds(); m.mapRect(r); return floatArrayOf(r.centerX(), r.bottom + 34 * d)
    }

    /** What a touch at (sx, sy) on the selected item does. */
    private fun itemHit(sx: Float, sy: Float, handleR: Float = 26 * d): IDrag {
        val it = selItem ?: return IDrag.NONE
        val k = it.corners(); m.mapPoints(k)
        for (i in 0 until 4) if (kotlin.math.hypot(k[2 * i] - sx, k[2 * i + 1] - sy) < handleR) { iCorner = i; return IDrag.CORNER }
        val e = itemEdgePts(it, k)
        for (i in 0 until 4) if (e[2 * i] != Float.MAX_VALUE && kotlin.math.hypot(e[2 * i] - sx, e[2 * i + 1] - sy) < handleR) { iEdge = i; return IDrag.EDGE }
        val r = rotHandleOf(it)
        if (kotlin.math.hypot(r[0] - sx, r[1] - sy) < handleR) return IDrag.ROTATE
        val w = toWorld(sx, sy)
        return if (it.contains(w[0], w[1], 10 * u)) IDrag.MOVE else IDrag.NONE
    }

    /** Touches for items. Returns true when used. */
    /**
     * Side handles of the item (screen points, middle of each side) from its screen corners [k]; MAX_VALUE where
     * there is none: the side is too short on screen, or a text box's height (it follows the text).
     */
    private fun itemEdgePts(it: PageItem, k: FloatArray): FloatArray = FloatArray(8) { j ->
        val i = j / 2; val a = i; val b = (i + 1) % 4
        val len = kotlin.math.hypot(k[2 * a] - k[2 * b], k[2 * a + 1] - k[2 * b + 1])
        if (len < 60 * d || (it.type == ItemType.TEXT && i % 2 == 0)) Float.MAX_VALUE else (k[2 * a + j % 2] + k[2 * b + j % 2]) / 2
    }

    private fun handleItemTouch(e: MotionEvent): Boolean {
        if (iDrag != IDrag.NONE) {
            val idx = e.findPointerIndex(iPointer)
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> if (idx >= 0) itemMove(e.getX(idx), e.getY(idx))
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> if (e.getPointerId(e.actionIndex) == iPointer) endItemDrag()
                MotionEvent.ACTION_CANCEL -> endItemDrag()
            }
            return true
        }
        if (e.actionMasked != MotionEvent.ACTION_DOWN) return false
        // On the selected item: drag a corner, the rotate handle or the item itself (pen or finger).
        if (selItem != null) {
            val h = itemHit(e.x, e.y)
            if (h != IDrag.NONE) { beginItemDrag(h, e.getPointerId(0), e.x, e.y); return true }
            deselectItem()
        }
        // With the selection tool the lasso itself catches items (lassoPick), so a lasso can start on a picture.
        return false
    }

    private fun beginItemDrag(h: IDrag, pointerId: Int, sx: Float, sy: Float) {
        val it = selItem ?: return
        if (it.locked) { onLockedTouch?.invoke(); return }
        iDrag = h; iPointer = pointerId; iBefore = snapshotItems(); iStart = it.copy(); iChanged = false
        val w = toWorld(sx, sy); iStartX = w[0]; iStartY = w[1]
        noteInk = if (it.type == ItemType.NOTE) inkOnNote(it) else emptyList()
        notifyItem(); layer.invalidate()
    }

    private fun itemMove(sx: Float, sy: Float) {
        val it = selItem ?: return; val st = iStart ?: return
        val w = toWorld(sx, sy)
        when (iDrag) {
            IDrag.MOVE -> { it.cx = st.cx + w[0] - iStartX; it.cy = st.cy + w[1] - iStartY }
            IDrag.ROTATE -> {
                var a = kotlin.math.atan2(w[1] - st.cy, w[0] - st.cx) - kotlin.math.atan2(iStartY - st.cy, iStartX - st.cx)
                var r = st.rot + a
                val step = (Math.PI / 12).toFloat(); val k = kotlin.math.round(r / step)
                if (kotlin.math.abs(r - k * step) < 0.05f) r = k * step                 // snap to 15°, so 0° is easy to hit
                it.rot = r
            }
            IDrag.EDGE -> {   // stretch / squash in one direction; the opposite side stays put
                val l = st.local(w[0], w[1])
                var ox = 0f; var oy = 0f
                when (iEdge) {
                    1 -> { val nw = (l[0] + st.w / 2).coerceAtLeast(30f); ox = (nw - st.w) / 2; it.w = nw }
                    3 -> { val nw = (st.w / 2 - l[0]).coerceAtLeast(30f); ox = -(nw - st.w) / 2; it.w = nw }
                    0 -> { val nh = (st.h / 2 - l[1]).coerceAtLeast(30f); oy = -(nh - st.h) / 2; it.h = nh }
                    2 -> { val nh = (l[1] + st.h / 2).coerceAtLeast(30f); oy = (nh - st.h) / 2; it.h = nh }
                }
                val c = kotlin.math.cos(st.rot); val sn = kotlin.math.sin(st.rot)
                it.cx = st.cx + ox * c - oy * sn; it.cy = st.cy + ox * sn + oy * c
            }
            IDrag.CORNER -> {
                val l = st.local(w[0], w[1])
                if (it.type == ItemType.NOTE) {
                    // A sticky note's corner (owner, 2026-12-12; Notability does the same): the whole note grows or
                    // shrinks as it is — same proportions, and its lines / grid and its ink scale with it. The side
                    // handles still reshape it with the lines' spacing unchanged.
                    val k = (kotlin.math.hypot(l[0], l[1]) / kotlin.math.hypot(st.w / 2, st.h / 2)).coerceAtLeast(60f / minOf(st.w, st.h))
                    it.w = st.w * k; it.h = st.h * k
                    it.size = (if (st.size > 0f) st.size else NoteTemplate.BASE_W) * k
                } else if (it.type == ItemType.TEXT) {   // text boxes change width and height freely
                    it.w = (2 * kotlin.math.abs(l[0])).coerceAtLeast(60f); it.h = (2 * kotlin.math.abs(l[1])).coerceAtLeast(60f)
                } else {                          // pictures and stickers keep their shape
                    val k = (kotlin.math.hypot(l[0], l[1]) / kotlin.math.hypot(st.w / 2, st.h / 2)).coerceAtLeast(0.1f)
                    it.w = st.w * k; it.h = st.h * k
                }
            }
            IDrag.NONE -> return
        }
        iChanged = true
        if (noteInk.isNotEmpty()) noteInkM = noteMatrix(st, it)
        layer.invalidate()
    }

    private fun endItemDrag() {
        if (iDrag == IDrag.NONE) return
        iDrag = IDrag.NONE
        val before = iBefore
        val inkAct = commitNoteInk()
        selItem?.takeIf { iChanged && it.type == ItemType.TEXT }?.let { it.fitTextHeight() }
        if (iChanged && before != null) {
            selItem?.let { growPagesForRect(it.bounds()) }
            val itemsAct = Act.Items(before, snapshotItems())
            push(if (inkAct != null) Act.Group(listOf(itemsAct, inkAct)) else itemsAct); notifyItem(); layer.invalidate()
        } else notifyItem()
        iBefore = null; iStart = null; iPointer = -1
        layer.invalidate()
    }

    /** A finger tap on an item selects it. */
    private fun selectItemAt(sx: Float, sy: Float): Boolean {
        val it = itemAt(sx, sy) ?: return false
        exitEdit(); clearSelection(); selItem = it; itemPicked = true; notifyItem(); layer.invalidate(); return true
    }

    fun itemsJson(): String = org.json.JSONArray().apply { for (it in items) put(it.toJson()) }.toString()

    fun restoreItems(json: String?) {
        items.clear(); selItem = null
        if (json.isNullOrEmpty()) return
        runCatching { val a = org.json.JSONArray(json); for (k in 0 until a.length()) PageItem.fromJson(a.getJSONObject(k))?.let { items.add(it) } }
        for (it in items) growPagesForRect(it.bounds())
        layer.invalidate()
    }

    // ---------------- shapes tool: place a perfect shape directly ----------------
    /** Brush of the regular pen with its current settings (used for shapes placed from the shapes tool). */
    private fun penBrush(): Brush {
        val type = if (penType == PenType.PRESSURE && !usePressure) PenType.MARKER else penType
        val color = if (penEffect == PenEffect.RAINBOW) 0xFFE53935.toInt() else penColor
        return Brush.createWithColorIntArgb(Families.of(Families.penCode(type, penEffect, 0)), color, penSize, 0.05f)
    }

    /** The shape showing handles was picked on purpose (finger tap, shapes tool): the pen drags its outline at once. */
    private var shapePicked = false

    /** Adds a ready-made shape (from the shapes tool) and shows its handles. */
    fun addShape(sh: Shape) {
        exitEdit(); clearSelection(); deselectItem()
        val st = strokeOf(sh, if (tool == Tool.HIGHLIGHTER) brush() else penBrush(), 0.6f) ?: return
        strokes.add(st); shapes[st] = sh.copy(); growPagesFor(listOf(st)); push(Act.Add(st))
        bringIntoView(boundsOf(st))
        editStroke = st; editShape = sh; shapePicked = true; layer.invalidate()
    }

    // ================= lasso selection =================
    var lassoMode = LassoMode.FREEFORM
    /** Selection bounds in SCREEN pixels, or null when nothing is selected. */
    var onSelectionChanged: ((RectF?) -> Unit)? = null
    private var lassoActive = false
    private enum class Drag { NONE, DRAW, MOVE, RESIZE }
    private var drag = Drag.NONE
    private val lassoPts = ArrayList<Float>()          // world x,y pairs
    private val selection = mutableListOf<Stroke>()
    /** Pictures / stickers / sticky notes caught by the lasso (references into `items`). */
    private val selItems = mutableListOf<PageItem>()
    private val selBounds = RectF()
    private var dragX0 = 0f; private var dragY0 = 0f
    private var selDx = 0f; private var selDy = 0f
    /** Live resize of the selection: scale per axis around the anchor (the opposite corner / side). */
    private var selKx = 1f; private var selKy = 1f; private var selAx = 0f; private var selAy = 0f
    /** Resize handle being dragged: 0..3 corners (TL, TR, BR, BL), 4..7 sides (top, right, bottom, left). */
    private var resizeH = 2
    private val selMoving get() = !selEmpty() && (selDx != 0f || selDy != 0f || selKx != 1f || selKy != 1f)
    val hasSelection get() = !selEmpty()
    private fun selEmpty() = selection.isEmpty() && selItems.isEmpty()

    /** What the lasso may pick up (the filter in the lasso options). */
    enum class SelKind { HANDWRITING, HIGHLIGHTER, SHAPE, PICTURE, NOTE }
    val lassoKinds: MutableSet<SelKind> = java.util.EnumSet.allOf(SelKind::class.java)

    private fun kindOf(st: Stroke) = when {
        shapes[st] != null -> SelKind.SHAPE
        Families.isHighlighter(st.brush.family) -> SelKind.HIGHLIGHTER
        else -> SelKind.HANDWRITING
    }
    private fun kindOf(it: PageItem) = if (it.type == ItemType.NOTE || it.type == ItemType.TEXT) SelKind.NOTE else SelKind.PICTURE

    /** Handle points of the (padded) selection box [r]: corners TL, TR, BR, BL, then sides top, right, bottom, left. */
    private fun selHandlePts(r: RectF) = floatArrayOf(r.left, r.top, r.right, r.top, r.right, r.bottom, r.left, r.bottom,
        r.centerX(), r.top, r.right, r.centerY(), r.centerX(), r.bottom, r.left, r.centerY())

    /** Side handles only when the box is long enough on screen that they stand apart from the corners. */
    private fun selHandleShown(k: Int, r: RectF): Boolean = when (k) {
        4, 6 -> r.width() * s >= 60 * d && selBounds.height() > 2f
        5, 7 -> r.height() * s >= 60 * d && selBounds.width() > 2f
        else -> true
    }

    /** The resize handle under the screen point, or -1. */
    private fun selHandleAt(sx: Float, sy: Float): Int {
        if (selEmpty()) return -1
        val r = RectF(selBounds); val pad = 8 * d / s; r.inset(-pad, -pad)
        val hp = selHandlePts(r); val w = toWorld(sx, sy); val hr = 24 * d / s
        var best = -1; var bd = hr
        for (k in 0 until 8) {
            if (!selHandleShown(k, r)) continue
            val dd = kotlin.math.hypot(w[0] - hp[2 * k], w[1] - hp[2 * k + 1])
            if (dd < bd) { bd = dd; best = k }
        }
        return best
    }

    /** The pen / finger moved (ddx, ddy) from where it took handle [resizeH]: new scale and anchor. */
    private fun resizeTo(ddx: Float, ddy: Float) {
        val b = selBounds
        val bw = b.width().coerceAtLeast(1f); val bh = b.height().coerceAtLeast(1f)
        when (val h = resizeH) {
            in 0..3 -> {   // corner: keeps the shape, the opposite corner stays put
                val sx = if (h == 1 || h == 2) 1f else -1f; val sy = if (h >= 2) 1f else -1f
                val k = ((bw + bh + sx * ddx + sy * ddy) / (bw + bh)).coerceIn(0.2f, 6f)
                selKx = k; selKy = k; selAx = if (sx > 0) b.left else b.right; selAy = if (sy > 0) b.top else b.bottom
            }
            4 -> { selKx = 1f; selKy = ((bh - ddy) / bh).coerceIn(0.05f, 10f); selAy = b.bottom }
            6 -> { selKx = 1f; selKy = ((bh + ddy) / bh).coerceIn(0.05f, 10f); selAy = b.top }
            5 -> { selKy = 1f; selKx = ((bw + ddx) / bw).coerceIn(0.05f, 10f); selAx = b.left }
            7 -> { selKy = 1f; selKx = ((bw - ddx) / bw).coerceIn(0.05f, 10f); selAx = b.right }
        }
    }

    /** The screen point is on the lasso selection (inside its box or on a handle): the pen moves it, whatever the tool. */
    private fun onSelection(sx: Float, sy: Float): Boolean {
        if (selEmpty()) return false
        if (selHandleAt(sx, sy) >= 0) return true
        val w = toWorld(sx, sy); val pad = 10 * d / s
        return w[0] in selBounds.left - pad..selBounds.right + pad && w[1] in selBounds.top - pad..selBounds.bottom + pad
    }

    private fun lassoDown(x: Float, y: Float) {
        val w = toWorld(x, y)
        dragX0 = w[0]; dragY0 = w[1]; selDx = 0f; selDy = 0f; selKx = 1f; selKy = 1f; selAx = selBounds.left; selAy = selBounds.top
        if (!selEmpty()) {
            val h = selHandleAt(x, y)
            if (h >= 0) {
                if (selectionLocked) { drag = Drag.NONE; onLockedTouch?.invoke(); return }
                resizeH = h; drag = Drag.RESIZE; notifySelection(true); return
            }
            val pad = 10 * d / s
            if (w[0] in selBounds.left - pad..selBounds.right + pad && w[1] in selBounds.top - pad..selBounds.bottom + pad) {
                if (selectionLocked) { drag = Drag.NONE; onLockedTouch?.invoke(); return }       // locked: stays put
                drag = Drag.MOVE; notifySelection(true); return
            }
        }
        lassoHadSel = !selEmpty()
        clearSelection()
        drag = Drag.DRAW; lassoPts.clear(); lassoPts.add(w[0]); lassoPts.add(w[1])
        lassoDownX = x; lassoDownY = y; lassoDownAt = android.os.SystemClock.uptimeMillis()
    }
    private var lassoHadSel = false; private var lassoDownX = 0f; private var lassoDownY = 0f; private var lassoDownAt = 0L

    /** The lasso path stayed within a few dp and was short: a tap, not a loop. */
    private fun lassoWasTap(): Boolean {
        if (android.os.SystemClock.uptimeMillis() - lassoDownAt > 400) return false
        var i = 0
        while (i + 1 < lassoPts.size) {
            val sx = lassoPts[i] * s + tx; val sy = lassoPts[i + 1] * s + ty
            if (kotlin.math.hypot(sx - lassoDownX, sy - lassoDownY) > 12 * d) return false
            i += 2
        }
        return true
    }

    private fun lassoMove(x: Float, y: Float) {
        val w = toWorld(x, y)
        when (drag) {
            Drag.DRAW -> {
                if (lassoMode == LassoMode.RECT) { while (lassoPts.size > 2) lassoPts.removeAt(lassoPts.size - 1) }
                lassoPts.add(w[0]); lassoPts.add(w[1])
            }
            Drag.MOVE -> { selDx = w[0] - dragX0; selDy = w[1] - dragY0 }
            Drag.RESIZE -> resizeTo(w[0] - dragX0, w[1] - dragY0)
            Drag.NONE -> {}
        }
        layer.invalidate()
    }

    private fun lassoUp() {
        when (drag) {
            Drag.DRAW -> {
                val poly = if (lassoMode == LassoMode.RECT && lassoPts.size >= 4) {
                    val x0 = lassoPts[0]; val y0 = lassoPts[1]; val x1 = lassoPts[lassoPts.size - 2]; val y1 = lassoPts[lassoPts.size - 1]
                    floatArrayOf(x0, y0, x1, y0, x1, y1, x0, y1)
                } else lassoPts.toFloatArray()
                val tap = lassoWasTap()
                lassoPts.clear()
                if (tap) {               // a pen tap with the lasso: nothing to pick; on an empty spot it offers "paste"
                    drag = Drag.NONE; layer.invalidate(); notifySelection()
                    if (!lassoHadSel && !selectShapeAt(lassoDownX, lassoDownY) && !selectItemAt(lassoDownX, lassoDownY))
                        onEmptyLassoTap?.invoke(lassoDownX, lassoDownY)
                    return
                }
                lassoPick(poly, lassoMode == LassoMode.RECT)
                expandGroups()
                updateSelBounds()
            }
            Drag.MOVE, Drag.RESIZE -> if (selMoving) {
                val ax = selAx; val ay = selAy; val kx = selKx; val ky = selKy; val dx = selDx; val dy = selDy
                var itemsAct: Act? = null
                if (selItems.isNotEmpty()) {
                    val before = snapshotItems()
                    for (it in selItems) {
                        // A turned item squashed along the page's axes: its own width / height follow the stretch.
                        val c = kotlin.math.cos(it.rot); val sn = kotlin.math.sin(it.rot)
                        it.w *= kotlin.math.hypot(kx * c, ky * sn); it.h *= kotlin.math.hypot(kx * sn, ky * c)
                        it.cx = ax + (it.cx - ax) * kx + dx; it.cy = ay + (it.cy - ay) * ky + dy
                    }
                    for (it in selItems) growPagesForRect(it.bounds())
                    itemsAct = Act.Items(before, snapshotItems())
                }
                val uniform = kotlin.math.abs(kx - ky) < 1e-4f
                replaceSelection({ st -> transformed(st, ax, ay, kx, dx, dy, ky = ky) }, extra = itemsAct,
                    sg = { sh -> if (uniform) sh.copy().also { it.transform(ax, ay, kx, dx, dy) } else sh.stretched(ax, ay, kx, ky, dx, dy) })
            }
            Drag.NONE -> {}
        }
        drag = Drag.NONE; selDx = 0f; selDy = 0f; selKx = 1f; selKy = 1f
        layer.invalidate(); notifySelection()
    }

    /**
     * Selects everything the lasso touches, even a little: ink with a point inside the loop or crossed by
     * the lasso line, and items overlapping it. A short tap picks what is under the pen. Honors lassoKinds.
     * poly = the lasso's points (world); closedRect = it is the rectangle mode's 4 corners.
     */
    private fun lassoPick(poly: FloatArray, closedRect: Boolean) {
        if (poly.size < 2) return
        val area = poly.size >= 6
        val pb = RectF(poly[0], poly[1], poly[0], poly[1])
        var i = 2; while (i < poly.size) { pb.union(poly[i], poly[i + 1]); i += 2 }
        val tol = 8 * u
        // The lasso line as segments (the rectangle is closed; the free loop only where it was drawn).
        val segs = ArrayList<FloatArray>()
        if (poly.size == 2) segs.add(floatArrayOf(poly[0], poly[1], poly[0], poly[1]))
        i = 0; while (i + 3 < poly.size) { segs.add(floatArrayOf(poly[i], poly[i + 1], poly[i + 2], poly[i + 3])); i += 2 }
        if (closedRect && poly.size >= 4) segs.add(floatArrayOf(poly[poly.size - 2], poly[poly.size - 1], poly[0], poly[1]))

        val p = StrokeInput()
        for (st in strokes) {
            if (kindOf(st) !in lassoKinds) continue
            val r = st.brush.size / 2 + tol
            val b = RectF(boundsOf(st)); b.inset(-r, -r)
            if (!RectF.intersects(b, pb)) continue
            val inputs = st.inputs; if (inputs.size == 0) continue
            var hit = false
            var px = 0f; var py = 0f
            for (k in 0 until inputs.size) {
                inputs.populate(k, p)
                if (area && pointInPoly(p.x, p.y, poly)) { hit = true; break }
                val x0 = if (k == 0) p.x else px; val y0 = if (k == 0) p.y else py
                for (sg in segs) if (segDist(x0, y0, p.x, p.y, sg[0], sg[1], sg[2], sg[3]) < r) { hit = true; break }
                if (hit) break
                px = p.x; py = p.y
            }
            if (hit) selection.add(st)
        }
        for (it in items) {
            if (kindOf(it) !in lassoKinds) continue
            val c = it.corners()
            var hit = false
            if (area) { var k = 0; while (k < 8) { if (pointInPoly(c[k], c[k + 1], poly)) { hit = true; break }; k += 2 } }
            if (!hit) { var k = 0; while (k < poly.size) { if (it.contains(poly[k], poly[k + 1], tol)) { hit = true; break }; k += 2 } }
            if (!hit) for (sg in segs) {
                for (e in 0 until 4) {
                    val a = e * 2; val bI = ((e + 1) % 4) * 2
                    if (segDist(c[a], c[a + 1], c[bI], c[bI + 1], sg[0], sg[1], sg[2], sg[3]) < tol) { hit = true; break }
                }
                if (hit) break
            }
            if (hit) selItems.add(it)
        }
    }

    /** Distance between segments ab and cd (0 when they cross). */
    private fun segDist(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float, dx: Float, dy: Float): Float {
        fun cross(ox: Float, oy: Float, px: Float, py: Float, qx: Float, qy: Float) = (px - ox) * (qy - oy) - (py - oy) * (qx - ox)
        val d1 = cross(cx, cy, dx, dy, ax, ay); val d2 = cross(cx, cy, dx, dy, bx, by)
        val d3 = cross(ax, ay, bx, by, cx, cy); val d4 = cross(ax, ay, bx, by, dx, dy)
        if (((d1 > 0) != (d2 > 0)) && ((d3 > 0) != (d4 > 0)) && d1 != 0f && d2 != 0f && d3 != 0f && d4 != 0f) return 0f
        return minOf(minOf(ptSeg(ax, ay, cx, cy, dx, dy), ptSeg(bx, by, cx, cy, dx, dy)),
            minOf(ptSeg(cx, cy, ax, ay, bx, by), ptSeg(dx, dy, ax, ay, bx, by)))
    }

    private fun ptSeg(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val vx = bx - ax; val vy = by - ay; val l2 = vx * vx + vy * vy
        val t = if (l2 == 0f) 0f else (((px - ax) * vx + (py - ay) * vy) / l2).coerceIn(0f, 1f)
        return kotlin.math.hypot(px - (ax + t * vx), py - (ay + t * vy))
    }

    private fun pointInPoly(x: Float, y: Float, poly: FloatArray): Boolean {
        var inside = false; var j = poly.size - 2; var i = 0
        while (i < poly.size) {
            val xi = poly[i]; val yi = poly[i + 1]; val xj = poly[j]; val yj = poly[j + 1]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i; i += 2
        }
        return inside
    }

    private fun updateSelBounds() {
        selBounds.setEmpty()
        for (st in selection) { val b = boundsOf(st); if (selBounds.isEmpty) selBounds.set(b) else selBounds.union(b) }
        for (it in selItems) { val b = it.bounds(); if (selBounds.isEmpty) selBounds.set(b) else selBounds.union(b) }
    }

    private fun transformed(st: Stroke, ax: Float, ay: Float, k: Float, dx: Float, dy: Float, color: Int? = null, size: Float? = null,
                            ky: Float = k): Stroke {
        val inputs = st.inputs; val p = StrokeInput(); val batch = MutableStrokeInputBatch()
        for (i in 0 until inputs.size) {
            inputs.populate(i, p)
            p.update(ax + (p.x - ax) * k + dx, ay + (p.y - ay) * ky + dy, p.elapsedTimeMillis, p.toolType,
                p.strokeUnitLengthCm, p.pressure, p.tiltRadians, p.orientationRadians)
            batch.add(p)
        }
        val b = st.brush
        val brush = Brush.createWithColorIntArgb(b.family, color ?: b.colorIntArgb, size ?: (b.size * kotlin.math.sqrt(kotlin.math.abs(k * ky))), b.epsilon)
        return Stroke(brush, batch.toImmutable())
    }

    /** Mirror image of a stroke across x = c ([horizontal]) or y = c. */
    private fun mirrored(st: Stroke, c: Float, horizontal: Boolean): Stroke {
        val inputs = st.inputs; val p = StrokeInput(); val batch = MutableStrokeInputBatch()
        for (i in 0 until inputs.size) {
            inputs.populate(i, p)
            p.update(if (horizontal) 2 * c - p.x else p.x, if (horizontal) p.y else 2 * c - p.y, p.elapsedTimeMillis, p.toolType,
                p.strokeUnitLengthCm, p.pressure, p.tiltRadians, p.orientationRadians)
            batch.add(p)
        }
        return Stroke(st.brush, batch.toImmutable())
    }

    // ---- groups and locks (lessons round 4): kept per stroke, saved with the shapes (shapes.json "meta" rows) ----
    private val strokeGroup = IdentityHashMap<Stroke, Long>()
    private val lockedStrokes: MutableSet<Stroke> = java.util.Collections.newSetFromMap(IdentityHashMap())

    /** The pen tried to move a locked selection. */
    var onLockedTouch: (() -> Unit)? = null
    val selectionLocked get() = selection.any { it in lockedStrokes } || selItems.any { it.locked }
    /** All selected things are one group. */
    val selectionGrouped: Boolean get() {
        val g = (selection.map { strokeGroup[it] ?: 0L } + selItems.map { it.group }).toSet()
        return g.size == 1 && g.first() != 0L && selection.size + selItems.size > 1
    }
    val selectionCount get() = selection.size + selItems.size

    fun setSelectionLocked(lock: Boolean) {
        for (st in selection) if (lock) lockedStrokes.add(st) else lockedStrokes.remove(st)
        val before = snapshotItems()
        for (it in selItems) it.locked = lock
        if (selItems.isNotEmpty()) push(Act.Items(before, snapshotItems())) else { dirty = true; onHistoryChanged?.invoke() }
        notifySelection()
    }

    fun groupSelection(group: Boolean) {
        val g = if (group) Shape.newId() else 0L
        for (st in selection) if (g == 0L) strokeGroup.remove(st) else strokeGroup[st] = g
        val before = snapshotItems()
        for (it in selItems) it.group = g
        if (selItems.isNotEmpty()) push(Act.Items(before, snapshotItems())) else { dirty = true; onHistoryChanged?.invoke() }
        notifySelection()
    }

    /** The lasso picks whole groups. */
    private fun expandGroups() {
        val gs = HashSet<Long>()
        for (st in selection) strokeGroup[st]?.let { gs.add(it) }
        for (it in selItems) if (it.group != 0L) gs.add(it.group)
        if (gs.isEmpty()) return
        for (st in strokes) if (strokeGroup[st] in gs && selection.none { it === st }) selection.add(st)
        for (it in items) if (it.group in gs && selItems.none { x -> x === it }) selItems.add(it)
    }

    /** The one selected item (a sticky note with its ink) becomes the lasso selection, for actions made for it. */
    private fun promoteItem() {
        if (!selEmpty()) return
        val it = selItem ?: return
        val ink = targetStrokes()
        deselectItem()
        selection.addAll(ink); selItems.add(it); updateSelBounds(); layer.invalidate(); notifySelection()
    }

    /** Mirror image copies of the selection, on top of it and selected (an enantiomer in one tap). */
    fun mirrorSelection(horizontal: Boolean) {
        promoteItem()
        if (selEmpty()) return
        val c = if (horizontal) selBounds.centerX() else selBounds.centerY()
        val idMap = HashMap<Long, Long>()
        val copies = selection.map { st ->
            mirrored(st, c, horizontal).also { n ->
                shapes[st]?.let { shapes[n] = it.copy().apply { mirror(c, horizontal); val nid = Shape.newId(); idMap[id] = nid; id = nid } }
            }
        }
        for (n in copies) (shapes[n] as? LineShape)?.let { l -> l.fromId = idMap[l.fromId] ?: 0L; l.toId = idMap[l.toId] ?: 0L }
        strokes.addAll(copies); growPagesFor(copies)
        val itemsBefore = if (selItems.isNotEmpty()) snapshotItems() else null
        val itemCopies = selItems.map { it.copy(java.util.UUID.randomUUID().toString()).apply {
            group = 0L; locked = false
            if (horizontal) { cx = 2 * c - cx; rot = -rot } else { cy = 2 * c - cy; rot = Math.PI.toFloat() - rot }
            if (type == ItemType.IMAGE || type == ItemType.STICKER) flip = !flip
        } }
        items.addAll(itemCopies)
        pushWithItems(Act.Edit(emptyList(), copies), itemsBefore)
        selection.clear(); selection.addAll(copies); selItems.clear(); selItems.addAll(itemCopies)
        updateSelBounds(); layer.invalidate(); notifySelection()
    }

    // ---- selection menu actions (owner, 2026-12-08: Notability-like side menu) ----
    /** What the menu acts on: the lasso selection, or else the one selected item (a sticky note with its ink). */
    private fun targetStrokes(): List<Stroke> =
        if (!selEmpty()) selection.toList() else selItem?.let { if (it.type == ItemType.NOTE) inkOnNote(it) else null } ?: emptyList()
    private fun targetItems(): List<PageItem> = if (!selEmpty()) selItems.toList() else listOfNotNull(selItem)
    private fun targetBounds(sts: List<Stroke>, its: List<PageItem>): RectF? {
        var b: RectF? = null
        for (st in sts) { val r = boundsOf(st); if (b == null) b = RectF(r) else b.union(r) }
        for (it in its) { val r = it.bounds(); if (b == null) b = RectF(r) else b.union(r) }
        return b
    }

    /** The lasso selection or the selected item is locked. */
    val targetLocked get() = if (!selEmpty()) selectionLocked else selItem?.locked == true

    fun setTargetLocked(lock: Boolean) {
        if (!selEmpty()) { setSelectionLocked(lock); return }
        changeSelectedItem { it.locked = lock }
    }

    /** Drops the lasso selection and the selected item. */
    fun deselectAll() { clearSelection(); deselectItem() }

    enum class Order { FRONT, BACK, FORWARD, BACKWARD }

    /**
     * Layer order. Front / back: in front of / behind everything. Forward / backward: one step, past the next
     * thing that overlaps it (a step past something elsewhere on the page would change nothing you can see).
     * Ink and items each keep their own order (items always lie under the ink).
     */
    fun orderTargets(o: Order) {
        val sts = targetStrokes(); val its = targetItems()
        val tb = targetBounds(sts, its) ?: return
        val newStrokes = reorder(strokes, { st -> sts.any { it === st } }, { RectF.intersects(boundsOf(it), tb) }, o)
        val newItems = reorder(items, { x -> its.any { it === x } }, { RectF.intersects(it.bounds(), tb) }, o)
        if (newStrokes == null && newItems == null) return
        val acts = ArrayList<Act>()
        if (newStrokes != null) { acts += Act.Order(strokes.toList(), newStrokes); strokes.clear(); strokes.addAll(newStrokes) }
        if (newItems != null) { val before = snapshotItems(); items.clear(); items.addAll(newItems); acts += Act.Items(before, snapshotItems()) }
        push(if (acts.size == 1) acts[0] else Act.Group(acts))
        layer.invalidate(); notifySelection(); notifyItem()
    }

    /** [list] with the chosen elements moved as [o] says, or null when nothing would change. */
    private fun <T> reorder(list: List<T>, chosen: (T) -> Boolean, overlaps: (T) -> Boolean, o: Order): List<T>? {
        val sel = list.filter(chosen); if (sel.isEmpty()) return null
        val rest = list.filterNot(chosen)
        val at = when (o) {
            Order.FRONT -> rest.size
            Order.BACK -> 0
            Order.FORWARD -> {
                val lo = list.indexOfFirst(chosen)
                val j = (lo + 1 until list.size).firstOrNull { !chosen(list[it]) && overlaps(list[it]) } ?: return null
                rest.indexOfFirst { it === list[j] } + 1
            }
            Order.BACKWARD -> {
                val hi = list.indexOfLast(chosen)
                val j = (hi - 1 downTo 0).firstOrNull { !chosen(list[it]) && overlaps(list[it]) } ?: return null
                rest.indexOfFirst { it === list[j] }
            }
        }
        val out = ArrayList<T>(rest); out.addAll(at, sel)
        return if (out.indices.all { out[it] === list[it] }) null else out
    }

    // ---- clipboard: copy / cut / paste, also between notes ----
    val canPaste get() = clipboard != null

    /** Copies what the menu acts on. False when there is nothing. */
    fun copySelection(): Boolean {
        val sts = targetStrokes(); val its = targetItems()
        val b = targetBounds(sts, its) ?: return false
        val ordered = strokes.filter { st -> sts.any { it === st } }           // keep the drawing order
        clipboard = Clip(ordered,
            ordered.withIndex().mapNotNull { (k, st) -> shapes[st]?.let { k to it.copy() } }.toMap(),
            ordered.withIndex().mapNotNull { (k, st) -> strokeGroup[st]?.let { k to it } }.toMap(),
            its.map { it.copy() }, mediaDir, b)
        return true
    }

    /** Copy, then delete. False (nothing cut) when it is locked. */
    fun cutSelection(): Boolean {
        if (targetLocked) { onLockedTouch?.invoke(); return false }
        if (!copySelection()) return false
        if (!selEmpty()) deleteSelection() else deleteSelectedItem()
        return true
    }

    /** Pastes the clipboard with its top-left corner at the screen point (sx, sy), or centred on the screen; it stays selected. */
    fun paste(sx: Float = Float.NaN, sy: Float = Float.NaN) { placeClip(clipboard ?: return, sx, sy, null) }

    // ---- my stickers as ink (owner, 2026-12-12 #1): a saved selection stays strokes and items, not a picture ----
    /** Writes what the menu acts on as a sticker: [base].ink (strokes), [base].json (shapes, groups, items) and
     *  pictures' files next to them. False when there is nothing. */
    fun saveTargetsAsSticker(dir: java.io.File, base: String, store: NoteStore): Boolean {
        val sts = targetStrokes(); val its = targetItems()
        if (targetBounds(sts, its) == null) return false
        val ordered = strokes.filter { st -> sts.any { it === st } }
        store.writeInkFile(java.io.File(dir, "$base.ink"), ordered)
        val o = org.json.JSONObject()
        val sh = org.json.JSONArray()
        ordered.forEachIndexed { k, st ->
            shapes[st]?.let { sh.put(it.toJson().put("i", k)) }
            strokeGroup[st]?.let { g -> sh.put(org.json.JSONObject().put("t", "meta").put("i", k).put("g", g)) }
        }
        o.put("shapes", sh)
        val ia = org.json.JSONArray()
        for (it in its) {
            ia.put(it.toJson())
            if (it.file.isNotEmpty()) mediaDir?.let { m -> val src = java.io.File(m, it.file); val dst = java.io.File(dir, it.file)
                if (src.exists() && !dst.exists()) runCatching { src.copyTo(dst) } }
        }
        o.put("items", ia)
        java.io.File(dir, "$base.json").writeText(o.toString())
        return true
    }

    /** Places a sticker saved by [saveTargetsAsSticker] on a free spot, as editable ink; it stays selected. */
    fun placeInkSticker(dir: java.io.File, base: String, store: NoteStore): Boolean {
        val sts = store.readInkFile(java.io.File(dir, "$base.ink"))
        val shp = HashMap<Int, Shape>(); val grp = HashMap<Int, Long>(); val its = ArrayList<PageItem>()
        runCatching {
            val o = org.json.JSONObject(java.io.File(dir, "$base.json").readText())
            val a = o.optJSONArray("shapes") ?: org.json.JSONArray()
            for (k in 0 until a.length()) { val e = a.getJSONObject(k); val i = e.getInt("i")
                if (e.optString("t") == "meta") grp[i] = e.getLong("g") else Shape.fromJson(e)?.let { shp[i] = it } }
            val ia = o.optJSONArray("items") ?: org.json.JSONArray()
            for (k in 0 until ia.length()) PageItem.fromJson(ia.getJSONObject(k))?.let { its += it }
        }
        if (sts.isEmpty() && its.isEmpty()) return false
        val b = RectF(); var first = true
        for (st in sts) { val r = boundsOf(st); if (first) b.set(r) else b.union(r); first = false }
        for (it in its) { val r = it.bounds(); if (first) b.set(r) else b.union(r); first = false }
        val spot = freeSpot(b.width(), b.height())
        placeClip(Clip(sts, shp, grp, its, dir, b), Float.NaN, Float.NaN, spot)
        return true
    }

    /** Puts [c] down: top-left corner at screen point (sx, sy), or centred on [centre] (page units), or the screen. */
    private fun placeClip(c: Clip, sx: Float, sy: Float, centre: FloatArray?) {
        exitEdit(); deselectItem(); clearSelection()
        val atPoint = !sx.isNaN()
        val t = if (atPoint) toWorld(sx, sy) else centre ?: visibleCenter()
        val hw = c.bounds.width() / 2
        // At a tapped point the clip's top-left corner goes there (like Notability); otherwise centred on the screen.
        val wantX = if (atPoint) t[0] + hw else t[0]
        val wantY = if (atPoint) t[1] + c.bounds.height() / 2 else t[1]
        val px = if (hw * 2 >= PAGE_W) PAGE_W / 2 else wantX.coerceIn(hw + 10f, PAGE_W - hw - 10f)   // stays on the page
        val dx = px - c.bounds.centerX(); val dy = maxOf(wantY, c.bounds.height() / 2 + GAP) - c.bounds.centerY()
        val idMap = HashMap<Long, Long>(); val gMap = HashMap<Long, Long>()
        val copies = c.strokes.mapIndexed { k, st ->
            transformed(st, 0f, 0f, 1f, dx, dy).also { n ->
                c.shapes[k]?.let { shapes[n] = it.copy().apply { translate(dx, dy); val nid = Shape.newId(); idMap[id] = nid; id = nid } }
                c.groups[k]?.let { strokeGroup[n] = gMap.getOrPut(it) { Shape.newId() } }
            }
        }
        for (n in copies) (shapes[n] as? LineShape)?.let { l -> l.fromId = idMap[l.fromId] ?: 0L; l.toId = idMap[l.toId] ?: 0L }
        strokes.addAll(copies); growPagesFor(copies)
        val itemsBefore = if (c.items.isNotEmpty()) snapshotItems() else null
        val itemCopies = c.items.map { it.copy(java.util.UUID.randomUUID().toString()).apply {
            cx += dx; cy += dy; locked = false; if (group != 0L) group = gMap.getOrPut(group) { Shape.newId() } } }
        for (it in itemCopies) if (it.file.isNotEmpty()) copyMediaIn(c.media, it.file)
        items.addAll(itemCopies); for (it in itemCopies) growPagesForRect(it.bounds())
        pushWithItems(Act.Edit(emptyList(), copies), itemsBefore)
        selection.addAll(copies); selItems.addAll(itemCopies); updateSelBounds()
        bringIntoView(selBounds); layer.invalidate(); notifySelection()
    }

    /** A picture copied from another note: its file is copied into this note's media folder. */
    private fun copyMediaIn(from: java.io.File?, name: String) {
        val dir = mediaDir ?: return
        if (from == null || from == dir) return
        val src = java.io.File(from, name); val dst = java.io.File(dir, name)
        if (src.exists() && !dst.exists()) runCatching { src.copyTo(dst) }
    }

    // ---- handwriting -> text (lessons round 8) ----
    /** Selected handwriting (no highlighter, no shapes) in lines, top to bottom; strokes as x,y,t triples. */
    fun selectionInkLines(): List<HandwritingReader.Line> {
        val hw = selection.filter { !Families.isHighlighter(it.brush.family) && shapes[it] == null }
        if (hw.isEmpty()) return emptyList()
        // Lines: strokes whose vertical middle falls inside a line's band join it.
        class L(var top: Float, var bottom: Float, val sts: MutableList<Stroke>)
        val lines = ArrayList<L>()
        for (st in hw.sortedBy { boundsOf(it).centerY() }) {
            val b = boundsOf(st)
            val l = lines.lastOrNull()
            if (l != null && b.centerY() <= l.bottom + 0.15f * (l.bottom - l.top)) { l.sts += st; l.top = minOf(l.top, b.top); l.bottom = maxOf(l.bottom, b.bottom) }
            else lines += L(b.top, b.bottom, mutableListOf(st))
        }
        val p = StrokeInput()
        return lines.map { l ->
            val ordered = l.sts.sortedBy { strokes.indexOf(it) }          // writing order
            var t0 = 0L; val r = RectF(boundsOf(ordered[0]))
            val list = ordered.map { st ->
                r.union(boundsOf(st))
                val n = st.inputs.size; val a = FloatArray(n * 3)
                for (k in 0 until n) { st.inputs.populate(k, p); a[3 * k] = p.x; a[3 * k + 1] = p.y; a[3 * k + 2] = (t0 + p.elapsedTimeMillis).toFloat() }
                t0 += (if (n > 0) { st.inputs.populate(n - 1, p); p.elapsedTimeMillis } else 0L) + 300L
                a
            }
            HandwritingReader.Line(list, r.width(), r.height())
        }
    }

    /** The selection's box in page units. */
    fun selectionWorldBounds(): RectF = RectF(selBounds)

    /** Colour most of the selected handwriting has. */
    fun selectionInkColor(): Int = selection.filter { !Families.isHighlighter(it.brush.family) }
        .groupingBy { it.brush.colorIntArgb }.eachCount().maxByOrNull { it.value }?.key ?: INK

    /** Replaces the selected handwriting by [item] (one undo step); with [keepInk] the ink stays. */
    fun replaceSelectionWithItem(item: PageItem, keepInk: Boolean) {
        val hw = if (keepInk) emptyList() else selection.filter { !Families.isHighlighter(it.brush.family) && shapes[it] == null }
        val removed = hw.mapNotNull { st -> strokes.indexOf(st).takeIf { it >= 0 }?.let { st to it } }.sortedBy { it.second }
        for (r in removed.asReversed()) strokes.removeAt(r.second)
        val before = snapshotItems()
        items.add(item); growPagesForRect(item.bounds())
        push(Act.Group(listOf(Act.Edit(removed, emptyList()), Act.Items(before, snapshotItems()))))
        selection.clear(); selItems.clear(); selBounds.setEmpty(); notifySelection()
        selItem = item; itemPicked = true; notifyItem(); layer.invalidate()
    }

    /** Pen width of the selected ink (highlighter strokes too), in page units. */
    fun resizeSelectionWidth(size: Float) = replaceSelection({ st -> transformed(st, 0f, 0f, 1f, 0f, 0f, size = size) })

    /** Selection style (owner, 2026-12-12): width from the pen's scale. Highlighter strokes follow the highlighter scale
     *  at the same step, so a mixed selection keeps the highlight wide. [merge]: one undo step while a slider moves. */
    fun setSelectionWidthStep(step: Int, merge: String?) {
        val pen = PEN_WIDTHS[(step - 1).coerceIn(0, PEN_WIDTHS.lastIndex)]; val hl = HL_WIDTHS[(step - 1).coerceIn(0, HL_WIDTHS.lastIndex)]
        replaceSelection({ st -> transformed(st, 0f, 0f, 1f, 0f, 0f, size = if (Families.isHighlighter(st.brush.family)) hl else pen) }, merge = merge)
    }

    /** The scale step (1..12) closest to the selection's typical stroke width, for the style popover. */
    fun selectionWidthStep(): Int {
        val pens = selection.filter { !Families.isHighlighter(it.brush.family) }
        val list = pens.ifEmpty { selection.toList() }
        if (list.isEmpty()) return 4
        val scale = if (pens.isEmpty()) HL_WIDTHS else PEN_WIDTHS
        val m = list.map { it.brush.size }.sorted()[list.size / 2]
        return scale.indices.minByOrNull { kotlin.math.abs(scale[it] - m) }!! + 1
    }

    /** Colours in the selection, most used first (for the style popover). */
    fun selectionColors(): List<Int> = selection.groupingBy { it.brush.colorIntArgb or 0xFF000000.toInt() }.eachCount()
        .entries.sortedByDescending { it.value }.map { it.key }

    fun recolorSelectionLive(color: Int, merge: String?) = replaceSelection({ st ->
        val c = if (Families.isHighlighter(st.brush.family)) (HL_ALPHA shl 24) or (color and 0xFFFFFF) else color
        transformed(st, 0f, 0f, 1f, 0f, 0f, c)
    }, merge = merge)

    /** The selection drawn into a transparent picture (for "save as sticker"), at most [maxPx] on its long side. */
    fun selectionBitmap(maxPx: Int = 600): android.graphics.Bitmap? {
        promoteItem()
        if (selEmpty()) return null
        val b = RectF(selBounds); val pad = 8f; b.inset(-pad, -pad)
        val k = minOf(maxPx / b.width().coerceAtLeast(1f), maxPx / b.height().coerceAtLeast(1f), 3f)
        val w = (b.width() * k).toInt().coerceAtLeast(1); val h = (b.height() * k).toInt().coerceAtLeast(1)
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val tm = Matrix().apply { setTranslate(-b.left, -b.top); postScale(k, k) }
        c.concat(tm)
        for (it in items) if (selItems.any { x -> x === it }) itemPainter.draw(c, it)
        for (hlPass in booleanArrayOf(true, false)) for (st in strokes)
            if (Families.isHighlighter(st.brush.family) == hlPass && selection.any { it === st }) layer.renderer.draw(c, st, tm)
        return bmp
    }

    /** Replaces every selected stroke by f(stroke), as one undoable step; the new strokes stay selected. */
    private fun replaceSelection(f: (Stroke) -> Stroke, g: (Shape) -> Unit = {}, extra: Act? = null, sg: ((Shape) -> Shape?)? = null, merge: String? = null) {
        val removed = mutableListOf<Pair<Stroke, Int>>(); val added = mutableListOf<Stroke>()
        for (st in selection) { val k = strokes.indexOf(st); if (k >= 0) removed += st to k }
        removed.sortBy { it.second }
        for (r in removed.asReversed()) strokes.removeAt(r.second)
        for (r in removed) {
            val n = f(r.first); added += n
            shapes[r.first]?.let { sh -> (if (sg != null) sg(sh) else sh.copy().also(g))?.let { shapes[n] = it } }   // shapes stay editable
            strokeGroup[r.first]?.let { strokeGroup[n] = it }
            if (r.first in lockedStrokes) lockedStrokes.add(n)
        }
        strokes.addAll(added)
        selection.clear(); selection.addAll(added); updateSelBounds()
        growPagesFor(added)
        val last = undoS.lastOrNull()
        if (merge != null && extra == null && merge == lastMergeKey && last is Act.Edit && !last.log) {
            // the same live change again (a slider being dragged): one undo step from the first state to the last
            undoS.removeLast(); undoS.addLast(Act.Edit(last.removed, added)); dirty = true
            layer.invalidate(); onHistoryChanged?.invoke(); return
        }
        val edit = Act.Edit(removed, added)
        push(if (extra != null) Act.Group(listOf(edit, extra)) else edit)
        lastMergeKey = merge
        layer.invalidate()
    }

    private fun growPagesFor(list: List<Stroke>) {
        var last = pages - 2
        for (st in list) last = maxOf(last, floor((boundsOf(st).bottom - GAP) / (PAGE_H + GAP)).toInt())
        if (last + 2 > pages) { pages = last + 2; clampAndApply() }
    }

    fun clearSelection() {
        if (selEmpty() && lassoPts.isEmpty()) return
        selection.clear(); selItems.clear(); lassoPts.clear(); selBounds.setEmpty(); layer.invalidate(); notifySelection()
    }

    /** One undo step for a stroke change plus (when items took part) an items change. */
    private fun pushWithItems(edit: Act, itemsBefore: List<PageItem>?) =
        push(if (itemsBefore != null) Act.Group(listOf(edit, Act.Items(itemsBefore, snapshotItems()))) else edit)

    fun deleteSelection() {
        val removed = selection.mapNotNull { st -> strokes.indexOf(st).takeIf { it >= 0 }?.let { st to it } }.sortedBy { it.second }
        for (r in removed.asReversed()) strokes.removeAt(r.second)
        val itemsBefore = if (selItems.isNotEmpty()) snapshotItems() else null
        items.removeAll { x -> selItems.any { it === x } }
        pushWithItems(Act.Edit(removed, emptyList()), itemsBefore)
        selection.clear(); selItems.clear(); selBounds.setEmpty(); layer.invalidate(); notifySelection()
    }

    fun duplicateSelection() {
        val off = 40f
        val idMap = HashMap<Long, Long>()
        val copies = selection.map { st ->
            transformed(st, 0f, 0f, 1f, off, off).also { n -> shapes[st]?.let { shapes[n] = it.copy().apply {
                translate(off, off); val nid = Shape.newId(); idMap[id] = nid; id = nid } } }
        }
        // Copied connectors join the copies of their shapes; an end whose shape was not copied comes loose.
        for (n in copies) (shapes[n] as? LineShape)?.let { c -> c.fromId = idMap[c.fromId] ?: 0L; c.toId = idMap[c.toId] ?: 0L }
        val gMap = HashMap<Long, Long>()      // a copied group is a new group
        for ((st, n) in selection.zip(copies)) strokeGroup[st]?.let { strokeGroup[n] = gMap.getOrPut(it) { Shape.newId() } }
        strokes.addAll(copies); growPagesFor(copies)
        val itemsBefore = if (selItems.isNotEmpty()) snapshotItems() else null
        val itemCopies = selItems.map { it.copy(java.util.UUID.randomUUID().toString()).apply {
            cx += off; cy += off; locked = false; if (group != 0L) group = gMap.getOrPut(group) { Shape.newId() } } }
        items.addAll(itemCopies); for (it in itemCopies) growPagesForRect(it.bounds())
        pushWithItems(Act.Edit(emptyList(), copies), itemsBefore)
        selection.clear(); selection.addAll(copies); selItems.clear(); selItems.addAll(itemCopies)
        updateSelBounds(); layer.invalidate(); notifySelection()
    }

    /** Recolours the selection; highlighter strokes keep their transparency. */
    fun recolorSelection(color: Int) = replaceSelection({ st ->
        val c = if (Families.isHighlighter(st.brush.family)) (HL_ALPHA shl 24) or (color and 0xFFFFFF) else color
        transformed(st, 0f, 0f, 1f, 0f, 0f, c)
    })

    private fun notifySelection(hideMenu: Boolean = false) {
        if (selEmpty() || hideMenu) { onSelectionChanged?.invoke(null); return }
        val r = RectF(selBounds); m.mapRect(r); onSelectionChanged?.invoke(r)
    }

    // ================= drawing =================
    private inner class PaperLayer(ctx: Context) : View(ctx) {
        val renderer = CanvasStrokeRenderer.create()
        private val pagePaint = Paint()
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1A000000 }
        private val rulePaint = Paint().apply { color = 0xFFD5E1F2.toInt(); strokeWidth = 1.4f }
        private val gridPaint = Paint().apply { color = 0xFFE1E6EE.toInt(); strokeWidth = 1.2f }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFB8C2D0.toInt() }
        private val page = RectF()
        private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = ACCENT }
        private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val lassoPath = android.graphics.Path()

        // ---- shape editing overlay (drawn in screen pixels so handles keep their size at any zoom) ----
        private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = 0xFFE0338C.toInt(); strokeWidth = 1.3f * d
            pathEffect = android.graphics.DashPathEffect(floatArrayOf(6 * d, 4 * d), 0f)
        }
        private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = ACCENT; strokeWidth = 1.3f * d }
        private val axisDash = android.graphics.DashPathEffect(floatArrayOf(5 * d, 4 * d), 0f)
        private val hFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val hEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = ACCENT; strokeWidth = 2f * d }
        private val hActive = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ACCENT }
        private val rotEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFFCBD2DC.toInt(); strokeWidth = 1.2f * d }
        private val rotIcon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = ICON; strokeWidth = 1.8f * d; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        private val addFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ACCENT }
        private val addIcon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = Color.WHITE; strokeWidth = 2f * d; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        private val pillBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE61C1F26.toInt() }
        private val pillText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 13 * d; textAlign = Paint.Align.CENTER }
        private val tmpPath = android.graphics.Path()

        private fun drawShapeUi(c: Canvas) {
            // Smart guides and the magnet ring.
            var i = 0
            val g = FloatArray(4)
            while (i + 3 < guides.size) {
                g[0] = guides[i]; g[1] = guides[i + 1]; g[2] = guides[i + 2]; g[3] = guides[i + 3]; m.mapPoints(g)
                c.drawLine(g[0], g[1], g[2], g[3], guidePaint); i += 4
            }
            magnet?.let { val p = it.copyOf(); m.mapPoints(p); c.drawCircle(p[0], p[1], 10 * d, hEdge) }
            // Selected picture / sticker / note: frame, corner handles, rotate handle.
            selItem?.let { item ->
                val k = item.corners(); m.mapPoints(k)
                tmpPath.reset(); tmpPath.moveTo(k[0], k[1]); tmpPath.lineTo(k[2], k[3]); tmpPath.lineTo(k[4], k[5]); tmpPath.lineTo(k[6], k[7]); tmpPath.close()
                axisPaint.pathEffect = axisDash; c.drawPath(tmpPath, axisPaint)
                for (q in 0 until 4) { c.drawCircle(k[2 * q], k[2 * q + 1], 7 * d, hFill); c.drawCircle(k[2 * q], k[2 * q + 1], 7 * d, hEdge) }
                val ep = itemEdgePts(item, k)
                for (q in 0 until 4) if (ep[2 * q] != Float.MAX_VALUE) {
                    c.drawCircle(ep[2 * q], ep[2 * q + 1], 5.5f * d, hFill); c.drawCircle(ep[2 * q], ep[2 * q + 1], 5.5f * d, hEdge)
                }
                val r = rotHandleOf(item)
                c.drawCircle(r[0], r[1], 14 * d, hFill); c.drawCircle(r[0], r[1], 14 * d, rotEdge)
                val rr = 6 * d
                tmpPath.reset(); tmpPath.addArc(r[0] - rr, r[1] - rr, r[0] + rr, r[1] + rr, -60f, 290f); c.drawPath(tmpPath, rotIcon)
            }
            val sh = live ?: editShape ?: return
            // Axes / diagonals: dashed, solid once the shape is perfect (circle, square).
            val ind = screen(sh.indicators())
            axisPaint.pathEffect = if (sh.perfect) null else axisDash
            i = 0
            while (i + 3 < ind.size) { c.drawLine(ind[i], ind[i + 1], ind[i + 2], ind[i + 3], axisPaint); i += 4 }
            val hs = screen(sh.handles())
            for (k in 0 until hs.size / 2) {
                val r = if (sh is RectShape && k >= 4) 5.5f * d else 7f * d
                if (k == dragH) c.drawCircle(hs[2 * k], hs[2 * k + 1], r + 1.5f * d, hActive)
                else { c.drawCircle(hs[2 * k], hs[2 * k + 1], r, hFill); c.drawCircle(hs[2 * k], hs[2 * k + 1], r, hEdge) }
            }
            if (live == null && sh.closed && dragStroke == null) {   // blue arrows: add a connected copy on that side
                val a = addArrows(sh)
                for (k in 0 until 4) {
                    val x = a[2 * k]; val y = a[2 * k + 1]
                    c.drawCircle(x, y, 12 * d, addFill)
                    val ang = k * 90f
                    c.save(); c.rotate(ang, x, y)
                    tmpPath.reset(); tmpPath.moveTo(x - 5 * d, y); tmpPath.lineTo(x + 5 * d, y)
                    tmpPath.moveTo(x + 1 * d, y - 4 * d); tmpPath.lineTo(x + 5 * d, y); tmpPath.lineTo(x + 1 * d, y + 4 * d)
                    c.drawPath(tmpPath, addIcon); c.restore()
                }
            }
            if (live == null && sh.rotatable) {   // rotate handle under the shape
                val r = rotHandle(sh)
                c.drawCircle(r[0], r[1], 14 * d, hFill); c.drawCircle(r[0], r[1], 14 * d, rotEdge)
                val rr = 6 * d
                tmpPath.reset(); tmpPath.addArc(r[0] - rr, r[1] - rr, r[0] + rr, r[1] + rr, -60f, 290f)
                c.drawPath(tmpPath, rotIcon)
                val ax = r[0] + rr * kotlin.math.cos(Math.toRadians(-60.0)).toFloat(); val ay = r[1] + rr * kotlin.math.sin(Math.toRadians(-60.0)).toFloat()
                c.drawLine(ax, ay, ax - 3.5f * d, ay - 0.5f * d, rotIcon); c.drawLine(ax, ay, ax + 0.5f * d, ay - 3.8f * d, rotIcon)
            }
            // Name of the recognised shape, above it.
            val b = RectF(sh.bounds()); m.mapRect(b)
            val label = sh.name
            val tw = pillText.measureText(label) + 20 * d; val th = 26 * d
            var top = b.top - th - 14 * d
            if (top < topInset) top = b.bottom + 14 * d + if (live == null && sh.rotatable) 44 * d else 0f
            val lx = b.centerX()
            c.drawRoundRect(lx - tw / 2, top, lx + tw / 2, top + th, th / 2, th / 2, pillBg)
            c.drawText(label, lx, top + th / 2 + 4.5f * d, pillText)
        }

        // ---- per-page picture cache (lessons round 6: scrolling a long note must stay smooth) ----
        private inner class PageCache(val bmp: android.graphics.Bitmap, val scale: Float, val sig: Long)
        private val pageCache = HashMap<Int, PageCache>()
        private val lastSig = HashMap<Int, Long>()
        private val sigChangedAt = HashMap<Int, Long>()
        private var lastScale = 0f; private var scaleChangedAt = 0L
        private val region = RectF()
        private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val CACHE_CALM_MS = 2500L
        private val cacheRetry = Runnable { invalidate() }

        /** A page plus half the gap around it and a margin at the sides: what its picture holds. */
        private fun pageRegion(i: Int, r: RectF) { val top = pageTop(i); r.set(-40f, top - GAP / 2, PAGE_W + 40f, top + PAGE_H + GAP / 2) }

        /** Changes whenever anything drawn in the region changes (strokes are immutable, so identity is enough). */
        private fun pageSig(i: Int, r: RectF, moving: Boolean): Long {
            var h = 1125899906842597L
            fun mix(v: Long) { h = h * 31 + v }
            mix(paper.ordinal.toLong()); mix(paperColor.toLong()); mix(if (moving) 1 else 0); mix(if (noteInkM != null) noteInk.size.toLong() + 1 else 0)
            pdfBg[i]?.let { mix(it.file.hashCode().toLong()); mix(it.index.toLong()); mix(pdf.readyWidth(it).toLong()) }
            for (st in strokes) {
                val b = boundsOf(st)
                if (b.bottom < r.top || b.top > r.bottom) continue
                if (moving && selection.any { it === st }) continue
                mix(System.identityHashCode(st).toLong())
            }
            for (it in items) {
                val b = it.bounds(); if (b.bottom < r.top || b.top > r.bottom) continue
                if (moving && selItems.any { x -> x === it }) continue
                mix(it.id.hashCode().toLong()); mix(it.cx.toBits().toLong()); mix(it.cy.toBits().toLong()); mix(it.w.toBits().toLong())
                mix(it.h.toBits().toLong()); mix(it.rot.toBits().toLong()); mix(it.text.hashCode().toLong()); mix(it.color.toLong())
                mix(if (it.flip) 7 else 3); mix(it.file.hashCode().toLong()); mix(it.style.toLong())   // style: a note's paper, a text's paragraph style
            }
            return h
        }

        /** Paper, pattern, items and ink of page i (canvas already in page units; [tm] = page -> pixels). */
        fun drawPageContent(c: Canvas, i: Int, tm: Matrix, moving: Boolean, visLeft: Float, visRight: Float) {
            val top = pageTop(i)
            pagePaint.color = paperColor
            page.set(0f, top, PAGE_W, top + PAGE_H)
            c.drawRect(page.left - 2f, page.top - 1f, page.right + 2f, page.bottom + 4f, shadowPaint)
            c.drawRect(page, pagePaint)
            drawBackground(c, i, page, 0)
            val r = RectF(); pageRegion(i, r)
            for (it in items) {   // under the ink, so it can be written on
                if (moving && selItems.any { x -> x === it }) continue
                val b = it.bounds(); if (b.bottom >= r.top && b.top <= r.bottom) itemPainter.draw(c, it)
            }
            // Two passes: highlighter first, so handwriting always stays on top of it (owner, round 5).
            for (hlPass in booleanArrayOf(true, false)) for (st in strokes) {
                if (Families.isHighlighter(st.brush.family) != hlPass) continue
                val b = boundsOf(st)
                if (b.bottom < r.top || b.top > r.bottom || b.right < visLeft || b.left > visRight) continue
                if (moving && selection.any { it === st }) continue
                if (noteInkM != null && noteInk.any { it === st }) continue
                renderer.draw(c, st, tm)
            }
        }

        /** Draws page i from its picture, (re)building it when the page has been still for a moment. False = draw directly. */
        private fun drawCached(c: Canvas, i: Int, sig: Long, now: Long): Boolean {
            if (!pageCacheOn) return false
            val w = ((PAGE_W + 80f) * s).toInt(); val h = ((PAGE_H + GAP) * s).toInt()
            if (w.toLong() * h > 14_000_000L) { dropCache(i); return false }       // zoomed far in: too big to keep
            var pc = pageCache[i]
            // Rebuilding a page picture and uploading it to the GPU costs a long frame. While the page is being written
            // on, draw it directly (as when zoomed in: 0 % janky frames) and rebuild only once it has been still for a
            // while and the pen is up (lessons 2026-12-11 §14.1: rebuilding after every stroke = 15 % janky frames).
            val contentAge = now - (sigChangedAt[i] ?: 0L)
            val calm = contentAge > CACHE_CALM_MS && now - scaleChangedAt > 200 && penPointer == -1
            val fresh = pc != null && pc.sig == sig && kotlin.math.abs(pc.scale / s - 1f) < 0.01f
            if (!fresh) {
                if (calm) {
                    pc = buildCache(i, sig, w, h) ?: return false
                } else {
                    val wait = if (now - scaleChangedAt <= 200) 280L else (CACHE_CALM_MS - contentAge).coerceIn(50L, CACHE_CALM_MS) + 30L
                    removeCallbacks(cacheRetry); postDelayed(cacheRetry, wait)
                    // Same content, only the zoom moved (pinch in progress): stretch the old picture for now.
                    if (pc == null || pc.sig != sig) return false
                }
            }
            pc ?: return false
            pageRegion(i, region)
            val dst = RectF(region); m.mapRect(dst)
            if (fresh || pc.scale == s) {   // 1:1 on whole pixels stays sharp
                val l = kotlin.math.round(dst.left); val t = kotlin.math.round(dst.top)
                dst.set(l, t, l + pc.bmp.width, t + pc.bmp.height)
            }
            c.drawBitmap(pc.bmp, null, dst, bmpPaint)
            return true
        }

        private fun buildCache(i: Int, sig: Long, w: Int, h: Int): PageCache? {
            // Keep a few pages around the current one; drop the far ones first.
            if (pageCache.size >= 3 && i !in pageCache) {
                val far = pageCache.keys.maxByOrNull { kotlin.math.abs(it - i) }; if (far != null) dropCache(far)
            }
            val old = pageCache[i]
            val bmp = if (old != null && old.bmp.width == w && old.bmp.height == h) old.bmp.also { it.eraseColor(0) }
                else runCatching { android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888) }.getOrNull() ?: return null
            if (old != null && old.bmp !== bmp) old.bmp.recycle()
            pageRegion(i, region)
            val tm = Matrix().apply { setTranslate(-region.left, -region.top); postScale(s, s) }
            val bc = Canvas(bmp); bc.concat(tm)
            drawPageContent(bc, i, tm, selMoving, region.left, region.right)
            return PageCache(bmp, s, sig).also { pageCache[i] = it }
        }

        private fun dropCache(i: Int) { pageCache.remove(i)?.bmp?.recycle() }

        /** When nothing moves, prepare the page just below (or above) so scrolling onto it needs no drawing. */
        private val prefetch = Runnable {
            if (!pageCacheOn || !scroller.isFinished || gesturing || penPointer != -1 || !selEmpty() || pageCache.size >= 3) return@Runnable
            val cur = currentPage()
            for (i in intArrayOf(cur + 1, cur - 1)) {
                if (i !in 0 until pages || pageCache[i] != null) continue
                val w = ((PAGE_W + 80f) * s).toInt(); val h = ((PAGE_H + GAP) * s).toInt()
                if (w.toLong() * h > 14_000_000L) return@Runnable
                pageRegion(i, region); val sig = pageSig(i, region, false)
                lastSig[i] = sig; sigChangedAt[i] = 0L
                buildCache(i, sig, w, h); break
            }
        }
        fun clearCache() { for (k in pageCache.keys.toList()) dropCache(k); lastSig.clear() }

        override fun onDraw(c: Canvas) {
            val visTop = (0f - ty) / s; val visBottom = (height - ty) / s
            val visLeft = (0f - tx) / s; val visRight = (width - tx) / s
            val moving = selMoving
            val selT = Matrix().apply { setScale(selKx, selKy, selAx, selAy); postTranslate(selDx, selDy) }
            val now = android.os.SystemClock.uptimeMillis()
            if (s != lastScale) { lastScale = s; scaleChangedAt = now }
            // Each visible page: from its cached picture when nothing on it changed lately, else drawn directly.
            for (i in 0 until pages) {
                val top = pageTop(i)
                if (top > visBottom || top + PAGE_H < visTop) continue
                pageRegion(i, region)
                val sig = pageSig(i, region, moving)
                // A page seen for the first time is not "being edited": only a real change delays its picture.
                if (sig != lastSig[i]) { sigChangedAt[i] = if (lastSig[i] == null) 0L else now; lastSig[i] = sig }
                if (!drawCached(c, i, sig, now)) {
                    c.save(); c.concat(m); c.clipRect(region); drawPageContent(c, i, m, moving, visLeft, visRight); c.restore()
                }
            }
            drawMovingNoteInk(c)
            c.save(); c.concat(m)
            if (moving) for (it in items) if (selItems.any { x -> x === it }) { c.save(); c.concat(selT); itemPainter.draw(c, it); c.restore() }
            preview?.let { renderer.draw(c, it, m) }   // the snapped shape while the pen is still down
            if (!selEmpty()) {
                val t = selT
                if (moving) {
                    c.save(); c.concat(t)
                    val full = Matrix(m).apply { preConcat(t) }
                    for (hlPass in booleanArrayOf(true, false)) for (st in selection)
                        if (Families.isHighlighter(st.brush.family) == hlPass) renderer.draw(c, st, full)
                    c.restore()
                }
                val r = RectF(selBounds); t.mapRect(r)
                val pad = 8 * d / s
                r.inset(-pad, -pad)
                selPaint.strokeWidth = 1.5f * d / s
                selPaint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(8 * d / s, 6 * d / s), 0f)
                c.drawRect(r, selPaint)
                // Corner handles scale; side handles stretch / squash in one direction (owner, 2026-12-08).
                val hp = selHandlePts(r); selPaint.pathEffect = null
                for (k in 0 until 8) {
                    if (!selHandleShown(k, r)) continue
                    val rad = (if (k < 4) 7f else 5.5f) * d / s
                    c.drawCircle(hp[2 * k], hp[2 * k + 1], rad, handlePaint); c.drawCircle(hp[2 * k], hp[2 * k + 1], rad, selPaint)
                }
            }
            if (lassoPts.size >= 4) {
                lassoPath.reset(); lassoPath.moveTo(lassoPts[0], lassoPts[1])
                if (lassoMode == LassoMode.RECT) {
                    val x1 = lassoPts[lassoPts.size - 2]; val y1 = lassoPts[lassoPts.size - 1]
                    lassoPath.lineTo(x1, lassoPts[1]); lassoPath.lineTo(x1, y1); lassoPath.lineTo(lassoPts[0], y1); lassoPath.close()
                } else { var i = 2; while (i < lassoPts.size) { lassoPath.lineTo(lassoPts[i], lassoPts[i + 1]); i += 2 } }
                selPaint.strokeWidth = 1.5f * d / s
                selPaint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(8 * d / s, 6 * d / s), 0f)
                c.drawPath(lassoPath, selPaint)
            }
            c.restore()
            drawShapeUi(c)
            if (pageCacheOn) { removeCallbacks(prefetch); postDelayed(prefetch, 400) }
        }

        private val slidePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val slideWait = Paint().apply { color = 0xFFF1F3F6.toInt() }
        private val slideEdge = Paint().apply { color = 0xFFD5DAE1.toInt(); strokeWidth = 1.2f }
        private val slideRect = RectF(); private val below = RectF()

        /**
         * The page's background: its PDF page (fitted to the page width, at the top), with the paper pattern
         * in the space left under it; or just the paper pattern. [thumbPx] > 0: a thumbnail of that width,
         * rendered right away instead of in the background.
         */
        fun drawBackground(c: Canvas, i: Int, p: RectF, thumbPx: Int) {
            val bg = pdfBg[i]
            if (bg == null || bg.w <= 0f || bg.h <= 0f) { drawPattern(c, p); return }
            val k = minOf(p.width() / bg.w, p.height() / bg.h)
            val w = bg.w * k; val h = bg.h * k
            slideRect.set(p.centerX() - w / 2, p.top, p.centerX() + w / 2, p.top + h)
            val bmp = if (thumbPx > 0) pdf.renderSmall(bg, thumbPx) else pdf.get(bg, w * s)
            if (bmp != null) c.drawBitmap(bmp, null, slideRect, slidePaint) else c.drawRect(slideRect, slideWait)
            if (p.bottom - slideRect.bottom > RULE) {
                c.drawLine(p.left, slideRect.bottom, p.right, slideRect.bottom, slideEdge)
                below.set(p.left, slideRect.bottom, p.right, p.bottom); drawPattern(c, below)
            }
        }

        fun drawPattern(c: Canvas, p: RectF) {
            when (paper) {
                Paper.BLANK -> Unit
                Paper.LINED -> {
                    var y = p.top + 3 * RULE
                    while (y < p.bottom - RULE) { c.drawLine(p.left, y, p.right, y, rulePaint); y += RULE }
                }
                Paper.GRID -> {
                    var y = p.top + RULE
                    while (y < p.bottom) { c.drawLine(p.left, y, p.right, y, gridPaint); y += RULE }
                    var x = p.left + RULE
                    while (x < p.right) { c.drawLine(x, p.top, x, p.bottom, gridPaint); x += RULE }
                }
                Paper.DOTS -> {
                    var y = p.top + RULE
                    while (y < p.bottom) {
                        var x = p.left + RULE
                        while (x < p.right) { c.drawCircle(x, y, 1.8f, dotPaint); x += RULE }
                        y += RULE
                    }
                }
            }
        }
    }
}

/** Copied ink and items (app-wide, so they can be pasted into another note). Shapes / groups keyed by stroke index. */
private class Clip(val strokes: List<Stroke>, val shapes: Map<Int, Shape>, val groups: Map<Int, Long>,
                   val items: List<PageItem>, val media: java.io.File?, val bounds: RectF)
private var clipboard: Clip? = null
