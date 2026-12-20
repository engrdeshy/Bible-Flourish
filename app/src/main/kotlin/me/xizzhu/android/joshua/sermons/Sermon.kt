package me.xizzhu.android.joshua.sermons

import android.graphics.Typeface
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.CharacterStyle
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import org.json.JSONArray
import org.json.JSONObject

internal enum class Format(val label: String) {
    Bold("Bold"), Italic("Italic"), Underline("Underline"), Heading("Heading");

    fun span(): CharacterStyle = when (this) {
        Bold -> StyleSpan(Typeface.BOLD)
        Italic -> StyleSpan(Typeface.ITALIC)
        Underline -> UnderlineSpan()
        Heading -> RelativeSizeSpan(1.35f)
    }

    private fun matches(span: CharacterStyle) = when (this) {
        Bold -> span is StyleSpan && span.style == Typeface.BOLD
        Italic -> span is StyleSpan && span.style == Typeface.ITALIC
        Underline -> span is UnderlineSpan
        Heading -> span is RelativeSizeSpan
    }

    fun spans(text: Spanned) = text.getSpans(0, text.length, CharacterStyle::class.java)
        .filter { matches(it) && text.getSpanFlags(it) and Spanned.SPAN_COMPOSING == 0 }

    fun toggle(text: Spannable, start: Int, end: Int) {
        val affected = spans(text).filter { text.getSpanStart(it) < end && text.getSpanEnd(it) > start }
        val remove = affected.any { text.getSpanStart(it) <= start && text.getSpanEnd(it) >= end }
        for (old in affected) {
            val left = text.getSpanStart(old)
            val right = text.getSpanEnd(old)
            text.removeSpan(old)
            if (left < start) text.setSpan(span(), left, start, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (right > end) text.setSpan(span(), end, right, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (!remove) text.setSpan(span(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

internal data class Sermon(
    val id: String,
    val title: String = "",
    val body: Spanned = SpannableStringBuilder(),
    val pinned: Boolean = false,
    val modified: Long = System.currentTimeMillis()
) {
    fun json(): JSONObject {
        val styles = JSONArray()
        for (format in Format.values()) for (span in format.spans(body)) {
            styles.put(JSONArray().put(format.name).put(body.getSpanStart(span)).put(body.getSpanEnd(span)))
        }
        return JSONObject().put("id", id).put("title", title).put("body", body.toString())
            .put("styles", styles).put("modified", modified).put("pinned", pinned)
    }

    companion object {
        fun parse(data: JSONObject): Sermon {
            val body = SpannableStringBuilder(data.getString("body"))
            val styles = data.getJSONArray("styles")
            for (i in 0 until styles.length()) {
                val row = styles.getJSONArray(i)
                body.setSpan(Format.valueOf(row.getString(0)).span(), row.getInt(1), row.getInt(2),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            return Sermon(data.getString("id"), data.getString("title"), body,
                data.getBoolean("pinned"), data.getLong("modified"))
        }
    }
}

internal class SermonStore(directory: File) {
    private val file = AtomicFile(File(directory, "sermons.json"))

    fun read(): List<Sermon> {
        val bytes = try { file.readFully() } catch (_: FileNotFoundException) { return emptyList() }
        val data = JSONArray(bytes.toString(Charsets.UTF_8))
        return List(data.length()) { Sermon.parse(data.getJSONObject(it)) }
    }

    fun save(notes: List<Sermon>) {
        val data = JSONArray()
        notes.forEach { data.put(it.json()) }
        val stream = file.startWrite()
        try {
            stream.write(data.toString().toByteArray())
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }
}
