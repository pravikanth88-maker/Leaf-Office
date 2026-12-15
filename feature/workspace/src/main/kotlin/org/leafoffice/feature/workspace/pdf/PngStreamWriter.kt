package org.leafoffice.feature.workspace.pdf

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * Streaming PNG encoder (8-bit RGB) that writes IHDR, strip-by-strip compressed IDAT and IEND,
 * so a 600 DPI page never has to sit in memory as one bitmap.
 *
 * Rendered pages are opaque (white paper), so there is no alpha channel. Rows use the PNG "Up"
 * filter, which compresses text pages far better than no filter at almost no cost.
 */
internal class PngStreamWriter(
    private val out: OutputStream,
    private val width: Int,
    private val height: Int,
) {
    private val deflater = Deflater(Deflater.DEFAULT_COMPRESSION)
    private val deflateBuf = ByteArray(32 * 1024)
    private val idatBuf = ByteArrayOutputStream(IDAT_CHUNK)
    private val row = ByteArray(1 + width * 3)
    private var prev = ByteArray(width * 3)
    private var cur = ByteArray(width * 3)
    private var rowsWritten = 0

    fun writeHeader() {
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        val ihdr = ByteBuffer.allocate(13)
            .putInt(width)
            .putInt(height)
            .put(8) // bit depth
            .put(2) // colour type: RGB
            .put(0) // compression
            .put(0) // filter method
            .put(0) // no interlace
            .array()
        writeChunk("IHDR", ihdr)
    }

    /** Appends [stripHeight] rows of packed ARGB_8888 pixels (as from `Bitmap.getPixels`). */
    fun writeArgbStrip(pixels: IntArray, stripHeight: Int) {
        for (y in 0 until stripHeight) {
            val rowOff = y * width
            var i = 0
            for (x in 0 until width) {
                val argb = pixels[rowOff + x]
                cur[i++] = (argb ushr 16).toByte()
                cur[i++] = (argb ushr 8).toByte()
                cur[i++] = argb.toByte()
            }
            row[0] = 2 // filter: Up
            for (b in cur.indices) row[b + 1] = (cur[b] - prev[b]).toByte()
            val swap = prev
            prev = cur
            cur = swap
            rowsWritten++

            deflater.setInput(row)
            while (!deflater.needsInput()) {
                val n = deflater.deflate(deflateBuf)
                if (n > 0) idatBuf.write(deflateBuf, 0, n) else break
            }
            if (idatBuf.size() >= IDAT_CHUNK) flushIdat()
        }
    }

    fun finish() {
        check(rowsWritten == height) { "Wrote $rowsWritten rows, expected $height" }
        deflater.finish()
        while (!deflater.finished()) {
            val n = deflater.deflate(deflateBuf)
            if (n > 0) idatBuf.write(deflateBuf, 0, n)
        }
        flushIdat()
        deflater.end()
        writeChunk("IEND", ByteArray(0))
        out.flush()
    }

    private fun flushIdat() {
        if (idatBuf.size() == 0) return
        writeChunk("IDAT", idatBuf.toByteArray())
        idatBuf.reset()
    }

    private fun writeChunk(type: String, data: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        val crc = CRC32().apply {
            update(typeBytes)
            update(data)
        }.value.toInt()
        out.write(ByteBuffer.allocate(4).putInt(data.size).array())
        out.write(typeBytes)
        out.write(data)
        out.write(ByteBuffer.allocate(4).putInt(crc).array())
    }

    private companion object {
        const val IDAT_CHUNK = 64 * 1024
    }
}
