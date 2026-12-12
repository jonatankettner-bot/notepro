package com.gever.notepro

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/**
 * One note page whose background is page [index] of an imported PDF ([file] in the note's media folder).
 * [w] x [h] = the PDF page size in points; the page is fitted inside the note page, top-aligned, so a
 * landscape slide sits at the top and leaves ruled space under it for notes.
 */
data class PdfBg(val file: String, val index: Int, val w: Float, val h: Float) {
    fun toJson(page: Int): JSONObject = JSONObject().put("page", page).put("file", file).put("index", index).put("w", w.toDouble()).put("h", h.toDouble())

    companion object {
        fun mapToJson(map: Map<Int, PdfBg>): String = JSONArray().apply { for ((p, bg) in map.toSortedMap()) put(bg.toJson(p)) }.toString()
        fun mapFromJson(json: String?): Map<Int, PdfBg> {
            if (json.isNullOrBlank()) return emptyMap()
            return runCatching {
                val a = JSONArray(json)
                (0 until a.length()).associate { i ->
                    val o = a.getJSONObject(i)
                    o.getInt("page") to PdfBg(o.getString("file"), o.getInt("index"), o.getDouble("w").toFloat(), o.getDouble("h").toFloat())
                }
            }.getOrDefault(emptyMap())
        }
    }
}

/** Copying a PDF into a note: done off the UI thread by the caller. */
object PdfImport {
    /** The file's name without ".pdf", for the note title. */
    fun displayName(ctx: Context, uri: Uri): String? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()?.removeSuffix(".pdf")?.removeSuffix(".PDF")?.takeIf { it.isNotBlank() }

    /** Copies the PDF into [mediaDir] and reads its page sizes. Null if it cannot be opened (e.g. password). */
    fun copyIn(ctx: Context, uri: Uri, mediaDir: File): Pair<String, List<PdfBg>>? {
        val name = UUID.randomUUID().toString() + ".pdf"
        val f = File(mediaDir, name)
        val ok = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { inp -> f.outputStream().use { inp.copyTo(it) } } != null
        }.getOrDefault(false)
        if (!ok) { f.delete(); return null }
        val pages = runCatching {
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { r ->
                    List(r.pageCount) { i -> r.openPage(i).use { p -> PdfBg(name, i, p.width.toFloat(), p.height.toFloat()) } }
                }
            }
        }.getOrNull()
        if (pages.isNullOrEmpty()) { f.delete(); return null }
        return name to pages
    }
}

/**
 * Renders PDF pages for page backgrounds: one background thread, a cache bounded by memory.
 * PdfRenderer is not thread-safe, so every use goes through [lock].
 */
class PdfBackgrounds(private val dir: () -> File?, private val onReady: () -> Unit) {
    private val lock = Any()
    private val open = HashMap<String, Pair<ParcelFileDescriptor, PdfRenderer>>()
    private val cache = object : LruCache<String, Bitmap>(160 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pending = HashSet<String>()
    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var closed = false

    private fun key(bg: PdfBg) = bg.file + "#" + bg.index

    /** Width in pixels of the page's picture that is ready to draw (0 = none yet): part of the page's signature. */
    fun readyWidth(bg: PdfBg) = cache.get(key(bg))?.width ?: 0

    /**
     * The page's picture for a page [screenPx] pixels wide on screen. Returns what is ready (maybe softer, or
     * null) and renders a sharper one in the background when needed; onReady fires when it is done.
     */
    fun get(bg: PdfBg, screenPx: Float): Bitmap? {
        val k = key(bg)
        val have = cache.get(k)
        val want = wantWidth(bg, screenPx)
        if ((have == null || have.width < want) && !closed && pending.add(k)) {
            exec.execute {
                val bmp = render(bg, want)
                main.post {
                    pending.remove(k)
                    if (bmp != null && !closed && (cache.get(k)?.width ?: 0) < bmp.width) { cache.put(k, bmp); onReady() }
                }
            }
        }
        return have
    }

    /** Page width on screen rounded up to a step of 512 px, at least MIN_W, and at most MAX_PIXELS in all. */
    private fun wantWidth(bg: PdfBg, screenPx: Float): Int {
        var w = ((screenPx / 512f).toInt() + 1) * 512
        w = maxOf(w, MIN_W)
        val cap = kotlin.math.sqrt(MAX_PIXELS * bg.w / bg.h).toInt()
        return minOf(w, cap)
    }

    /** A small picture right now, for thumbnails (library card, pages panel). */
    fun renderSmall(bg: PdfBg, widthPx: Int): Bitmap? {
        cache.get(key(bg))?.let { return it }
        // On the UI thread never wait for the renderer (it may be busy with a big page): ask for the page in the
        // background and leave it out of this thumbnail; the next autosave has it (code-session handoff, 2026-12-12).
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) { get(bg, MIN_W.toFloat()); return null }
        return render(bg, widthPx)
    }

    private fun render(bg: PdfBg, widthPx: Int): Bitmap? = synchronized(lock) {
        if (closed) return null
        runCatching {
            val r = renderer(bg.file) ?: return null
            r.openPage(bg.index).use { p ->
                val w = widthPx
                val h = (widthPx * p.height.toFloat() / p.width).toInt().coerceAtLeast(1)
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.WHITE)
                    p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }.getOrNull()
    }

    private fun renderer(file: String): PdfRenderer? {
        open[file]?.let { return it.second }
        val f = File(dir() ?: return null, file).takeIf { it.exists() } ?: return null
        val fd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        val r = runCatching { PdfRenderer(fd) }.getOrElse { fd.close(); return null }
        open[file] = fd to r
        return r
    }

    fun close() {
        closed = true
        exec.shutdown()
        synchronized(lock) { for ((fd, r) in open.values) { runCatching { r.close() }; runCatching { fd.close() } }; open.clear() }
        cache.evictAll()
    }

    companion object {
        /** Smallest picture width: sharp enough at the usual zoom on the tablet. */
        const val MIN_W = 2048
        /** Largest picture in pixels (~48 MB): zooming further shows it slightly soft. */
        const val MAX_PIXELS = 12_000_000.0
    }
}
