package com.inspira.app.recovery

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream

/** Bounded classic ICO support: uncompressed 32-bit BGRA DIB, never guessed palette/RLE/bitfield layouts. */
internal fun classicIcoPng(dib: ByteArray, declaredWidth: Int, declaredHeight: Int): ByteArray? = runCatching {
    if (dib.size !in 40..SOURCE_ICON_BYTES || declaredWidth !in 1..256 || declaredHeight !in 1..256) return@runCatching null
    fun uint16(offset: Int) = (dib[offset].toInt() and 255) or ((dib[offset + 1].toInt() and 255) shl 8)
    fun uint32(offset: Int): Long = (0..3).sumOf { (dib[offset + it].toLong() and 255) shl (it * 8) }
    val header = uint32(0)
    if (header !in setOf(40L, 108L, 124L) || header > dib.size) return@runCatching null
    val width = uint32(4).toInt()
    val combinedHeight = uint32(8).toInt().toLong()
    if (width != declaredWidth || kotlin.math.abs(combinedHeight) != declaredHeight.toLong() * 2 ||
        uint16(12) != 1 || uint16(14) != 32 || uint32(16) != 0L || uint32(32) != 0L) return@runCatching null
    val height = declaredHeight
    val pixelEnd = header + width.toLong() * height * 4
    if (pixelEnd > dib.size) return@runCatching null
    val maskStride = ((width + 31) / 32) * 4
    // Some encoders pad after XOR pixels. The AND mask is the final bitmap.
    val maskOffset = dib.size - maskStride * height
    val hasMask = maskOffset.toLong() >= pixelEnd
    val pixelStart = header.toInt()
    val hasAlpha = (0 until width * height).any { dib[pixelStart + it * 4 + 3] != 0.toByte() }
    if (!hasAlpha && !hasMask) return@runCatching null
    val pixels = IntArray(width * height)
    for (y in 0 until height) {
        val sourceY = if (combinedHeight > 0) height - 1 - y else y
        for (x in 0 until width) {
            val offset = pixelStart + (sourceY * width + x) * 4
            val blue = dib[offset].toInt() and 255
            val green = dib[offset + 1].toInt() and 255
            val red = dib[offset + 2].toInt() and 255
            val alpha = if (hasAlpha) dib[offset + 3].toInt() and 255 else {
                val transparent = (dib[maskOffset + sourceY * maskStride + x / 8].toInt() and
                    (0x80 ushr (x % 8))) != 0
                if (transparent) 0 else 255
            }
            pixels[y * width + x] = (alpha shl 24) or (red shl 16) or (green shl 8) or blue
        }
    }
    val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    try {
        ByteArrayOutputStream().also { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            .toByteArray().takeIf { it.size in 1..SOURCE_ICON_BYTES }
    } finally { bitmap.recycle() }
}.getOrNull()
