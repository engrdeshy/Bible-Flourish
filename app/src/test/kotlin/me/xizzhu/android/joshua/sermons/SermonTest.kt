package me.xizzhu.android.joshua.sermons

import android.text.SpannableStringBuilder
import me.xizzhu.android.joshua.core.VerseIndex
import android.util.AtomicFile
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScriptureTest {
    @Test fun recognizesBooksAndBoundaries() {
        val text = "Read John 3:16, 1 Jn. 4:8 and Psalm 119:176–177. Then REV 22:21."
        val links = Scripture.references(text).toList()
        assertEquals(listOf("John 3:16", "1 Jn. 4:8", "Psalm 119:176", "REV 22:21"),
            links.map { text.substring(it.first) })
        assertEquals(listOf(VerseIndex(42, 2, 15), VerseIndex(61, 3, 7),
            VerseIndex(18, 118, 175), VerseIndex(65, 21, 20)), links.map { it.second })
    }

    @Test fun skipsInvalidReferences() {
        assertTrue(Scripture.references("NotJohn 3:16 John 0:1 John 22:1 Mark 1:0 Ps 1:177").none())
    }
}

// Android rename replaces an existing destination. java.io.File.renameTo on
// Windows does not, so reproduce Android filesystem semantics in Robolectric.
@Implements(AtomicFile::class)
class AndroidAtomicRename {
    companion object {
        @JvmStatic
        @Implementation
        fun rename(source: File, target: File) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [AndroidAtomicRename::class])
class SermonTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun formattingSurvivesSavingAndPartialRemoval() {
        val text = SpannableStringBuilder("Grace\nJohn 3:16")
        Format.Bold.toggle(text, 0, text.length)
        Format.Bold.toggle(text, 3, 6)
        Format.Italic.toggle(text, 6, text.length)
        Format.Heading.toggle(text, 0, 5)
        Format.Underline.toggle(text, 6, text.length)
        val store = SermonStore(folder.root)
        assertTrue(store.read().isEmpty())
        store.save(listOf(Sermon("id", "Sunday", text, true)))
        val saved = SermonStore(folder.root).read().single()
        assertEquals("Sunday", saved.title)
        assertTrue(saved.pinned)
        assertEquals(text.toString(), saved.body.toString())
        assertEquals(listOf(0 to 3, 6 to text.length), Format.Bold.spans(saved.body)
            .map { saved.body.getSpanStart(it) to saved.body.getSpanEnd(it) }.sortedBy { it.first })
        for (format in listOf(Format.Italic, Format.Heading, Format.Underline)) {
            assertEquals(1, format.spans(saved.body).size)
        }
        store.save(emptyList())
        assertTrue(store.read().isEmpty())
    }
}
