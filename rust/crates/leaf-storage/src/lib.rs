//! Local AI cache for Leaf Office, in one SQLite file in the app's private storage.
//!
//! Holds what is expensive to recompute (chunks, keyword index, embeddings) and the AI chat
//! history. Nothing here leaves the device; Settings → AI & Privacy clears it all.

use std::io::{Read, Seek, SeekFrom};
use std::path::Path;

use leaf_intel::{Bm25Index, Chunk};
use rusqlite::{Connection, OptionalExtension, params};
use sha2::{Digest, Sha256};

#[derive(Debug)]
pub enum StorageError {
    Sql(String),
    Io(String),
}

impl std::fmt::Display for StorageError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            StorageError::Sql(m) => write!(f, "AI cache database error: {m}"),
            StorageError::Io(m) => write!(f, "AI cache file error: {m}"),
        }
    }
}

impl std::error::Error for StorageError {}

impl From<rusqlite::Error> for StorageError {
    fn from(e: rusqlite::Error) -> Self {
        StorageError::Sql(e.to_string())
    }
}

impl From<std::io::Error> for StorageError {
    fn from(e: std::io::Error) -> Self {
        StorageError::Io(e.to_string())
    }
}

pub type Result<T> = std::result::Result<T, StorageError>;

const SCHEMA_VERSION: i64 = 1;
const SCHEMA: &str = "
CREATE TABLE IF NOT EXISTS documents(
    doc_id TEXT PRIMARY KEY, fingerprint TEXT NOT NULL, kind TEXT NOT NULL, revision INTEGER NOT NULL,
    metadata_json TEXT NOT NULL, ir_json TEXT NOT NULL, updated_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS chunks(
    chunk_id TEXT PRIMARY KEY, doc_id TEXT NOT NULL, seq INTEGER NOT NULL, json TEXT NOT NULL);
CREATE INDEX IF NOT EXISTS chunks_doc ON chunks(doc_id, seq);
CREATE TABLE IF NOT EXISTS embeddings(
    chunk_id TEXT NOT NULL, doc_id TEXT NOT NULL, model_id TEXT NOT NULL, dim INTEGER NOT NULL, vec BLOB NOT NULL,
    PRIMARY KEY(chunk_id, model_id));
CREATE INDEX IF NOT EXISTS embeddings_doc ON embeddings(doc_id, model_id);
CREATE TABLE IF NOT EXISTS bm25_cache(doc_id TEXT PRIMARY KEY, data BLOB NOT NULL);
CREATE TABLE IF NOT EXISTS ai_messages(
    id TEXT PRIMARY KEY, doc_id TEXT NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL,
    citations_json TEXT NOT NULL, created_at INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS ai_messages_doc ON ai_messages(doc_id, created_at);
";

/// A cached document index, as saved by [Store::save_index].
pub struct CachedIndex {
    pub revision: u64,
    pub metadata_json: String,
    /// The document model (JSON), so reopening skips parsing the file.
    pub ir_json: String,
    pub chunks: Vec<Chunk>,
    pub bm25: Bm25Index,
}

#[derive(Debug, Clone, PartialEq)]
pub struct ChatMessage {
    pub id: String,
    pub doc_id: String,
    pub role: String,
    pub content: String,
    pub citations_json: String,
    pub created_at: i64,
}

pub struct Store {
    conn: Connection,
}

impl Store {
    /// Opens (creating if needed) the cache database at [path].
    pub fn open(path: impl AsRef<Path>) -> Result<Store> {
        let conn = Connection::open(path)?;
        Self::init(conn)
    }

    /// An in-memory store, for tests.
    pub fn in_memory() -> Result<Store> {
        Self::init(Connection::open_in_memory()?)
    }

    fn init(conn: Connection) -> Result<Store> {
        conn.pragma_update(None, "journal_mode", "WAL").ok();
        let version: i64 = conn.pragma_query_value(None, "user_version", |r| r.get(0))?;
        if version != SCHEMA_VERSION {
            // A cache: on any schema change, start over rather than migrate.
            conn.execute_batch(
                "DROP TABLE IF EXISTS documents; DROP TABLE IF EXISTS chunks; DROP TABLE IF EXISTS embeddings;
                 DROP TABLE IF EXISTS bm25_cache; DROP TABLE IF EXISTS ai_messages;",
            )?;
        }
        conn.execute_batch(SCHEMA)?;
        conn.pragma_update(None, "user_version", SCHEMA_VERSION)?;
        Ok(Store { conn })
    }

    /// Saves a document's chunks and keyword index, replacing what was cached for it.
    /// Embeddings of chunks that no longer exist are dropped.
    #[allow(clippy::too_many_arguments)]
    pub fn save_index(
        &mut self,
        doc_id: &str,
        fingerprint: &str,
        kind: &str,
        revision: u64,
        metadata_json: &str,
        ir_json: &str,
        chunks: &[Chunk],
        bm25: &Bm25Index,
        now: i64,
    ) -> Result<()> {
        let tx = self.conn.transaction()?;
        tx.execute(
            "INSERT OR REPLACE INTO documents(doc_id, fingerprint, kind, revision, metadata_json, ir_json, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
            params![doc_id, fingerprint, kind, revision as i64, metadata_json, ir_json, now],
        )?;
        tx.execute("DELETE FROM chunks WHERE doc_id = ?1", params![doc_id])?;
        {
            let mut insert = tx.prepare("INSERT INTO chunks(chunk_id, doc_id, seq, json) VALUES (?1, ?2, ?3, ?4)")?;
            for (seq, c) in chunks.iter().enumerate() {
                let json = serde_json::to_string(c).expect("chunk serialises");
                insert.execute(params![c.id, doc_id, seq as i64, json])?;
            }
        }
        tx.execute(
            "DELETE FROM embeddings WHERE doc_id = ?1 AND chunk_id NOT IN (SELECT chunk_id FROM chunks WHERE doc_id = ?1)",
            params![doc_id],
        )?;
        tx.execute(
            "INSERT OR REPLACE INTO bm25_cache(doc_id, data) VALUES (?1, ?2)",
            params![doc_id, bm25.to_bytes()],
        )?;
        tx.commit()?;
        Ok(())
    }

    /// The cached index of [doc_id], if one was saved for the same file content ([fingerprint]).
    pub fn load_index(&self, doc_id: &str, fingerprint: &str) -> Result<Option<CachedIndex>> {
        let row: Option<(String, i64, String, String)> = self
            .conn
            .query_row(
                "SELECT fingerprint, revision, metadata_json, ir_json FROM documents WHERE doc_id = ?1",
                params![doc_id],
                |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
            )
            .optional()?;
        let Some((stored, revision, metadata_json, ir_json)) = row else { return Ok(None) };
        if stored != fingerprint {
            return Ok(None);
        }
        let mut stmt = self.conn.prepare("SELECT json FROM chunks WHERE doc_id = ?1 ORDER BY seq")?;
        let chunks: Vec<Chunk> = stmt
            .query_map(params![doc_id], |r| r.get::<_, String>(0))?
            .filter_map(|j| j.ok().and_then(|j| serde_json::from_str(&j).ok()))
            .collect();
        let data: Option<Vec<u8>> = self
            .conn
            .query_row("SELECT data FROM bm25_cache WHERE doc_id = ?1", params![doc_id], |r| r.get(0))
            .optional()?;
        let Some(bm25) = data.and_then(|d| Bm25Index::from_bytes(&d)) else { return Ok(None) };
        if bm25.len() != chunks.len() {
            return Ok(None);
        }
        Ok(Some(CachedIndex { revision: revision as u64, metadata_json, ir_json, chunks, bm25 }))
    }

    pub fn save_embeddings(&mut self, doc_id: &str, model_id: &str, entries: &[(String, Vec<f32>)]) -> Result<()> {
        let tx = self.conn.transaction()?;
        {
            let mut insert = tx.prepare(
                "INSERT OR REPLACE INTO embeddings(chunk_id, doc_id, model_id, dim, vec) VALUES (?1, ?2, ?3, ?4, ?5)",
            )?;
            for (chunk_id, v) in entries {
                let bytes: Vec<u8> = v.iter().flat_map(|x| x.to_le_bytes()).collect();
                insert.execute(params![chunk_id, doc_id, model_id, v.len() as i64, bytes])?;
            }
        }
        tx.commit()?;
        Ok(())
    }

    /// Embeddings of [doc_id]'s chunks from [model_id].
    pub fn load_embeddings(&self, doc_id: &str, model_id: &str) -> Result<Vec<(String, Vec<f32>)>> {
        let mut stmt = self.conn.prepare("SELECT chunk_id, vec FROM embeddings WHERE doc_id = ?1 AND model_id = ?2")?;
        let rows = stmt.query_map(params![doc_id, model_id], |r| {
            let bytes: Vec<u8> = r.get(1)?;
            let v = bytes.as_chunks::<4>().0.iter().map(|b| f32::from_le_bytes(*b)).collect();
            Ok((r.get::<_, String>(0)?, v))
        })?;
        Ok(rows.filter_map(|r| r.ok()).collect())
    }

    pub fn add_message(&mut self, m: &ChatMessage) -> Result<()> {
        self.conn.execute(
            "INSERT OR REPLACE INTO ai_messages(id, doc_id, role, content, citations_json, created_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
            params![m.id, m.doc_id, m.role, m.content, m.citations_json, m.created_at],
        )?;
        Ok(())
    }

    pub fn messages(&self, doc_id: &str) -> Result<Vec<ChatMessage>> {
        let mut stmt = self.conn.prepare(
            "SELECT id, doc_id, role, content, citations_json, created_at FROM ai_messages
             WHERE doc_id = ?1 ORDER BY created_at, rowid",
        )?;
        let rows = stmt.query_map(params![doc_id], |r| {
            Ok(ChatMessage {
                id: r.get(0)?,
                doc_id: r.get(1)?,
                role: r.get(2)?,
                content: r.get(3)?,
                citations_json: r.get(4)?,
                created_at: r.get(5)?,
            })
        })?;
        Ok(rows.filter_map(|r| r.ok()).collect())
    }

    /// Forgets everything about one document.
    pub fn delete_document_data(&mut self, doc_id: &str) -> Result<()> {
        let tx = self.conn.transaction()?;
        for table in ["documents", "chunks", "embeddings", "bm25_cache", "ai_messages"] {
            tx.execute(&format!("DELETE FROM {table} WHERE doc_id = ?1"), params![doc_id])?;
        }
        tx.commit()?;
        Ok(())
    }

    /// Forgets everything (Settings → AI & Privacy → Clear).
    pub fn clear_all(&mut self) -> Result<()> {
        self.conn.execute_batch(
            "DELETE FROM documents; DELETE FROM chunks; DELETE FROM embeddings; DELETE FROM bm25_cache;
             DELETE FROM ai_messages;",
        )?;
        self.conn.execute_batch("VACUUM;")?;
        Ok(())
    }
}

/// Identifies a file's content cheaply: SHA-256 of its size and its first and last 64 KB.
/// Used to notice that a cached index belongs to an older version of the file. (Content URIs
/// often report no modification time, so it is not used.)
pub fn fingerprint_file(path: impl AsRef<Path>) -> Result<String> {
    let mut f = std::fs::File::open(path)?;
    let size = f.metadata()?.len();
    let mut h = Sha256::new();
    h.update(size.to_le_bytes());
    let mut buf = vec![0u8; 64 * 1024];
    let n = read_up_to(&mut f, &mut buf)?;
    h.update(&buf[..n]);
    if size > 128 * 1024 {
        f.seek(SeekFrom::End(-(64 * 1024)))?;
        let n = read_up_to(&mut f, &mut buf)?;
        h.update(&buf[..n]);
    }
    Ok(hex(&h.finalize()))
}

/// SHA-256 of [text] as hex (used to turn content URIs into document ids).
pub fn sha256_hex(text: &str) -> String {
    hex(&Sha256::digest(text.as_bytes()))
}

fn read_up_to(f: &mut std::fs::File, buf: &mut [u8]) -> Result<usize> {
    let mut n = 0;
    while n < buf.len() {
        let r = f.read(&mut buf[n..])?;
        if r == 0 {
            break;
        }
        n += r;
    }
    Ok(n)
}

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use leaf_intel::Bm25Index;

    fn chunk(id: &str, text: &str) -> Chunk {
        Chunk {
            id: id.into(),
            unit_index: 0,
            unit_label: "Page 1".into(),
            section_path: vec!["Intro".into()],
            source_nodes: vec!["p0-b00".into()],
            is_table: false,
            text: text.into(),
            token_estimate: 3,
        }
    }

    #[test]
    fn index_round_trip_and_fingerprint_check() {
        let mut store = Store::in_memory().unwrap();
        let chunks = vec![chunk("d:0", "alpha beta"), chunk("d:1", "gamma")];
        let bm25 = Bm25Index::build(&chunks);
        store.save_index("d", "fp1", "Pdf", 3, "{}", "{\"ir\":1}", &chunks, &bm25, 100).unwrap();
        let cached = store.load_index("d", "fp1").unwrap().unwrap();
        assert_eq!(cached.chunks, chunks);
        assert_eq!(cached.bm25, bm25);
        assert_eq!(cached.revision, 3);
        assert_eq!(cached.ir_json, "{\"ir\":1}");
        assert!(store.load_index("d", "fp2").unwrap().is_none());
        assert!(store.load_index("other", "fp1").unwrap().is_none());
    }

    #[test]
    fn embeddings_round_trip_and_follow_chunks() {
        let mut store = Store::in_memory().unwrap();
        let chunks = vec![chunk("d:0", "a"), chunk("d:1", "b")];
        let bm25 = Bm25Index::build(&chunks);
        store.save_index("d", "fp", "Pdf", 0, "{}", "{}", &chunks, &bm25, 0).unwrap();
        store.save_embeddings("d", "m", &[("d:0".into(), vec![0.5, -1.0]), ("d:1".into(), vec![1.0, 2.0])]).unwrap();
        let mut got = store.load_embeddings("d", "m").unwrap();
        got.sort_by(|a, b| a.0.cmp(&b.0));
        assert_eq!(got, vec![("d:0".to_string(), vec![0.5, -1.0]), ("d:1".to_string(), vec![1.0, 2.0])]);
        // Re-indexing with fewer chunks drops the orphaned embedding.
        store.save_index("d", "fp", "Pdf", 1, "{}", "{}", &chunks[..1], &Bm25Index::build(&chunks[..1]), 0).unwrap();
        assert_eq!(store.load_embeddings("d", "m").unwrap().len(), 1);
    }

    #[test]
    fn messages_and_clearing() {
        let mut store = Store::in_memory().unwrap();
        for (i, role) in ["user", "assistant"].iter().enumerate() {
            store
                .add_message(&ChatMessage {
                    id: format!("m{i}"),
                    doc_id: "d".into(),
                    role: role.to_string(),
                    content: "hi".into(),
                    citations_json: "[]".into(),
                    created_at: 5,
                })
                .unwrap();
        }
        assert_eq!(store.messages("d").unwrap().iter().map(|m| m.role.as_str()).collect::<Vec<_>>(), ["user", "assistant"]);
        store.delete_document_data("d").unwrap();
        assert!(store.messages("d").unwrap().is_empty());
        store.add_message(&ChatMessage {
            id: "x".into(),
            doc_id: "e".into(),
            role: "user".into(),
            content: "q".into(),
            citations_json: "[]".into(),
            created_at: 1,
        })
        .unwrap();
        store.clear_all().unwrap();
        assert!(store.messages("e").unwrap().is_empty());
    }

    #[test]
    fn fingerprint_changes_with_content() {
        let dir = std::env::temp_dir().join(format!("leaf-storage-test-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let p = dir.join("f.bin");
        std::fs::write(&p, vec![1u8; 200_000]).unwrap();
        let a = fingerprint_file(&p).unwrap();
        let mut data = vec![1u8; 200_000];
        data[199_999] = 2;
        std::fs::write(&p, data).unwrap();
        let b = fingerprint_file(&p).unwrap();
        assert_ne!(a, b);
        assert_eq!(a.len(), 64);
        std::fs::remove_dir_all(&dir).ok();
        assert_eq!(sha256_hex("abc").len(), 64);
    }
}
