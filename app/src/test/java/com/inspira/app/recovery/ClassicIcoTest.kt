package com.inspira.app.recovery

import android.graphics.BitmapFactory
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ClassicIcoTest {
    private fun dib(width: Int, height: Int, pixels: IntArray, transparent: Set<Int> = emptySet(), padding: Int = 0): ByteArray {
        val stride = ((width + 31) / 32) * 4
        val out = ByteBuffer.allocate(40 + width * height * 4 + padding + stride * height).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(40).putInt(width).putInt(height * 2).putShort(1).putShort(32)
            .putInt(0).putInt(width * height * 4).putInt(0).putInt(0).putInt(0).putInt(0)
        for (sourceY in height - 1 downTo 0) for (x in 0 until width) {
            val value = pixels[sourceY * width + x]
            out.put((value and 255).toByte()).put((value ushr 8 and 255).toByte())
                .put((value ushr 16 and 255).toByte()).put((value ushr 24).toByte())
        }
        out.position(out.position() + padding)
        for (sourceY in height - 1 downTo 0) {
            val row = ByteArray(stride)
            for (x in 0 until width) if (sourceY * width + x in transparent)
                row[x / 8] = (row[x / 8].toInt() or (0x80 ushr (x % 8))).toByte()
            out.put(row)
        }
        return out.array()
    }

    private fun ico(vararg sizes: Int): ByteArray {
        val payloads = sizes.map { size -> dib(size, size, IntArray(size * size) { 0xFF2255AA.toInt() }) }
        val header = 6 + sizes.size * 16
        val out = ByteBuffer.allocate(header + payloads.sumOf { it.size }).order(ByteOrder.LITTLE_ENDIAN)
        out.putShort(0).putShort(1).putShort(sizes.size.toShort())
        var offset = header
        for ((index, size) in sizes.withIndex()) {
            out.put(size.toByte()).put(size.toByte()).put(0).put(0).putShort(1).putShort(32)
                .putInt(payloads[index].size).putInt(offset)
            offset += payloads[index].size
        }
        payloads.forEach { out.put(it) }
        return out.array()
    }

    @Test fun bgraChannelsBottomUpRowsAndActualAlphaSurviveNativePngConversion() {
        val colors = intArrayOf(0xFFFF0000.toInt(), 0x8000FF00.toInt(), 0xFF0000FF.toInt(), 0x00FFFFFF)
        // Compatibility masks must not override a meaningful 32-bit alpha channel.
        val png = classicIcoPng(dib(2, 2, colors, setOf(0, 1, 2, 3), padding = 12), 2, 2)!!
        val image = BitmapFactory.decodeByteArray(png, 0, png.size)!!
        try {
            assertEquals(2, image.width); assertEquals(2, image.height)
            assertEquals(colors[0], image.getPixel(0, 0))
            assertEquals(colors[1], image.getPixel(1, 0))
            assertEquals(colors[2], image.getPixel(0, 1))
            assertEquals(0, image.getPixel(1, 1) ushr 24)
        } finally { image.recycle() }
    }

    @Test fun unusedAlphaUsesThePaddedAndMaskFromTheEndOfThePayload() {
        val pixels = intArrayOf(0x00FF0000, 0x0000FF00, 0x000000FF, 0x00AAAAAA, 0x0000FFFF, 0x00FF00FF)
        val png = classicIcoPng(dib(3, 2, pixels, setOf(0), padding = 8), 3, 2)!!
        val image = BitmapFactory.decodeByteArray(png, 0, png.size)!!
        try {
            assertEquals(0, image.getPixel(0, 0) ushr 24)
            assertEquals(0xFF00FF00.toInt(), image.getPixel(1, 0))
            assertEquals(0xFF0000FF.toInt(), image.getPixel(2, 0))
            assertEquals(0xFFFF00FF.toInt(), image.getPixel(2, 1))
        } finally { image.recycle() }
    }

    @Test fun supportedSixteenAndThirtyTwoPixelEntriesChooseTheLargestNativePng() {
        val png = sourceIconImageBytes(ico(16, 32))!!
        val image = BitmapFactory.decodeByteArray(png, 0, png.size)!!
        try { assertEquals(32, image.width); assertEquals(32, image.height) } finally { image.recycle() }
        val single = sourceIconImageBytes(ico(16))!!
        val small = BitmapFactory.decodeByteArray(single, 0, single.size)!!
        try { assertEquals(16, small.width); assertEquals(16, small.height) } finally { small.recycle() }
        // Optional additional replay, explicitly enabled by the lead with saved public HTTP captures.
        System.getenv("INSTA_FAVICON_SAMPLE_DIR")?.let { directory ->
            val output = System.getenv("INSTA_FAVICON_OUTPUT_DIR")?.let(::File)?.apply { mkdirs() }
            for (host in listOf("github.com", "developer.android.com")) {
                val encoded = sourceIconImageBytes(File(directory, "$host.ico").readBytes())!!
                val bitmap = BitmapFactory.decodeByteArray(encoded, 0, encoded.size)!!
                try {
                    assertEquals(host, 32, bitmap.width); assertEquals(host, 32, bitmap.height)
                    assertTrue(host, (0 until 32).any { y -> (0 until 32).any { x -> bitmap.getPixel(x, y) ushr 24 > 0 } })
                    output?.resolve("$host.png")?.writeBytes(encoded)
                    println("Public favicon replay: $host 32x32 PNG ${encoded.size} bytes")
                } finally { bitmap.recycle() }
            }
        }
    }

    @Test fun unsupportedHeadersCompressionDimensionsAndTruncatedPixelsAreRejected() {
        val valid = dib(16, 16, IntArray(256) { 0xFF123456.toInt() })
        assertNull(classicIcoPng(valid.copyOf(50), 16, 16))
        assertNull(classicIcoPng(valid, 32, 16))
        assertNull(classicIcoPng(valid, 65_536, 16))
        assertNull(classicIcoPng(ByteBuffer.wrap(valid.copyOf()).order(ByteOrder.LITTLE_ENDIAN).putInt(16, 1).array(), 16, 16))
        assertNull(classicIcoPng(ByteBuffer.wrap(valid.copyOf()).order(ByteOrder.LITTLE_ENDIAN).putShort(14, 24).array(), 16, 16))
        assertNull(classicIcoPng(ByteBuffer.wrap(valid.copyOf()).order(ByteOrder.LITTLE_ENDIAN).putInt(8, Int.MIN_VALUE).array(), 16, 16))
        assertNull(classicIcoPng(dib(2, 2, IntArray(4) { 0x00123456 }).copyOf(56), 2, 2))
    }
}
