package me.xizzhu.android.joshua.sermons

import android.content.Intent
import me.xizzhu.android.joshua.backup.Records
import me.xizzhu.android.joshua.backup.rows
import org.json.JSONArray
import android.graphics.Typeface
import android.os.Bundle
import android.text.*
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import me.xizzhu.android.joshua.R
import me.xizzhu.android.joshua.core.BibleReadingManager
import me.xizzhu.android.joshua.core.VerseIndex
import me.xizzhu.android.joshua.infra.applySystemBarInsets
import me.xizzhu.android.joshua.reading.ReadingActivity

@AndroidEntryPoint
class SermonActivity : AppCompatActivity() {
    @Inject lateinit var bible: BibleReadingManager
    private lateinit var store: SermonStore
    private lateinit var root: LinearLayout
    private lateinit var toolbar: MaterialToolbar
    private var notes = emptyList<Sermon>()
    private var current: Sermon? = null
    private var editor: EditText? = null
    private var heading: EditText? = null
    private var query = ""
    private var dirty = false
    private var opening = false
    private val autosave = Runnable { save() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        store = SermonStore(noBackupFilesDir)
        try {
            notes = synchronized(Records.lock) { store.read() }
        } catch (_: Exception) {
            message("Could not read sermon notes. Your file has been left unchanged.")
            finish()
            return
        }
        root = column()
        toolbar = MaterialToolbar(this).apply {
            setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
            setNavigationIconTint(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface))
            navigationContentDescription = "Back"
            setNavigationOnClickListener { back() }
        }
        root.addView(toolbar, MATCH_PARENT, WRAP_CONTENT)
        setContentView(root)
        applySystemBarInsets(root)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = back()
        })
        query = state?.getString("query").orEmpty()
        val id = state?.getString("id")
        val note = notes.find { it.id == id }
        when {
            state?.getBoolean("editing") == true && id != null -> {
                edit(note ?: Sermon(id))
                editor?.let { it.setSelection(state.getInt("cursor").coerceIn(0, it.length())) }
            }
            note != null -> read(note)
            else -> library()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        save()
        outState.putString("query", query)
        outState.putString("id", current?.id)
        outState.putBoolean("editing", editor != null)
        outState.putInt("cursor", editor?.selectionStart ?: 0)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        if (::root.isInitialized) save()
        super.onPause()
    }

    private fun back() {
        if (current == null) finish() else if (save()) library()
    }

    private fun changed() {
        dirty = true
        root.removeCallbacks(autosave)
        root.postDelayed(autosave, 1200)
    }

    private fun save(): Boolean {
        root.removeCallbacks(autosave)
        if (!dirty) return true
        val note = current ?: return true
        val updated = note.copy(title = heading!!.text.toString(), body = SpannedString(editor!!.text),
            modified = System.currentTimeMillis())
        if (updated.title.isBlank() && updated.body.isBlank() && notes.none { it.id == note.id }) return true
        if (!commit(notes.filterNot { it.id == note.id } + updated)) return false
        current = updated
        dirty = false
        return true
    }

    private fun commit(updated: List<Sermon>): Boolean = try {
        val saved = Records(noBackupFilesDir).saveEdits("sermons",
            JSONArray(notes.map { it.json() }), JSONArray(updated.map { it.json() }))
        notes = saved.rows().map { Sermon.parse(it) }
        true
    } catch (_: Exception) {
        message("Could not save. Check storage or copy your draft before reopening a changed note.")
        false
    }

    private fun reset(note: Sermon?, title: String) {
        WindowCompat.getInsetsController(window, root).hide(WindowInsetsCompat.Type.ime())
        root.removeViews(1, root.childCount - 1)
        toolbar.menu.clear()
        toolbar.title = title
        current = note
        editor = null
        heading = null
        dirty = false
    }

    private fun action(label: String, visible: Boolean = true, run: () -> Unit) {
        toolbar.menu.add(label).apply {
            setShowAsAction(if (visible) android.view.MenuItem.SHOW_AS_ACTION_ALWAYS else android.view.MenuItem.SHOW_AS_ACTION_NEVER)
            setOnMenuItemClickListener { run(); true }
        }
    }

    private fun library() {
        reset(null, getString(R.string.action_sermons))
        action("+ New") { edit(Sermon(UUID.randomUUID().toString())) }
        if (notes.isNotEmpty()) action("Delete multiple sermons", false) {
            val choices = notes.sortedByDescending { it.modified }
            val checked = BooleanArray(choices.size)
            val labels = choices.map { it.title.ifBlank { "Untitled sermon" } + "\n" + it.body.toString().take(80) }.toTypedArray()
            MaterialAlertDialogBuilder(this).setTitle("Select sermons")
                .setMultiChoiceItems(labels, checked) { _, i, value -> checked[i] = value }
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Review") { _, _ ->
                    val ids = choices.filterIndexed { i, _ -> checked[i] }.map { it.id }.toSet()
                    if (ids.isNotEmpty()) MaterialAlertDialogBuilder(this)
                        .setTitle("Delete ${ids.size} selected sermons?")
                        .setMessage("This cannot be undone.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Delete") { _, _ ->
                            if (commit(notes.filterNot { it.id in ids })) library()
                        }.show()
                }.show()
        }
        val search = field("Search sermons", 16).apply {
            setSingleLine()
            setText(query)
        }
        root.addView(search, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(dp(20), 0, dp(20), dp(6))
        })
        val list = page(1160)
        fun filter() {
            list.removeAllViews()
            val found = notes.filter {
                it.title.contains(query.trim(), true) || it.body.contains(query.trim(), true)
            }.sortedWith(compareByDescending<Sermon> { it.pinned }.thenByDescending { it.modified })
            if (found.isEmpty()) {
                list.addView(label(if (notes.isEmpty()) "Prepare your first sermon" else "No matching sermons", 23, true))
                if (notes.isEmpty()) {
                    list.addView(label("Write an outline, format key points and tap Bible references in reading view.", 17))
                    list.addView(button("New sermon") { edit(Sermon(UUID.randomUUID().toString())) })
                }
                return
            }
            val columns = (resources.configuration.screenWidthDp / 320).coerceIn(1, 3)
            for (group in found.chunked(columns)) {
                val row = LinearLayout(this)
                list.addView(row, MATCH_PARENT, WRAP_CONTENT)
                repeat(columns) { index ->
                    val note = group.getOrNull(index)
                    val view = if (note == null) View(this) else card(note)
                    row.addView(view, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                        setMargins(dp(5), dp(6), dp(5), dp(6))
                    })
                }
            }
        }
        search.doAfterTextChanged { query = it.toString(); filter() }
        filter()
    }

    private fun card(note: Sermon) = MaterialCardView(this).apply {
        radius = dp(18).toFloat()
        val details = column().apply {
            setPadding(dp(14), dp(10), dp(14), dp(12))
            val date = DateFormat.getDateInstance().format(Date(note.modified))
            addView(label((if (note.pinned) "Pinned  ·  " else "") + date, 13, true).apply {
                setTextColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
            })
            addView(label(note.title.ifBlank { "Untitled sermon" }, 20, true).apply { maxLines = 2 })
            addView(label(note.body.toString().take(240), 16).apply {
                maxLines = 5
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        addView(details)
        setOnClickListener { read(note) }
    }

    private fun read(note: Sermon) {
        reset(note, "Sermon")
        action("Edit") { edit(note) }
        action(if (note.pinned) "Unpin" else "Pin", false) {
            val updated = note.copy(pinned = !note.pinned, modified = System.currentTimeMillis())
            if (commit(notes.map { if (it.id == note.id) updated else it })) read(updated)
        }
        action("Delete", false) {
            MaterialAlertDialogBuilder(this).setTitle("Delete this sermon?")
                .setMessage("This will permanently remove the note from this device.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete") { _, _ ->
                    if (commit(notes.filterNot { it.id == note.id })) library()
                }.show()
        }
        val content = page()
        content.addView(linked(note.title.ifBlank { "Untitled sermon" }, 27, true))
        content.addView(label(DateFormat.getDateTimeInstance().format(Date(note.modified)), 14))
        content.addView(linked(note.body, 20, false))
    }

    private fun linked(value: CharSequence, size: Int, bold: Boolean): TextView {
        val text = SpannableStringBuilder(value.toString())
        if (value is Spanned) for (format in Format.values()) for (span in format.spans(value)) {
            text.setSpan(format.span(), value.getSpanStart(span), value.getSpanEnd(span), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        for ((range, verse) in Scripture.references(text)) {
            text.setSpan(object : ClickableSpan() {
                override fun onClick(widget: View) = open(verse)
            }, range.first, range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return label(text, size, bold).apply { movementMethod = LinkMovementMethod.getInstance() }
    }

    private fun open(index: VerseIndex) {
        if (opening) return
        opening = true
        lifecycleScope.launch {
            try {
                val translation = bible.currentTranslation().first()
                val chapter = bible.readVerses(translation, index.bookIndex, index.chapterIndex)
                if (chapter.none { it.verseIndex == index && it.text.text.isNotBlank() }) {
                    message("Verse unavailable in the selected translation.")
                } else {
                    bible.saveCurrentVerseIndex(index)
                    startActivity(Intent(this@SermonActivity, ReadingActivity::class.java))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message("Could not open this verse. Check your translation.")
            } finally {
                opening = false
            }
        }
    }

    private fun edit(note: Sermon) {
        reset(note, if (notes.any { it.id == note.id }) "Edit sermon" else "New sermon")
        action("Done") {
            if (save()) {
                val saved = notes.find { it.id == note.id }
                if (saved == null) library() else read(saved)
            }
        }
        val body = field("Write your sermon…", 19).apply {
            setText(note.body)
            gravity = Gravity.TOP or Gravity.START
            minLines = 5
        }
        editor = body
        val tools = LinearLayout(this).apply { setPadding(dp(12), 0, dp(12), 0) }
        for (format in Format.values()) {
            val styled = SpannableStringBuilder(format.label).apply {
                setSpan(format.span(), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            tools.addView(button(styled) {
                val start = minOf(body.selectionStart, body.selectionEnd)
                val end = maxOf(body.selectionStart, body.selectionEnd)
                if (!body.hasFocus() || start < 0 || start == end) {
                    message("Select sermon text first, then tap a style.")
                } else {
                    format.toggle(body.text, start, end)
                    changed()
                }
            })
        }
        tools.addView(button("• List") {
            body.requestFocus()
            val caret = body.selectionStart.coerceAtLeast(0)
            val line = body.text.substring(0, caret).lastIndexOf('\n') + 1
            if (body.text.startsWith("• ", line)) body.text.delete(line, line + 2)
            else body.text.insert(line, "• ")
        })
        root.addView(HorizontalScrollView(this).apply { addView(tools) }, MATCH_PARENT, WRAP_CONTENT)
        val content = page()
        heading = field("Sermon title", 25).apply {
            setTypeface(typeface, Typeface.BOLD)
            setText(note.title)
            doAfterTextChanged { changed() }
        }
        content.addView(heading, MATCH_PARENT, WRAP_CONTENT)
        if (note.body.isEmpty()) content.addView(label("Select text to format it. Tap Done to open links like John 3:16.", 14))
        content.addView(body, MATCH_PARENT, WRAP_CONTENT)
        body.doAfterTextChanged { changed() }
    }

    private fun field(prompt: String, size: Int) = EditText(this).apply {
        hint = prompt
        textSize = size.toFloat()
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        isSaveEnabled = false
        setLineSpacing(0f, 1.15f)
    }

    private fun page(maxWidth: Int = 760): LinearLayout {
        val content = column()
        val margin = dp(16 + ((resources.configuration.screenWidthDp - maxWidth) / 2).coerceAtLeast(0))
        content.setPadding(margin, dp(8), margin, dp(48))
        root.addView(ScrollView(this).apply { addView(content, MATCH_PARENT, WRAP_CONTENT) },
            LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        return content
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun label(value: CharSequence, size: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(4), dp(6), dp(4), dp(6))
        setLineSpacing(0f, 1.18f)
    }

    private fun button(value: CharSequence, run: () -> Unit) =
        MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = value
            isAllCaps = false
            setOnClickListener { run() }
        }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun message(value: String) = Toast.makeText(this, value, Toast.LENGTH_LONG).show()
}
