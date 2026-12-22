package com.inspira.app.recovery

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AacEditTimingTest {
    @get:Rule val temp = TemporaryFolder()

    private fun ints(vararg values: Int) = ByteBuffer.allocate(4 * values.size)
        .apply { values.forEach { putInt(it) } }.array()
    private fun atom(name: String, body: ByteArray) = ints(8 + body.size) + name.toByteArray() + body
    private fun clip(delay: Int, count: Int = 1, rate: Int = 65536, version: Int = 0): ByteArray {
        val header = if (version == 0) ints(0, 0, 0) else ints(1 shl 24, 0, 0, 0, 0)
        val edit = if (version == 0) ints(0, count, 4544, delay, rate) else ints(1 shl 24, count, 0, 4544, 0, delay, rate)
        val track = atom("tkhd", header + ints(2)) + atom("mdia", atom("mdhd", header + ints(16000))) +
            atom("edts", atom("elst", edit))
        return atom("mdat", ByteArray(3024)) + atom("moov", atom("mvhd", header + ints(1000)) + atom("trak", track))
    }

    @Test fun onlyCorrectsDemonstrablyMisScaledDelayForTheSelectedTrack() {
        val file = temp.newFile()
        for (v in 0..1) {
            file.writeBytes(clip(1024, version = v))
            assertEquals(64000L, aacEditOffsetUs(file, 2, 16000, 16384))
            assertEquals(0L, aacEditOffsetUs(file, 2, 16000, 1024))
            assertEquals(0L, aacEditOffsetUs(file, 2, 16000, 8192))
            assertEquals(0L, aacEditOffsetUs(file, 1, 16000, 16384))
            assertEquals(0L, aacEditOffsetUs(file, 2, 48000, 16384))
        }
    }

    @Test fun leavesComplexEditsAndTruncatedOrInvalidBoxesToThePlatform() {
        val file = temp.newFile()
        for (bytes in listOf(clip(-1), clip(1024, count = 2), clip(1024, rate = 0),
                clip(1024).dropLast(1).toByteArray(), ints(1, 0, Int.MAX_VALUE, -1), ints(6, 0), byteArrayOf())) {
            file.writeBytes(bytes)
            assertEquals(0L, aacEditOffsetUs(file, 2, 16000, 16384))
        }
    }
}
