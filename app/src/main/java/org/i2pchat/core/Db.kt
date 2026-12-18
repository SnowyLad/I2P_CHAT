package org.i2pchat.core

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow

object Status { const val PENDING = 0; const val OK = 1; const val BLOCKED = 2 }
object Kind { const val TEXT = 0; const val FILE = 1; const val VOICE = 2 }
/** Outgoing: PENDING until the peer acknowledges. Incoming messages are DELIVERED. */
object MsgState { const val PENDING = 0; const val DELIVERED = 1; const val FAILED = 2 }

data class Contact(val id: Long, val name: String, val addr: String, val pub: String, val status: Int, val created: Long)
data class Bookmark(val id: Long, val title: String, val url: String, val created: Long)

data class Msg(
    val id: Long, val conv: Long, val remoteId: Long, val out: Boolean, val kind: Int,
    val text: String, val sender: String, val path: String?, val fname: String,
    val size: Long, val dur: Long, val ts: Long, val state: Int, val seen: Boolean,
)

/** conv == 0 is the public IRC channel; any other value is a contact id. Message text and file names are stored encrypted. */
class Db(ctx: Context, private val vault: Vault) : SQLiteOpenHelper(ctx, "chat.db", null, 2) {
    val version = MutableStateFlow(0L)
    private fun bump() { version.value = version.value + 1 }

    override fun onCreate(d: SQLiteDatabase) {
        d.execSQL("CREATE TABLE contacts(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, addr TEXT NOT NULL, pub TEXT NOT NULL UNIQUE, status INTEGER NOT NULL, created INTEGER NOT NULL)")
        d.execSQL(
            "CREATE TABLE messages(id INTEGER PRIMARY KEY AUTOINCREMENT, conv INTEGER NOT NULL, remote_id INTEGER NOT NULL, " +
                "out INTEGER NOT NULL, kind INTEGER NOT NULL, text BLOB, sender TEXT NOT NULL, path TEXT, fname BLOB, " +
                "size INTEGER NOT NULL, dur INTEGER NOT NULL, ts INTEGER NOT NULL, state INTEGER NOT NULL, seen INTEGER NOT NULL, " +
                "attempts INTEGER NOT NULL DEFAULT 0, next_try INTEGER NOT NULL DEFAULT 0, UNIQUE(conv, remote_id, out))"
        )
        d.execSQL("CREATE INDEX idx_msg_conv ON messages(conv, ts)")
        d.execSQL("CREATE TABLE kv(k TEXT PRIMARY KEY, v TEXT NOT NULL)")
        d.execSQL("CREATE TABLE bookmarks(id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, url TEXT NOT NULL UNIQUE, created INTEGER NOT NULL)")
    }

    override fun onUpgrade(d: SQLiteDatabase, o: Int, n: Int) {
        if (o < 2) d.execSQL("CREATE TABLE bookmarks(id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, url TEXT NOT NULL UNIQUE, created INTEGER NOT NULL)")
    }

    // ---- settings -------------------------------------------------------------------------------
    fun kv(k: String): String? = readableDatabase.rawQuery("SELECT v FROM kv WHERE k=?", arrayOf(k)).use { if (it.moveToFirst()) it.getString(0) else null }
    fun setKv(k: String, v: String) {
        writableDatabase.execSQL("INSERT OR REPLACE INTO kv(k,v) VALUES(?,?)", arrayOf(k, v))
    }

