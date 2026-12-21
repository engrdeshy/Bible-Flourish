/*
 * Copyright (C) 2023 Xizhi Zhu
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package me.xizzhu.android.joshua.annotated.notes

import android.app.Application
import android.os.Bundle
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.activity.viewModels
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import me.xizzhu.android.joshua.R
import me.xizzhu.android.joshua.annotated.AnnotatedVerseItem
import me.xizzhu.android.joshua.annotated.AnnotatedVerseActivity
import me.xizzhu.android.joshua.annotated.AnnotatedVerseViewModel
import me.xizzhu.android.joshua.core.BibleReadingManager
import me.xizzhu.android.joshua.core.provider.CoroutineDispatcherProvider
import me.xizzhu.android.joshua.core.Note
import me.xizzhu.android.joshua.core.Settings
import me.xizzhu.android.joshua.core.SettingsManager
import me.xizzhu.android.joshua.core.VerseAnnotationManager
import me.xizzhu.android.joshua.core.provider.TimeProvider
import me.xizzhu.android.joshua.reading.ReadingActivity
import javax.inject.Inject

@HiltViewModel
class NotesViewModel @Inject constructor(
    bibleReadingManager: BibleReadingManager,
    private val notesManager: VerseAnnotationManager<Note>,
    settingsManager: SettingsManager,
    coroutineDispatcherProvider: CoroutineDispatcherProvider,
    timeProvider: TimeProvider,
    application: Application
) : AnnotatedVerseViewModel<Note>(
    bibleReadingManager = bibleReadingManager,
    verseAnnotationManager = notesManager,
    noItemText = R.string.text_no_notes,
    settingsManager = settingsManager,
    coroutineDispatcherProvider = coroutineDispatcherProvider,
    timeProvider = timeProvider,
    application = application
) {
    suspend fun deleteSelected(items: List<AnnotatedVerseItem.Note>) {
        try {
            for (item in items) {
                val current = notesManager.read(item.verseIndex)
                if (current.note == item.note) notesManager.remove(item.verseIndex)
            }
        } finally {
            loadAnnotatedVerses()
        }
    }

    override fun buildAnnotatedVerseItem(
        settings: Settings,
        verseAnnotation: Note,
        bookName: String,
        bookShortName: String,
        verseText: String,
        sortOrder: Int
    ): AnnotatedVerseItem = AnnotatedVerseItem.Note(
        settings = settings,
        verseIndex = verseAnnotation.verseIndex,
        bookShortName = bookShortName,
        verseText = verseText,
        note = verseAnnotation.note
    )
}

@AndroidEntryPoint
class NotesActivity : AnnotatedVerseActivity<Note, NotesViewModel>(R.string.title_notes) {
    override val viewModel: NotesViewModel by viewModels()

    override fun initializeView() {
        super.initializeView()
        viewBinding.toolbar.menu.add("Delete multiple notes").setOnMenuItemClickListener {
            lifecycleScope.launch {
                val notes = viewModel.viewState().first { !it.loading }.items.filterIsInstance<AnnotatedVerseItem.Note>()
                if (notes.isEmpty()) {
                    Toast.makeText(this@NotesActivity, R.string.text_no_notes, Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val checked = BooleanArray(notes.size)
                val labels = notes.map { it.textForDisplay.toString().take(36) + "\n" + it.note.take(100) }.toTypedArray()
                val picker = MaterialAlertDialogBuilder(this@NotesActivity).setTitle("Select notes")
                    .setMultiChoiceItems(labels, checked) { _, i, selected -> checked[i] = selected }
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Review", null).create()
                picker.show()
                picker.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                    val selected = notes.filterIndexed { i, _ -> checked[i] }
                    if (selected.isNotEmpty()) {
                        MaterialAlertDialogBuilder(this@NotesActivity)
                            .setTitle("Delete ${selected.size} selected notes?")
                            .setMessage("This cannot be undone. Bookmarks and highlights will stay.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Delete") { _, _ ->
                                picker.dismiss()
                                lifecycleScope.launch {
                                    try {
                                        viewModel.deleteSelected(selected)
                                    } catch (_: Exception) {
                                        Toast.makeText(this@NotesActivity, "Some notes could not be deleted.", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }.show()
                    }
                }
            }
            true
        }
    }

    override fun extrasForOpeningVerse(): Bundle = ReadingActivity.bundleForOpenNote()
}
