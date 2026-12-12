package org.leafoffice.core.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.leafoffice.core.engine.ffi.DetectedFormat
import org.leafoffice.core.engine.ffi.coreVersion
import org.leafoffice.core.engine.ffi.detectFormat

/**
 * The only entry point from Kotlin into the Rust core.
 *
 * Every call runs off the main thread: the first call also loads the native library, and engine
 * work (parsing, rendering) must never block a frame.
 */
object LeafEngine {

    /** How many leading bytes [detect] needs for reliable results. Mirrors `HEAD_LEN` in Rust. */
    const val DETECT_HEAD_BYTES: Int = 16 * 1024

    suspend fun version(): String = withContext(Dispatchers.Default) { coreVersion() }

    suspend fun detect(head: ByteArray, fileName: String?): DetectedFormat =
        withContext(Dispatchers.Default) { detectFormat(head, fileName) }
}