    fun bookmarks(): List<Bookmark> =
        readableDatabase.rawQuery("SELECT id,title,url,created FROM bookmarks ORDER BY created DESC", null).use { c ->
            buildList { while (c.moveToNext()) add(Bookmark(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3))) }
        }

    fun addBookmark(title: String, url: String): Boolean {
        val values = ContentValues().apply {
            put("title", title)
            put("url", url)
            put("created", System.currentTimeMillis())
        }
        val id = writableDatabase.insertWithOnConflict("bookmarks", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        if (id > 0) bump()
        return id > 0
    }

    fun removeBookmark(id: Long) {
        writableDatabase.delete("bookmarks", "id=?", arrayOf("$id"))
        bump()
    }

    // ---- contacts -------------------------------------------------------------------------------
    private fun contactOf(c: Cursor) = Contact(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4), c.getLong(5))
    private val cCols = "id,name,addr,pub,status,created"

    fun contacts(): List<Contact> = readableDatabase.rawQuery("SELECT $cCols FROM contacts ORDER BY created", null).use { c ->
        buildList { while (c.moveToNext()) add(contactOf(c)) }
    }
    fun contact(id: Long): Contact? = readableDatabase.rawQuery("SELECT $cCols FROM contacts WHERE id=?", arrayOf("$id")).use { if (it.moveToFirst()) contactOf(it) else null }
    fun contactByPub(pub: String): Contact? = readableDatabase.rawQuery("SELECT $cCols FROM contacts WHERE pub=?", arrayOf(pub)).use { if (it.moveToFirst()) contactOf(it) else null }
    fun pendingCount(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM contacts WHERE status=0", null).use { it.moveToFirst(); it.getInt(0) }

    fun addContact(name: String, addr: String, pub: String, status: Int): Contact {
        contactByPub(pub)?.let { return it }
        val v = ContentValues().apply { put("name", name); put("addr", addr); put("pub", pub); put("status", status); put("created", System.currentTimeMillis()) }
        writableDatabase.insert("contacts", null, v)
        bump()
        return contactByPub(pub)!!
    }
    fun setContactStatus(id: Long, status: Int) { writableDatabase.execSQL("UPDATE contacts SET status=? WHERE id=?", arrayOf(status, id)); bump() }
    fun renameContact(id: Long, name: String) { writableDatabase.execSQL("UPDATE contacts SET name=? WHERE id=?", arrayOf(name, id)); bump() }

    /** Removes the contact and its messages; returns file paths the caller must delete. */
    fun deleteContact(id: Long): List<String> {
        val paths = pathsWhere("conv=?", arrayOf("$id"))
        writableDatabase.execSQL("DELETE FROM messages WHERE conv=?", arrayOf(id))
        writableDatabase.execSQL("DELETE FROM contacts WHERE id=?", arrayOf(id))
        bump()
        return paths
    }

    // ---- messages -------------------------------------------------------------------------------
    private val mCols = "id,conv,remote_id,out,kind,text,sender,path,fname,size,dur,ts,state,seen"
    private fun msgOf(c: Cursor) = Msg(
        c.getLong(0), c.getLong(1), c.getLong(2), c.getInt(3) == 1, c.getInt(4),
        vault.openString(c.getBlob(5)), c.getString(6), c.getString(7), vault.openString(c.getBlob(8)),
        c.getLong(9), c.getLong(10), c.getLong(11), c.getInt(12), c.getInt(13) == 1,
    )

    /** Returns the new row id, or -1 if (conv, remoteId, out) already exists (duplicate delivery). */
    fun insertMessage(
        conv: Long, remoteId: Long, out: Boolean, kind: Int, text: String, sender: String, path: String? = null,
        fname: String = "", size: Long = 0, dur: Long = 0, ts: Long = System.currentTimeMillis(), state: Int, seen: Boolean,
    ): Long {
        val v = ContentValues().apply {
            put("conv", conv); put("remote_id", remoteId); put("out", if (out) 1 else 0); put("kind", kind)
            put("text", vault.sealString(text)); put("sender", sender); put("path", path); put("fname", vault.sealString(fname))
            put("size", size); put("dur", dur); put("ts", ts); put("state", state); put("seen", if (seen) 1 else 0)
        }
        val id = writableDatabase.insertWithOnConflict("messages", null, v, SQLiteDatabase.CONFLICT_IGNORE)
        if (id > 0) bump()
        return id
    }

    fun messages(conv: Long, limit: Int = 400): List<Msg> =
        readableDatabase.rawQuery("SELECT $mCols FROM messages WHERE conv=? ORDER BY ts DESC, id DESC LIMIT $limit", arrayOf("$conv")).use { c ->
            buildList { while (c.moveToNext()) add(msgOf(c)) }
        } // newest first (the UI uses reverseLayout)

    fun lastMessages(): Map<Long, Msg> =
        readableDatabase.rawQuery("SELECT $mCols FROM messages WHERE id IN (SELECT MAX(id) FROM messages GROUP BY conv)", null).use { c ->
            buildMap { while (c.moveToNext()) { val m = msgOf(c); put(m.conv, m) } }
        }

    fun unread(): Map<Long, Int> =
        readableDatabase.rawQuery("SELECT conv, COUNT(*) FROM messages WHERE seen=0 AND out=0 GROUP BY conv", null).use { c ->
            buildMap { while (c.moveToNext()) put(c.getLong(0), c.getInt(1)) }
        }

    fun markSeen(conv: Long) {
        writableDatabase.execSQL("UPDATE messages SET seen=1 WHERE conv=? AND seen=0", arrayOf(conv)); bump()
    }

    fun pendingOut(now: Long): List<Msg> =
        readableDatabase.rawQuery("SELECT $mCols FROM messages WHERE out=1 AND state=0 AND conv<>0 AND next_try<=? ORDER BY ts, id", arrayOf("$now")).use { c ->
            buildList { while (c.moveToNext()) add(msgOf(c)) }
        }

    fun setState(id: Long, state: Int) {
        writableDatabase.execSQL("UPDATE messages SET state=?, next_try=0 WHERE id=?", arrayOf(state, id)); bump()
    }

    /** Exponential backoff; gives up (FAILED) after 8 attempts. The user can retry manually. */
    fun retryLater(id: Long) {
        val attempts = readableDatabase.rawQuery("SELECT attempts FROM messages WHERE id=?", arrayOf("$id")).use { if (it.moveToFirst()) it.getInt(0) else 0 } + 1
        if (attempts >= 8) {
            writableDatabase.execSQL("UPDATE messages SET attempts=?, state=2 WHERE id=?", arrayOf(attempts, id))
        } else {
            val delay = minOf(30_000L * (1L shl attempts), 10 * 60_000L)
            writableDatabase.execSQL("UPDATE messages SET attempts=?, next_try=? WHERE id=?", arrayOf(attempts, System.currentTimeMillis() + delay, id))
        }
        bump()
    }
    fun resetRetry(id: Long) {
        writableDatabase.execSQL("UPDATE messages SET attempts=0, next_try=0, state=0 WHERE id=?", arrayOf(id)); bump()
    }

    private fun pathsWhere(where: String, args: Array<String>): List<String> =
        readableDatabase.rawQuery("SELECT path FROM messages WHERE path IS NOT NULL AND $where", args).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }

    fun allPaths(): Set<String> = pathsWhere("1=1", emptyArray()).toSet()

    /** Deletes every message older than [cutoff]; returns the file paths to remove from disk. */
    fun purge(cutoff: Long): List<String> {
        val paths = pathsWhere("ts<?", arrayOf("$cutoff"))
        val n = writableDatabase.compileStatement("DELETE FROM messages WHERE ts<?").apply { bindLong(1, cutoff) }.executeUpdateDelete()
        if (n > 0) bump()
        return paths
    }
}
