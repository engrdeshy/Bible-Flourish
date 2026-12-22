package me.xizzhu.android.joshua.backup

import android.text.SpannableStringBuilder
import io.mockk.coEvery
import io.mockk.mockk
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import me.xizzhu.android.joshua.core.*
import me.xizzhu.android.joshua.core.repository.ReadingProgressRepository
import me.xizzhu.android.joshua.core.repository.VerseAnnotationRepository
import me.xizzhu.android.joshua.core.serializer.android.BackupJsonSerializer
import me.xizzhu.android.joshua.sermons.AndroidAtomicRename
import me.xizzhu.android.joshua.sermons.Format
import me.xizzhu.android.joshua.sermons.Sermon
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [AndroidAtomicRename::class])
class RecordsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun manager(dir: File): BackupManager {
        fun <V : VerseAnnotation> repo(): VerseAnnotationRepository<V> {
            val storage = mockk<VerseAnnotationRepository<V>>(relaxUnitFun = true)
            coEvery { storage.read(Constants.SORT_BY_BOOK) } returns emptyList()
            return storage
        }
        val progress = mockk<ReadingProgressRepository>(relaxUnitFun = true)
        coEvery { progress.read() } returns ReadingProgress(0, 0, emptyList())
        return BackupManager(BackupJsonSerializer(), repo(), repo(), repo(), progress, dir)
    }

    private fun note(id: String, time: Long): JSONObject {
        val text = SpannableStringBuilder("John 3:16")
        Format.Bold.toggle(text, 0, 4)
        return Sermon(id, "Sunday", text, true, time).json()
    }

    private fun person(date: Long) = JSONObject().put("name", "Sample").put("phone", "123")
        .put("status", "ACTIVE").put("due", 777L).put("prayer", "Hope")
        .put("updates", JSONArray().put(JSONObject().put("date", date).put("discussion", "Visit")))

    @Test fun encryptedExportRestoresOnSecondInstallation() = runBlocking {
        val source = folder.newFolder()
        val target = folder.newFolder()
        File(source, "personal-evangelism.json").writeText(JSONArray().put(person(45)).toString())
        File(source, "sermons.json").writeText(JSONArray().put(note("one", 2)).toString())
        val bytes = ByteArrayOutputStream()
        val password = "a private test phrase".toCharArray()
        manager(source).exportBackup(bytes, password)
        val encoded = bytes.toString("UTF-8")
        assertFalse(encoded.contains("John 3:16"))
        assertFalse(encoded.contains("Hope"))
        assertTrue(encoded.startsWith("BibleFlourish-1:backup:"))
        val destination = manager(target)
        assertFails { destination.importBackup(encoded.byteInputStream(), "not the same phrase".toCharArray()) }
        assertTrue(Records(target).snapshot("{}").getJSONArray("sermons").rows().isEmpty())
        destination.importBackup(encoded.byteInputStream(), password)
        val data = Records(target).snapshot("{}")
        assertEquals("Hope", data.getJSONArray("soulWinning").rows().single().getString("prayer"))
        assertEquals("John 3:16", data.getJSONArray("sermons").rows().single().getString("body"))
    }

    @Test fun uniqueNoncesAndAuthenticatedContent() {
        val key = BackupCipher.aes(BackupCipher.randomBytes(32))
        val data = "Test note".toByteArray()
        val first = BackupCipher.seal(data, key, "drive")
        val second = BackupCipher.seal(data, key, "drive")
        assertNotEquals(first, second)
        assertTrue(data.contentEquals(BackupCipher.open(second, key, "drive")))
        val damaged = first.dropLast(8) + "AAAAAAAA"
        assertFails { BackupCipher.open(damaged, key, "drive") }
        assertFails { BackupCipher.open(first, key, "recovery") }
        assertFails { BackupCipher.open(first.dropLast(10), key, "drive") }
    }

    @Test fun oldDataRoundTripsWithoutDuplicates() = runBlocking {
        val source = folder.newFolder()
        File(source, "personal-evangelism.json").writeText(JSONArray().put(person(45)).toString())
        File(source, "sermons.json").writeText(JSONArray().put(note("one", 2)).toString())
        val bytes = ByteArrayOutputStream()
        manager(source).backup(bytes)
        val target = folder.newFolder()
        val second = manager(target)
        repeat(2) { second.restore(bytes.toByteArray().inputStream()) }
        val old = JSONObject(bytes.toString("UTF-8"))
        old.remove("sermons")
        old.remove("soulWinning")
        second.restore(old.toString().byteInputStream())
        val restored = Records(target).snapshot("{}")
        val sermon = Sermon.parse(restored.getJSONArray("sermons").rows().single())
        assertEquals("John 3:16", sermon.body.toString())
        assertTrue(sermon.pinned)
        assertEquals(1, Format.Bold.spans(sermon.body).size)
        val contact = restored.getJSONArray("soulWinning").rows().single()
        assertEquals("Hope", contact.getString("prayer"))
        assertEquals("Visit", contact.getJSONArray("updates").rows().single().getString("discussion"))
        assertEquals(777L, contact.getLong("due"))
    }

    @Test fun twoDevicesMergeUpdatesAndPropagateDeletion() = runBlocking {
        val first = folder.newFolder()
        val second = folder.newFolder()
        val a = manager(first)
        val b = manager(second)
        Records(first).saveEdits("sermons", JSONArray(), JSONArray().put(note("one", 1)))
        val file = a.synchronize(null, JSONObject()) { bytes -> bytes }
        val original = RecordMerge.revisions(file)
        val copy = b.synchronize(file, JSONObject()) { bytes -> bytes }
        val items = copy.getJSONArray("sermons")
        Records(second).saveEdits("sermons", items, JSONArray().put(note("two", 3)))
        val changed = b.synchronize(copy, original) { bytes -> bytes }
        val final = a.synchronize(changed, original) { bytes -> bytes }
        assertEquals("two", final.getJSONArray("sermons").rows().single().getString("id"))
    }

    private fun empty() = JSONObject().put("notes", JSONArray()).put("bookmarks", JSONArray())
        .put("highlights", JSONArray()).put("soulWinning", JSONArray()).put("sermons", JSONArray())
        .put("deleted", JSONObject())

    @Test fun newerEditSurvivesOlderDeletion() {
        val edited = empty().put("sermons", JSONArray().put(note("one", 7)))
        val other = empty().put("deleted", JSONObject().put("sermons/one", 6))
        assertEquals(1, RecordMerge.merge(edited, other, JSONObject()).getJSONArray("sermons").length())
    }

    @Test fun concurrentFollowUpsAreRetained() {
        fun data(time: Long) = empty().put("soulWinning", JSONArray().put(
            person(time).put("id", "sample").put("modified", time)))
        val result = RecordMerge.merge(data(1), data(2))
        val repeated = RecordMerge.merge(result, data(1))
        assertEquals(2, repeated.getJSONArray("soulWinning").getJSONObject(0).getJSONArray("updates").length())
    }

    @Test fun staleEditorCannotOverwriteChanges() {
        val store = Records(folder.root)
        val old = store.saveEdits("sermons", JSONArray(), JSONArray().put(note("sample", 1)))
        store.saveEdits("sermons", old, JSONArray().put(note("sample", 2)))
        assertFailsWith<IllegalStateException> { store.saveEdits("sermons", old, JSONArray()) }
        assertEquals(2L, store.snapshot("{}").getJSONArray("sermons").getJSONObject(0).getLong("modified"))
    }

    @Test fun malformedContactsFailBeforeWriting() {
        val bad = empty().put("soulWinning", JSONArray().put(JSONObject()))
        assertFails { RecordMerge.merge(empty(), bad) }
    }
}
