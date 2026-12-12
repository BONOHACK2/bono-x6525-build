package com.example.companion2

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID

// Persistent memory store (B3): SQLite with an FTS4 index for lexical search.
// Kinds separate confirmed facts from inferences; every row carries provenance
// (source + timestamps). Retrieval = FTS match ranked with recency/importance,
// never the whole table — callers ask for top-k only.
class MemoryDb(context: Context) : SQLiteOpenHelper(context, "bono_memory.db", null, 1) {

    data class Memory(
        val id: String, val kind: String, val text: String, val source: String,
        val confidence: Float, val importance: Float, val createdAt: Long, val updatedAt: Long
    )

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE memories(
              id TEXT PRIMARY KEY, kind TEXT NOT NULL, text TEXT NOT NULL,
              source TEXT NOT NULL, confidence REAL NOT NULL, importance REAL NOT NULL,
              created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL
            )""".trimIndent())
        db.execSQL("CREATE VIRTUAL TABLE memories_fts USING fts4(id, text, content='memories')")
        db.execSQL("""
            CREATE TRIGGER memories_ai AFTER INSERT ON memories BEGIN
              INSERT INTO memories_fts(id, text) VALUES(new.id, new.text);
            END""".trimIndent())
        db.execSQL("""
            CREATE TRIGGER memories_ad AFTER DELETE ON memories BEGIN
              INSERT INTO memories_fts(memories_fts, id, text) VALUES('delete', old.id, old.text);
            END""".trimIndent())
        db.execSQL("""
            CREATE TRIGGER memories_au AFTER UPDATE OF text ON memories BEGIN
              INSERT INTO memories_fts(memories_fts, id, text) VALUES('delete', old.id, old.text);
              INSERT INTO memories_fts(id, text) VALUES(new.id, new.text);
            END""".trimIndent())
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) { /* v1 only */ }

    fun add(kind: String, text: String, source: String, confidence: Float = 0.9f, importance: Float = 0.5f): String {
        val clean = text.trim()
        if (clean.isBlank()) return ""
        // duplicate guard: same text+kind already stored -> bump importance instead
        writableDatabase.rawQuery("SELECT id FROM memories WHERE kind=? AND text=?", arrayOf(kind, clean)).use { c ->
            if (c.moveToFirst()) {
                val id = c.getString(0)
                writableDatabase.execSQL("UPDATE memories SET importance=MIN(1.0, importance+0.1), updated_at=? WHERE id=?",
                    arrayOf(System.currentTimeMillis().toString(), id))
                return id
            }
        }
        val id = UUID.randomUUID().toString().take(12)
        val now = System.currentTimeMillis()
        val v = ContentValues().apply {
            put("id", id); put("kind", kind); put("text", clean); put("source", source)
            put("confidence", confidence); put("importance", importance)
            put("created_at", now); put("updated_at", now)
        }
        writableDatabase.insert("memories", null, v)
        return id
    }

    fun search(query: String, limit: Int = 8): List<Memory> {
        val tokens = query.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }
        val rows = mutableListOf<Memory>()
        val db = readableDatabase
        if (tokens.isNotEmpty()) {
            val match = tokens.joinToString(" OR ") { "\"$it\"" }
            try {
                db.rawQuery(
                    "SELECT m.id,m.kind,m.text,m.source,m.confidence,m.importance,m.created_at,m.updated_at " +
                        "FROM memories m JOIN memories_fts f ON f.id=m.id WHERE memories_fts MATCH ? " +
                        "ORDER BY (m.importance*2 + m.confidence + (m.updated_at/86400000.0)/365.0) DESC LIMIT ?",
                    arrayOf(match, limit.toString())
                ).use { c -> while (c.moveToNext()) rows.add(read(c)) }
            } catch (e: Exception) { /* fall through to recency */ }
        }
        if (rows.isEmpty()) {
            db.rawQuery(
                "SELECT id,kind,text,source,confidence,importance,created_at,updated_at FROM memories " +
                    "ORDER BY (importance*2 + updated_at/86400000.0/365.0) DESC LIMIT ?",
                arrayOf(limit.toString())
            ).use { c -> while (c.moveToNext()) rows.add(read(c)) }
        }
        return rows
    }

    fun recent(limit: Int = 15): List<Memory> = search("", limit)

    fun get(id: String): Memory? {
        readableDatabase.rawQuery(
            "SELECT id,kind,text,source,confidence,importance,created_at,updated_at FROM memories WHERE id=?",
            arrayOf(id)
        ).use { c -> return if (c.moveToFirst()) read(c) else null }
    }

    fun update(id: String, newText: String): Boolean {
        val v = ContentValues().apply {
            put("text", newText.trim()); put("updated_at", System.currentTimeMillis())
        }
        return writableDatabase.update("memories", v, "id=?", arrayOf(id)) > 0
    }

    fun delete(id: String): Boolean =
        writableDatabase.delete("memories", "id=?", arrayOf(id)) > 0

    fun list(kind: String = "", limit: Int = 30): List<Memory> {
        val rows = mutableListOf<Memory>()
        val sql = "SELECT id,kind,text,source,confidence,importance,created_at,updated_at FROM memories" +
            (if (kind.isBlank()) "" else " WHERE kind=?") + " ORDER BY updated_at DESC LIMIT ?"
        val args = if (kind.isBlank()) arrayOf(limit.toString()) else arrayOf(kind, limit.toString())
        readableDatabase.rawQuery(sql, args).use { c -> while (c.moveToNext()) rows.add(read(c)) }
        return rows
    }

    fun count(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM memories", null).use { c ->
        if (c.moveToFirst()) c.getInt(0) else 0
    }

    private fun read(c: android.database.Cursor): Memory = Memory(
        c.getString(0), c.getString(1), c.getString(2), c.getString(3),
        c.getFloat(4), c.getFloat(5), c.getLong(6), c.getLong(7)
    )

    // One-time migration of the legacy SharedPreferences notes (settings.memory).
    fun importLegacyNotes(notes: List<String>): Int {
        if (count() > 0) return 0
        var n = 0
        notes.forEach { line ->
            val clean = line.trim()
            if (clean.isNotBlank()) { add("fact", clean, "user", 0.9f, 0.6f); n++ }
        }
        return n
    }
}
