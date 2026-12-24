package org.leafoffice.core.ai

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class NativeGenerationTest {

    private class Fake(private val body: Fake.(onChunk: (String) -> Unit, onDone: () -> Unit, onError: (Throwable) -> Unit) -> Unit) :
        NativeGeneration<String> {
        val log = CopyOnWriteArrayList<String>()
        lateinit var done: () -> Unit

        override fun start(onChunk: (String) -> Unit, onDone: () -> Unit, onError: (Throwable) -> Unit) {
            done = onDone
            body(onChunk, onDone, onError)
        }

        override fun cancel() {
            log += "cancel"
            // The native side takes a moment to notice.
            thread {
                Thread.sleep(100)
                log += "stopped"
                done()
            }
        }

        override fun close() {
            log += "close"
        }
    }

    @Test
    fun deliversChunksInOrderThenCloses() = runBlocking {
        val fake = Fake { onChunk, onDone, _ ->
            onChunk("a")
            onChunk("b")
            onDone()
        }
        val got = mutableListOf<String>()
        fake.collectChunks { got += it }
        assertEquals(listOf("a", "b"), got)
        assertEquals(listOf("close"), fake.log.toList())
    }

    @Test
    fun cancellingFreesMemoryOnlyAfterNativeStops() = runBlocking {
        val first = CompletableDeferred<Unit>()
        val fake = Fake { onChunk, _, _ -> onChunk("a") }
        val job = launch(Dispatchers.Default) { fake.collectChunks { first.complete(Unit) } }
        withTimeout(5_000) {
            first.await()
            job.cancel()
            job.join()
        }
        assertEquals(listOf("cancel", "stopped", "close"), fake.log.toList())
    }

    @Test
    fun nativeErrorIsReportedAndClosed() = runBlocking {
        val fake = Fake { _, _, onError -> onError(IllegalStateException("bad model")) }
        val error = runCatching { fake.collectChunks { } }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertEquals(listOf("close"), fake.log.toList())
    }

    @Test
    fun failureToStartDoesNotHang() = runBlocking {
        val fake = Fake { _, _, _ -> error("cannot start") }
        val error = withTimeout(5_000) { runCatching { fake.collectChunks { } }.exceptionOrNull() }
        assertTrue(error is IllegalStateException)
        assertEquals(listOf("close"), fake.log.toList())
    }
}
