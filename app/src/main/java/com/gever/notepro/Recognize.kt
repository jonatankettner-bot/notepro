package com.gever.notepro

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink
import com.google.mlkit.vision.digitalink.recognition.RecognitionContext
import com.google.mlkit.vision.digitalink.recognition.WritingArea

/**
 * Handwriting → text with Google ML Kit's on-device recognizer (lessons round 8: Notability read Hebrew as
 * "Plo pile"; here Hebrew is the default). The language model (a few MB) downloads once, then works offline.
 * Each line is recognised on its own (one-line input is what the recognizer is best at).
 */
object HandwritingReader {
    /** Strokes of one line: each stroke = x, y, t triples. */
    class Line(val strokes: List<FloatArray>, val width: Float, val height: Float)

    fun modelFor(lang: String): DigitalInkRecognitionModel? = runCatching {
        DigitalInkRecognitionModel.builder(DigitalInkRecognitionModelIdentifier.fromLanguageTag(lang)!!).build()
    }.getOrNull()

    fun isDownloaded(lang: String, done: (Boolean) -> Unit) {
        val m = modelFor(lang) ?: return done(false)
        RemoteModelManager.getInstance().isModelDownloaded(m).addOnSuccessListener { done(it) }.addOnFailureListener { done(false) }
    }

    fun download(lang: String, done: (String?) -> Unit) {
        val m = modelFor(lang) ?: return done("השפה לא נתמכת")
        RemoteModelManager.getInstance().download(m, DownloadConditions.Builder().build())
            .addOnSuccessListener { done(null) }
            .addOnFailureListener { done("ההורדה נכשלה (צריך חיבור לאינטרנט בפעם הראשונה)") }
    }

    /** Candidates per line (best first), or an error message. */
    fun recognize(lang: String, lines: List<Line>, done: (List<List<String>>?, String?) -> Unit) {
        val m = modelFor(lang) ?: return done(null, "השפה לא נתמכת")
        val rec = DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(m).build())
        val out = ArrayList<List<String>>()
        var pre = ""
        fun next(i: Int) {
            if (i >= lines.size) { rec.close(); done(out, null); return }
            val l = lines[i]
            val ink = Ink.builder()
            for (st in l.strokes) {
                val sb = Ink.Stroke.builder()
                var k = 0
                while (k + 2 < st.size) { sb.addPoint(Ink.Point.create(st[k], st[k + 1], st[k + 2].toLong())); k += 3 }
                ink.addStroke(sb.build())
            }
            val ctx = RecognitionContext.builder().setPreContext(pre).setWritingArea(WritingArea(l.width, l.height)).build()
            rec.recognize(ink.build(), ctx)
                .addOnSuccessListener { r ->
                    val c = r.candidates.map { it.text }.filter { it.isNotBlank() }.distinct().take(6)
                    out += c.ifEmpty { listOf("") }
                    pre = (pre + " " + (c.firstOrNull() ?: "")).takeLast(20)
                    next(i + 1)
                }
                .addOnFailureListener { rec.close(); done(null, "הזיהוי נכשל") }
        }
        next(0)
    }
}
