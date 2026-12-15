package com.inspira.app.recovery

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35])
class VideoPositionHandoffTest {
    private fun asset(id: String = "video", sha: String = "a".repeat(64)) =
        JSONObject().put("id", id).put("sha256", sha).put("mimeType", "video/mp4")

    @Test fun fullScreenSeekReplacesInlineCheckpointForTheSameVideo() {
        val video = asset()
        val inline = recordVideoPosition(emptyMap(), "material", video, 1_250L)
        val afterFullscreenSeek = recordVideoPosition(inline, "material", video, 18_500L)
        assertEquals(18_500L, afterFullscreenSeek[videoPlaybackKey("material", video)])
        assertEquals(1_250L, inline[videoPlaybackKey("material", video)])
    }

    @Test fun checkpointCannotLeakAcrossMaterialsAttachmentsOrReplacementBytes() {
        val video = asset()
        val positions = recordVideoPosition(emptyMap(), "material", video, 9_000L)
        assertNull(positions[videoPlaybackKey("other-material", video)])
        assertNull(positions[videoPlaybackKey("material", asset("other-video"))])
        assertNull(positions[videoPlaybackKey("material", asset(sha = "b".repeat(64)))])
        assertEquals(0L, recordVideoPosition(positions, "material", video, -5L)[videoPlaybackKey("material", video)])
    }
}
