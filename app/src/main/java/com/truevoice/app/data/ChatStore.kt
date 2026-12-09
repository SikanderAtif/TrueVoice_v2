package com.truevoice.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

enum class MessageStatus(val code: Int) {
    SENDING(0), SENT(1), FAILED(2), RECEIVED(3);
    companion object { fun of(code: Int) = entries.firstOrNull { it.code == code } ?: SENT }
}

data class ChatMessage(
    val id: String,
    val peerUid: String,
    val outgoing: Boolean,
    val text: String,
    val timestamp: Long,
    val status: MessageStatus,
)

/**
 * Chat history kept only on this phone (one SQLite file per signed-in account), so chats
 * work offline and old messages cost no cloud reads. The cloud only relays undelivered messages.
 */
class ChatStore(context: Context, ownerUid: String) :
    SQLiteOpenHelper(context.applicationContext, "chats_$ownerUid.db", null, 1) {

    /** Bumped after every write so open screens re-query. */
    private val version = MutableStateFlow(0L)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE messages (
                id TEXT PRIMARY KEY,
                peer TEXT NOT NULL,
                outgoing INTEGER NOT NULL,
                text TEXT NOT NULL,
                ts INTEGER NOT NULL,
                status INTEGER NOT NULL,
                unread INTEGER NOT NULL DEFAULT 0
            )"""
        )
        db.execSQL("CREATE INDEX idx_messages_peer_ts ON messages(peer, ts)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    private fun changed() { version.value = version.value + 1 }

    /** All messages with [peerUid], oldest first. */
    fun messagesFlow(peerUid: String): Flow<List<ChatMessage>> =
        version.map { runCatching { load(peerUid) }.getOrDefault(emptyList()) }.flowOn(Dispatchers.IO)

    /** Unread incoming message count per friend uid. */
    fun unreadFlow(): Flow<Map<String, Int>> = version.map {
        runCatching {
            readableDatabase.rawQuery("SELECT peer, COUNT(*) FROM messages WHERE unread = 1 GROUP BY peer", null).use { c ->
                buildMap { while (c.moveToNext()) put(c.getString(0), c.getInt(1)) }
            }
        }.getOrDefault(emptyMap())
    }.flowOn(Dispatchers.IO)

    private fun load(peerUid: String): List<ChatMessage> =
        readableDatabase.rawQuery(
            "SELECT id, peer, outgoing, text, ts, status FROM messages WHERE peer = ? ORDER BY ts, rowid",
            arrayOf(peerUid)
        ).use { c ->
            buildList {
                while (c.moveToNext()) add(
                    ChatMessage(c.getString(0), c.getString(1), c.getInt(2) == 1, c.getString(3), c.getLong(4), MessageStatus.of(c.getInt(5)))
                )
            }
        }

    /** Adds a message; a message with an id already stored is ignored (safe against duplicate delivery).
     *  @return true if it was new. */
    fun insert(m: ChatMessage): Boolean {
        val values = ContentValues().apply {
            put("id", m.id); put("peer", m.peerUid); put("outgoing", if (m.outgoing) 1 else 0)
            put("text", m.text); put("ts", m.timestamp); put("status", m.status.code)
            put("unread", if (m.outgoing) 0 else 1)
        }
        val row = writableDatabase.insertWithOnConflict("messages", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        if (row != -1L) changed()
        return row != -1L
    }

    fun setStatus(id: String, status: MessageStatus) {
        writableDatabase.update("messages", ContentValues().apply { put("status", status.code) }, "id = ?", arrayOf(id))
        changed()
    }

    fun markRead(peerUid: String) {
        val n = writableDatabase.update("messages", ContentValues().apply { put("unread", 0) }, "peer = ? AND unread = 1", arrayOf(peerUid))
        if (n > 0) changed()
    }

    fun idsWithStatus(status: MessageStatus): List<String> =
        readableDatabase.rawQuery("SELECT id FROM messages WHERE status = ?", arrayOf(status.code.toString())).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }

    fun get(id: String): ChatMessage? =
        readableDatabase.rawQuery("SELECT id, peer, outgoing, text, ts, status FROM messages WHERE id = ?", arrayOf(id)).use { c ->
            if (!c.moveToFirst()) null
            else ChatMessage(c.getString(0), c.getString(1), c.getInt(2) == 1, c.getString(3), c.getLong(4), MessageStatus.of(c.getInt(5)))
        }
}
