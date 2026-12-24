package org.leafoffice.core.engine

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.leafoffice.core.engine.ffi.CacheSnapshotDto
import org.leafoffice.core.engine.ffi.ChunkEmbeddingDto
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Local AI cache backed by Android's built-in SQLite (keeps the Rust native library small by
 * avoiding a bundled copy of SQLite). Nothing stored here leaves the device.
 */
class AiCache(context: Context, dbFile: File = DocumentIntel.storageFile(context.filesDir)) :
    SQLiteOpenHelper(context, dbFile.absolutePath, null, SCHEMA_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS documents(
                doc_id TEXT PRIMARY KEY,
                fingerprint TEXT NOT NULL,
                kind TEXT NOT NULL,
                revision INTEGER NOT NULL,
                metadata_json TEXT NOT NULL,
                ir_json TEXT NOT NULL,
                chunks_json TEXT NOT NULL,
                bm25_bytes BLOB NOT NULL,
                updated_at INTEGER NOT NULL
            )""",
        )
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS embeddings(
                chunk_id TEXT NOT NULL,
                doc_id TEXT NOT NULL,
                model_id TEXT NOT NULL,
                dim INTEGER NOT NULL,
                vec BLOB NOT NULL,
                PRIMARY KEY(chunk_id, doc_id, model_id)
            )""",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS embeddings_doc ON embeddings(doc_id, model_id)")
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS ai_messages(
                id TEXT PRIMARY KEY,
                doc_id TEXT NOT NULL,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                citations_json TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )""",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS ai_messages_doc ON ai_messages(doc_id, created_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Pure cache: drop and recreate on schema changes.
        db.execSQL("DROP TABLE IF EXISTS documents")
        db.execSQL("DROP TABLE IF EXISTS embeddings")
        db.execSQL("DROP TABLE IF EXISTS ai_messages")
        onCreate(db)
    }

    fun saveIndex(fingerprint: String, snapshot: CacheSnapshotDto, nowSecs: Long = System.currentTimeMillis() / 1000) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val values = ContentValues().apply {
                put("doc_id", snapshot.docId)
                put("fingerprint", fingerprint)
                put("kind", snapshot.kind)
                put("revision", snapshot.revision.toLong())
                put("metadata_json", snapshot.metadataJson)
                put("ir_json", snapshot.irJson)
                put("chunks_json", snapshot.chunksJson)
                put("bm25_bytes", snapshot.bm25Bytes)
                put("updated_at", nowSecs)
            }
            db.insertWithOnConflict("documents", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun loadIndex(docId: String, fingerprint: String): CacheSnapshotDto? {
        val db = readableDatabase
        db.rawQuery(
            "SELECT kind, revision, metadata_json, ir_json, chunks_json, bm25_bytes FROM documents WHERE doc_id = ? AND fingerprint = ?",
            arrayOf(docId, fingerprint),
        ).use { c ->
            if (!c.moveToFirst()) return null
            return CacheSnapshotDto(
                docId = docId,
                kind = c.getString(0),
                revision = c.getLong(1).toULong(),
                metadataJson = c.getString(2),
                irJson = c.getString(3),
                chunksJson = c.getString(4),
                bm25Bytes = c.getBlob(5),
            )
        }
    }

    fun saveEmbeddings(docId: String, modelId: String, entries: List<ChunkEmbeddingDto>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (e in entries) {
                val buf = ByteBuffer.allocate(e.vector.size * 4).order(ByteOrder.LITTLE_ENDIAN)
                for (v in e.vector) buf.putFloat(v)
                val values = ContentValues().apply {
                    put("chunk_id", e.chunkId)
                    put("doc_id", docId)
                    put("model_id", modelId)
                    put("dim", e.vector.size)
                    put("vec", buf.array())
                }
                db.insertWithOnConflict("embeddings", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun loadEmbeddings(docId: String, modelId: String): List<ChunkEmbeddingDto> {
        val out = mutableListOf<ChunkEmbeddingDto>()
        readableDatabase.rawQuery(
            "SELECT chunk_id, vec FROM embeddings WHERE doc_id = ? AND model_id = ?",
            arrayOf(docId, modelId),
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val bytes = c.getBlob(1)
                val fb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                val floats = FloatArray(fb.remaining())
                fb.get(floats)
                out += ChunkEmbeddingDto(id, floats.toList())
            }
        }
        return out
    }

    fun addMessage(id: String, docId: String, role: String, content: String, citationsJson: String, createdAt: Long) {
        val values = ContentValues().apply {
            put("id", id)
            put("doc_id", docId)
            put("role", role)
            put("content", content)
            put("citations_json", citationsJson)
            put("created_at", createdAt)
        }
        writableDatabase.insertWithOnConflict("ai_messages", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun messages(docId: String): List<CachedChatMessage> {
        val out = mutableListOf<CachedChatMessage>()
        readableDatabase.rawQuery(
            "SELECT id, doc_id, role, content, citations_json, created_at FROM ai_messages WHERE doc_id = ? ORDER BY created_at, rowid",
            arrayOf(docId),
        ).use { c ->
            while (c.moveToNext()) {
                out += CachedChatMessage(
                    id = c.getString(0),
                    docId = c.getString(1),
                    role = c.getString(2),
                    content = c.getString(3),
                    citationsJson = c.getString(4),
                    createdAt = c.getLong(5),
                )
            }
        }
        return out
    }

    fun deleteDocument(docId: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (table in listOf("documents", "embeddings", "ai_messages")) {
                db.delete(table, "doc_id = ?", arrayOf(docId))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Deletes every index and chat. Throws if they could not be deleted. */
    fun clearAll() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (table in listOf("documents", "embeddings", "ai_messages")) {
                db.delete(table, null, null)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        // Only reclaims space; everything is already deleted, so a busy database is no failure.
        runCatching { db.execSQL("VACUUM") }
    }

    companion object {
        private const val SCHEMA_VERSION = 1
    }
}

data class CachedChatMessage(
    val id: String,
    val docId: String,
    val role: String,
    val content: String,
    val citationsJson: String,
    val createdAt: Long,
)
