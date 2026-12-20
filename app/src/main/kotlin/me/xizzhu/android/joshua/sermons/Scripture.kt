package me.xizzhu.android.joshua.sermons

import me.xizzhu.android.joshua.core.VerseIndex

internal object Scripture {
    private val names = listOf(
        "Genesis|Gen", "Exodus|Exod|Ex", "Leviticus|Lev", "Numbers|Num", "Deuteronomy|Deut",
        "Joshua|Josh", "Judges|Judg", "Ruth", "1 Samuel|1 Sam", "2 Samuel|2 Sam",
        "1 Kings|1 Kgs", "2 Kings|2 Kgs", "1 Chronicles|1 Chr", "2 Chronicles|2 Chr",
        "Ezra", "Nehemiah|Neh", "Esther|Est", "Job", "Psalms|Psalm|Ps", "Proverbs|Prov",
        "Ecclesiastes|Eccl", "Song of Solomon|Song of Songs|Song", "Isaiah|Isa", "Jeremiah|Jer",
        "Lamentations|Lam", "Ezekiel|Ezek", "Daniel|Dan", "Hosea|Hos", "Joel", "Amos",
        "Obadiah|Obad", "Jonah", "Micah|Mic", "Nahum|Nah", "Habakkuk|Hab", "Zephaniah|Zeph",
        "Haggai|Hag", "Zechariah|Zech", "Malachi|Mal", "Matthew|Matt|Mt", "Mark|Mk",
        "Luke|Lk", "John|Jn", "Acts", "Romans|Rom", "1 Corinthians|1 Cor", "2 Corinthians|2 Cor",
        "Galatians|Gal", "Ephesians|Eph", "Philippians|Phil", "Colossians|Col",
        "1 Thessalonians|1 Thess", "2 Thessalonians|2 Thess", "1 Timothy|1 Tim", "2 Timothy|2 Tim",
        "Titus", "Philemon|Phlm", "Hebrews|Heb", "James|Jas", "1 Peter|1 Pet", "2 Peter|2 Pet",
        "1 John|1 Jn", "2 John|2 Jn", "3 John|3 Jn", "Jude", "Revelation|Rev"
    )
    private val aliases = names.flatMapIndexed { index, group ->
        group.split('|').map { it.lowercase().replace(" ", "") to index }
    }.toMap()
    private val books = names.joinToString("|").replace(" ", """[ \t]*""")
    private val pattern = Regex(
        """\b($books)\.?[ \t]*(\d{1,3})[ \t]*:[ \t]*(\d{1,3})\b""",
        RegexOption.IGNORE_CASE
    )

    fun references(text: CharSequence) = pattern.findAll(text).mapNotNull { match ->
        val (name, chapter, verse) = match.destructured
        val book = aliases[name.lowercase().replace(" ", "").replace("\t", "")] ?: return@mapNotNull null
        val index = VerseIndex(book, chapter.toInt() - 1, verse.toInt() - 1)
        if (index.isValid() && index.verseIndex < 176) match.range to index else null
    }
}
