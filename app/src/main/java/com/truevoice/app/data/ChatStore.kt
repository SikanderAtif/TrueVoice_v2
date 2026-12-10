package com.truevoice.app.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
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

/** One row of the chat list: the latest message with a friend and how many are unread. */
data class Conversation(val last: ChatMessage, val unread: Int) {
    val peerUid: String get() = last.peerUid
}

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

    /** Every chat that has messages, most recent first. */
    fun conversationsFlow(): Flow<List<Conversation>> =
        version.map { runCatching { loadConversations() }.getOrDefault(emptyList()) }.flowOn(Dispatchers.IO)

    private fun loadConversations(): List<Conversation> =
        readableDatabase.rawQuery(
            """SELECT m.id, m.peer, m.outgoing, m.text, m.ts, m.status,
                      (SELECT COUNT(*) FROM messages u WHERE u.peer = p.peer AND u.unread = 1)
               FROM (SELECT DISTINCT peer FROM messages) p
               JOIN messages m ON m.rowid =
                    (SELECT x.rowid FROM messages x WHERE x.peer = p.peer ORDER BY x.ts DESC, x.rowid DESC LIMIT 1)
               ORDER BY m.ts DESC, m.rowid DESC""", null
        ).use { c -> buildList { while (c.moveToNext()) add(Conversation(c.message(), c.getInt(6))) } }

    /** Reads a row selected as: id, peer, outgoing, text, ts, status. */
    private fun Cursor.message() = ChatMessage(
        getString(0), getString(1), getInt(2) == 1, getString(3), getLong(4), MessageStatus.of(getInt(5))
    )

    private fun load(peerUid: String): List<ChatMessage> =
        readableDatabase.rawQuery(
            "SELECT id, peer, outgoing, text, ts, status FROM messages WHERE peer = ? ORDER BY ts, rowid",
            arrayOf(peerUid)
        ).use { c ->
            buildList {
                while (c.moveToNext()) add(c.message())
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

    /** Permanently removes messages from this phone. */
    fun deleteMessages(ids: Collection<String>) = deleteWhere("id", ids)

    /** Permanently removes whole chats from this phone. */
    fun deleteChats(peerUids: Collection<String>) = deleteWhere("peer", peerUids)

    private fun deleteWhere(column: String, values: Collection<String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            values.forEach { db.delete("messages", "$column = ?", arrayOf(it)) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        changed()
    }

    fun idsWithStatus(status: MessageStatus): List<String> =
        readableDatabase.rawQuery("SELECT id FROM messages WHERE status = ?", arrayOf(status.code.toString())).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }

    fun get(id: String): ChatMessage? =
        readableDatabase.rawQuery("SELECT id, peer, outgoing, text, ts, status FROM messages WHERE id = ?", arrayOf(id)).use { c ->
            if (c.moveToFirst()) c.message() else null
        }
}
