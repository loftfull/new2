package com.inspira.app.recovery

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Some platform MP4 extractors convert elst.media_time in movie ticks rather than
 * track ticks. Accept a correction only if the reported delay matches that exact
 * conversion and the edit describes a single, unit-rate audio segment.
 */
internal fun aacEditOffsetUs(file: File, trackId: Int, sampleRate: Int, reportedSamples: Int): Long {
    if (trackId <= 0 || sampleRate !in 8_000..192_000 || reportedSamples <= 0) return 0
    return try {
        RandomAccessFile(file, "r").use { input ->
            val mp4 = EditBoxes(input)
            val movie = mp4.child(Mp4Region(0, input.length()), "moov") ?: return 0
            val movieScale = mp4.headerValue(movie, "mvhd") ?: return 0
            val track = mp4.children(movie, "trak").singleOrNull { mp4.headerValue(it, "tkhd") == trackId } ?: return 0
            val media = mp4.child(track, "mdia") ?: return 0
            val scale = mp4.headerValue(media, "mdhd") ?: return 0
            if (scale != sampleRate || movieScale !in 1 until scale) return 0
            val edits = mp4.child(track, "edts") ?: return 0
            val list = mp4.child(edits, "elst") ?: return 0
            if (list.size !in setOf(20L, 28L)) return 0
            input.seek(list.start)
            val version = input.readInt() ushr 24
            if (input.readInt() != 1) return 0
            val delay = when {
                version == 0 && list.size == 20L -> { input.readInt(); input.readInt().toLong() }
                version == 1 && list.size == 28L -> { input.readLong(); input.readLong() }
                else -> return 0
            }
            if (input.readInt() != 65536 || delay !in 1..4096L || reportedSamples <= delay ||
                delay * sampleRate / movieScale != reportedSamples.toLong()) return 0
            delay * 1_000_000L / scale
        }
    } catch (_: IOException) { 0 }
}

private data class Mp4Region(val start: Long, val end: Long) { val size get() = end - start }

private class EditBoxes(private val file: RandomAccessFile) {
    private var remaining = 2048

    fun headerValue(parent: Mp4Region, name: String): Int? {
        val box = child(parent, name) ?: return null
        if (box.size < 16) return null
        file.seek(box.start)
        val offset = when (file.readUnsignedByte()) {
            0 -> 12L
            1 -> 20L
            else -> return null
        }
        if (box.size < offset + 4) return null
        file.seek(box.start + offset)
        return file.readInt()
    }

    fun child(parent: Mp4Region, name: String) = children(parent, name).singleOrNull()

    fun children(parent: Mp4Region, name: String): List<Mp4Region> {
        val result = mutableListOf<Mp4Region>()
        var pos = parent.start
        while (pos < parent.end) {
            if (--remaining < 0 || parent.end - pos < 8) throw IOException()
            file.seek(pos)
            val length = file.readInt().toLong() and 0xffffffffL
            val type = file.readInt()
            val size = when (length) {
                0L -> parent.end - pos
                1L -> if (parent.end - pos >= 16) file.readLong() else throw IOException()
                else -> length
            }
            if (size < file.filePointer - pos || size > parent.end - pos) throw IOException()
            if (type == name.fold(0) { acc, c -> (acc shl 8) or c.code })
                result.add(Mp4Region(file.filePointer, pos + size))
            pos += size
        }
        return result
    }
}
