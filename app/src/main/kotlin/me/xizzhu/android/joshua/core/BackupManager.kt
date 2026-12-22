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

package me.xizzhu.android.joshua.core

import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.*
import me.xizzhu.android.joshua.core.repository.ReadingProgressRepository
import me.xizzhu.android.joshua.core.repository.VerseAnnotationRepository
import me.xizzhu.android.joshua.utils.mergeSort
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.xizzhu.android.joshua.backup.*
import org.json.JSONObject
import java.io.OutputStream

class BackupManager(private val serializer: Serializer,
                    private val bookmarkRepository: VerseAnnotationRepository<Bookmark>,
                    private val highlightRepository: VerseAnnotationRepository<Highlight>,
                    private val noteRepository: VerseAnnotationRepository<Note>,
                    private val readingProgressRepository: ReadingProgressRepository,
                    private val directory: File? = null) {
    private val records = directory?.let { Records(it) }
    private val operations = Mutex()
    interface Serializer {
        fun serialize(data: Data): String

        fun deserialize(content: String): Data
    }

    data class Data(val bookmarks: List<Bookmark>, val highlights: List<Highlight>,
                    val notes: List<Note>, val readingProgress: ReadingProgress)

    suspend fun exportBackup(to: OutputStream, password: CharArray) = withContext(Dispatchers.IO) {
        val bytes = java.io.ByteArrayOutputStream()
        backup(bytes)
        to.write(BackupCipher.export(bytes.toByteArray(), password).toByteArray())
    }

    suspend fun importBackup(from: InputStream, password: CharArray) = withContext(Dispatchers.IO) {
        val data = from.readBytes().toString(Charsets.UTF_8)
        val plain = BackupCipher.import(data, password)
        try { restore(plain.inputStream()) } finally { plain.fill(0) }
    }

    internal suspend fun backup(to: OutputStream) = withContext(Dispatchers.IO) {
        operations.withLock {
            val base = prepareForBackup()
            val full = records?.snapshot(base)?.also(Records::validate)?.toString() ?: base
            to.write(full.toByteArray(Charsets.UTF_8))
        }
    }

    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    internal suspend fun prepareForBackup(): String = withContext(Dispatchers.Default) {
        val bookmarksAsync = async { bookmarkRepository.read(Constants.SORT_BY_BOOK) }
        val highlightsAsync = async { highlightRepository.read(Constants.SORT_BY_BOOK) }
        val notesAsync = async { noteRepository.read(Constants.SORT_BY_BOOK) }
        val readingProgressAsync = async { readingProgressRepository.read() }
        return@withContext serializer.serialize(
                Data(bookmarksAsync.await(), highlightsAsync.await(), notesAsync.await(), readingProgressAsync.await()))
    }

    suspend fun restore(from: InputStream) = withContext(Dispatchers.IO) {
        operations.withLock {
            val content = String(from.readBytes(), Charsets.UTF_8)
            val local = records?.snapshot(prepareForBackup())
            val extra = local?.let { RecordMerge.merge(it, JSONObject(content)) }
            restore(content)
            if (extra != null && local != null) records?.replace(extra, local)
        }
    }

    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    internal suspend fun restore(content: String) = withContext(Dispatchers.Default) {
        val data = serializer.deserialize(content)
        arrayOf(loadAndMergeBookmarksAsync(data.bookmarks), loadAndMergeHighlightsAsync(data.highlights),
                loadAndMergeNotesAsync(data.notes), loadAndMergeReadingProgressAsync(data.readingProgress)
        ).forEach { it.await() }
    }

    internal suspend fun synchronize(incoming: JSONObject?, baseline: JSONObject, protect: (ByteArray) -> ByteArray): JSONObject = operations.withLock {
        val files = checkNotNull(records)
        val local = files.snapshot(prepareForBackup())
        Records.validate(local)
        if (incoming == null) return@withLock local.put("deleted", JSONObject())
        val remote = serializer.deserialize(incoming.toString())
        require(remote.notes.size == incoming.getJSONArray("notes").length())
        require(remote.bookmarks.size == incoming.getJSONArray("bookmarks").length())
        require(remote.highlights.size == incoming.getJSONArray("highlights").length())
        val merged = RecordMerge.merge(local, incoming, baseline)
        val validated = serializer.deserialize(merged.toString())
        val recovery = android.util.AtomicFile(File(directory, "before-sync.json"))
        val output = recovery.startWrite()
        try {
            output.write(protect(local.toString().toByteArray()))
            recovery.finishWrite(output)
        } catch (e: Exception) {
            recovery.failWrite(output)
            throw e
        }
        // Only remove a local revision if it has not changed since the snapshot.
        suspend fun <T : VerseAnnotation> reconcile(section: String, repo: VerseAnnotationRepository<T>, rows: List<T>) {
            val kept = rows.mapTo(mutableSetOf()) { it.verseIndex }
            for (row in local.getJSONArray(section).rows()) {
                val index = row.index()
                if (index !in kept && repo.read(index).timestamp == row.getLong("timestamp")) repo.remove(index)
            }
        }
        reconcile("notes", noteRepository, validated.notes)
        reconcile("bookmarks", bookmarkRepository, validated.bookmarks)
        reconcile("highlights", highlightRepository, validated.highlights)
        merged.put("readingProgress", incoming.getJSONObject("readingProgress"))
        restore(merged.toString())
        files.replace(merged, local)
        files.snapshot(prepareForBackup()).put("deleted", merged.getJSONObject("deleted"))
    }

    private fun CoroutineScope.loadAndMergeBookmarksAsync(backupBookmarks: List<Bookmark>): Deferred<Unit> = async {
        bookmarkRepository.save(mergeSort(bookmarkRepository.read(Constants.SORT_BY_BOOK), backupBookmarks.sortedBy { it.verseIndex.toComparableValue() },
                { left, right -> left.verseIndex.toComparableValue() - right.verseIndex.toComparableValue() },
                { left, right -> if (left.timestamp > right.timestamp) left else right }))
    }

    private fun CoroutineScope.loadAndMergeHighlightsAsync(backupHighlights: List<Highlight>): Deferred<Unit> = async {
        highlightRepository.save(mergeSort(highlightRepository.read(Constants.SORT_BY_BOOK), backupHighlights.sortedBy { it.verseIndex.toComparableValue() },
                { left, right -> left.verseIndex.toComparableValue() - right.verseIndex.toComparableValue() },
                { left, right -> if (left.timestamp > right.timestamp) left else right }))
    }

    private fun CoroutineScope.loadAndMergeNotesAsync(backupNotes: List<Note>): Deferred<Unit> = async {
        noteRepository.save(mergeSort(noteRepository.read(Constants.SORT_BY_BOOK), backupNotes.sortedBy { it.verseIndex.toComparableValue() },
                { left, right -> left.verseIndex.toComparableValue() - right.verseIndex.toComparableValue() },
                { left, right -> if (left.timestamp > right.timestamp) left else right }))
    }

    private fun VerseIndex.toComparableValue() = bookIndex * 1000000 + chapterIndex * 1000 + verseIndex

    private fun CoroutineScope.loadAndMergeReadingProgressAsync(backupReadingProgress: ReadingProgress): Deferred<Unit> = async {
        val currentReadingProgress = readingProgressRepository.read()
        val continuousReadingDays: Int
        val lastReadingTimestamp: Long
        if (currentReadingProgress.lastReadingTimestamp >= backupReadingProgress.lastReadingTimestamp) {
            continuousReadingDays = currentReadingProgress.continuousReadingDays
            lastReadingTimestamp = currentReadingProgress.lastReadingTimestamp
        } else {
            continuousReadingDays = backupReadingProgress.continuousReadingDays
            lastReadingTimestamp = backupReadingProgress.lastReadingTimestamp
        }

        val chapterReadingStatus = mergeSort(currentReadingProgress.chapterReadingStatus,
                backupReadingProgress.chapterReadingStatus.sortedBy { it.bookIndex * 1000 + it.chapterIndex },
                { left, right -> left.bookIndex * 1000 + left.chapterIndex - (right.bookIndex * 1000 + right.chapterIndex) },
                { left, right -> if (left.lastReadingTimestamp > right.lastReadingTimestamp) left else right })

        readingProgressRepository.save(ReadingProgress(continuousReadingDays, lastReadingTimestamp, chapterReadingStatus))
    }
}
