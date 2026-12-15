package org.leafoffice.feature.workspace.pdf

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

class PngStreamWriterTest {

    @Test
    fun encodesValidRgbaPngDecodableByImageIO() {
        val w = 32
        val h = 24
        val strip1 = IntArray(w * 12) { idx ->
            if (idx % 2 == 0) 0xFF2E6F40.toInt() else 0xFFFFFFFF.toInt()
        }
        val strip2 = IntArray(w * 12) { 0xFF1E5F74.toInt() }

        val out = ByteArrayOutputStream()
        val writer = PngStreamWriter(out, w, h)
        writer.writeHeader()
        writer.writeArgbStrip(strip1, 12)
        writer.writeArgbStrip(strip2, 12)
        writer.finish()

        val img = ImageIO.read(ByteArrayInputStream(out.toByteArray()))
        assertEquals(w, img.width)
        assertEquals(h, img.height)
        assertEquals(0xFF2E6F40.toInt(), img.getRGB(0, 0))
        assertEquals(0xFF1E5F74.toInt(), img.getRGB(5, 18))
    }

    @Test
    fun largeImageAcrossManyStripsDecodesExactly() {
        // Wide enough that the deflater produces several IDAT chunks, with a gradient that
        // exercises the Up filter's wrap-around arithmetic.
        val w = 1200
        val h = 700
        fun px(x: Int, y: Int) = (0xFF shl 24) or ((x * 7 + y) and 0xFF shl 16) or ((y * 3) and 0xFF shl 8) or ((x xor y) and 0xFF)
        val out = ByteArrayOutputStream()
        val writer = PngStreamWriter(out, w, h)
        writer.writeHeader()
        var y0 = 0
        while (y0 < h) {
            val sh = minOf(128, h - y0)
            writer.writeArgbStrip(IntArray(w * sh) { i -> px(i % w, y0 + i / w) }, sh)
            y0 += sh
        }
        writer.finish()
        val img = ImageIO.read(ByteArrayInputStream(out.toByteArray()))
        for ((x, y) in listOf(0 to 0, 1199 to 0, 0 to 699, 1199 to 699, 517 to 333, 3 to 128, 3 to 127)) {
            assertEquals("pixel $x,$y", px(x, y), img.getRGB(x, y))
        }
    }

    @Test
    fun parsesPageRanges() {
        assertEquals(listOf(0, 1, 2, 6), parsePageRange("1-3, 7", 10))
        assertEquals(listOf(0, 1, 2), parsePageRange("all", 3))
    }
}
