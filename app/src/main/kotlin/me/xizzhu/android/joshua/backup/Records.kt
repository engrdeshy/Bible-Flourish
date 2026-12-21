package me.xizzhu.android.joshua.backup

import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import me.xizzhu.android.joshua.core.VerseIndex
import me.xizzhu.android.joshua.sermons.Sermon
import org.json.JSONArray
import org.json.JSONObject

internal fun JSONArray.rows() = List(length()) { getJSONObject(it) }

internal fun JSONObject.index() = VerseIndex(getInt("bookIndex"), getInt("chapterIndex"), getInt("verseIndex"))

internal class Records(directory: File) {
    private val sermons = AtomicFile(File(directory, "sermons.json"))
    private val contacts = AtomicFile(File(directory, "personal-evangelism.json"))

    private fun read(file: AtomicFile): JSONArray = try {
        JSONArray(file.readFully().toString(Charsets.UTF_8))
    } catch (_: FileNotFoundException) {
        JSONArray()
    }

    private fun write(file: AtomicFile, rows: JSONArray) {
        val out = file.startWrite()
        try {
            out.write(rows.toString().toByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }

    fun snapshot(base: String): JSONObject = synchronized(lock) {
        val people = read(contacts)
        if (people.rows().any { !it.has("id") }) {
            identify(people)
            write(contacts, people)
        }
        JSONObject(base).put("sermons", read(sermons)).put("soulWinning", people)
    }

    fun saveEdits(section: String, previous: JSONArray, updated: JSONArray): JSONArray = synchronized(lock) {
        val file = if (section == "sermons") sermons else contacts
        val current = read(file)
        if (section == "soulWinning") identify(current)
        val stored = current.rows().associateBy { it.getString("id") }.toMutableMap()
        val before = previous.rows().associateBy { it.getString("id") }
        val after = updated.rows().associateBy { it.getString("id") }
        for (id in before.keys + after.keys) {
            if (before[id].toString() == after[id].toString()) continue
            // Do not overwrite a newer edit from a stale activity.
            check(before[id]?.getLong("modified") == stored[id]?.getLong("modified"))
            if (id in after) stored[id] = after.getValue(id) else stored.remove(id)
        }
        val result = JSONArray((after.keys + stored.keys).mapNotNull { stored[it] })
        write(file, result)
        result
    }

    fun replace(data: JSONObject, expected: JSONObject) = synchronized(lock) {
        check(read(sermons).toString() == expected.getJSONArray("sermons").toString())
        check(read(contacts).toString() == expected.getJSONArray("soulWinning").toString())
        val notes = data.getJSONArray("sermons")
        val people = data.getJSONArray("soulWinning")
        if (read(sermons).toString() != notes.toString()) write(sermons, notes)
        if (read(contacts).toString() != people.toString()) write(contacts, people)
    }

    companion object {
        val lock = Any()

        fun identify(people: JSONArray) {
            for ((i, person) in people.rows().withIndex()) {
                if (!person.has("id")) person.put("id", UUID.nameUUIDFromBytes(("$i:" + person).toByteArray()).toString())
                if (!person.has("modified")) person.put("modified", 0L)
            }
        }

        fun validate(data: JSONObject) {
            for (category in listOf("sermons", "soulWinning")) {
                if (!data.has(category)) data.put(category, JSONArray())
                val ids = mutableSetOf<String>()
                for (row in data.getJSONArray(category).rows()) {
                    require(row.getString("id").isNotBlank() && ids.add(row.getString("id")))
                    require(row.getLong("modified") >= 0)
                    if (category == "sermons") {
                        Sermon.parse(row)
                    } else {
                        require(row.getString("name").isNotBlank())
                        require(row.getString("status") in listOf("ACTIVE", "CONVERTED", "JOINED_CHURCH"))
                        row.getJSONArray("updates").rows().forEach { it.getLong("date") }
                    }
                }
            }
        }
    }
}

// A deletion only applies to a revision previously seen by the deleting device.
// A later edit to that record survives. Manual restore never imports deletions.
internal object RecordMerge {
    val sections = listOf("bookmarks", "highlights", "notes", "sermons", "soulWinning")

    private fun JSONObject.key() = if (has("bookIndex")) {
        val v = index()
        "${v.bookIndex}:${v.chapterIndex}:${v.verseIndex}"
    } else getString("id")
    private fun JSONObject.version() = if (has("timestamp")) getLong("timestamp") else getLong("modified")

    fun revisions(data: JSONObject) = JSONObject().apply {
        for (section in sections) for (row in data.getJSONArray(section).rows()) {
            put(section + "/" + row.key(), row.version())
        }
    }

    fun merge(local: JSONObject, incoming: JSONObject, baseline: JSONObject? = null): JSONObject {
        Records.validate(incoming)
        Records.validate(local)
        val result = JSONObject(local.toString())
        val deleted = if (baseline == null) JSONObject() else
            JSONObject(incoming.getJSONObject("deleted").toString())
        if (baseline != null) {
            val current = revisions(local)
            for (key in baseline.keys()) if (!current.has(key)) {
                deleted.put(key, maxOf(deleted.optLong(key, -1), baseline.getLong(key)))
            }
            result.put("deleted", deleted)
        }
        for (section in sections) {
            val combined = linkedMapOf<String, JSONObject>()
            for (row in local.getJSONArray(section).rows() + incoming.getJSONArray(section).rows()) {
                val key = section + "/" + row.key()
                if (row.version() <= deleted.optLong(key, -1)) continue
                val old = combined[key]
                if (old == null) {
                    combined[key] = row
                    continue
                }
                val newest = if (old.version() > row.version()) old else row
                combined[key] = if (section == "soulWinning") {
                    val updates = (old.getJSONArray("updates").rows() + row.getJSONArray("updates").rows())
                        .distinctBy { it.toString() }.sortedBy { it.getLong("date") }
                    JSONObject(newest.toString()).put("updates", JSONArray(updates))
                } else newest
            }
            result.put(section, JSONArray(combined.values.toList()))
        }
        return result
    }
}
