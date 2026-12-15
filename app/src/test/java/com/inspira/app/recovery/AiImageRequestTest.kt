package com.inspira.app.recovery

import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AiImageRequestTest {
    @Test fun cancellationInterruptsReadingAnAlreadyOpenedResponseAndClosesIt() = runBlocking {
        val reading = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val call = DeferredCall()
        val body = object : ResponseBody() {
            private val stream = object : Source {
                override fun timeout() = Timeout.NONE
                override fun read(sink: Buffer, byteCount: Long): Long {
                    reading.countDown()
                    if (!call.cancelled.await(5, TimeUnit.SECONDS)) throw IOException("Call did not cancel")
                    throw IOException("Cancelled")
                }
                override fun close() = closed.countDown()
            }.buffer()
            override fun contentLength() = -1L
            override fun contentType() = null
            override fun source() = stream
        }
        var payloadDelivered = false
        val request = launch(start = CoroutineStart.UNDISPATCHED) {
            call.awaitAiImagePayload()
            payloadDelivered = true
        }
        val callbackThread = Thread { call.respond(200, body) }.apply { start() }
        try {
            assertTrue(reading.await(5, TimeUnit.SECONDS))
            request.cancelAndJoin()
            assertTrue(call.isCanceled())
            assertTrue(closed.await(5, TimeUnit.SECONDS))
            assertFalse(payloadDelivered)
        } finally {
            call.cancel()
            callbackThread.join(5_000)
        }
    }

    @Test fun successfulResponseReturnsOnlyTheEncodedImage() = runBlocking {
        val call = DeferredCall()
        var payload = ""
        val request = launch(start = CoroutineStart.UNDISPATCHED) { payload = call.awaitAiImagePayload() }
        call.respond(200, """{"data":[{"b64_json":"image-bytes"}]}""".toResponseBody())
        request.join()
        assertEquals("image-bytes", payload)
    }

    @Test fun explicitOutputKeepsLowQualityAndThePostIsNotReplayable() {
        val file = File.createTempFile("ai-image-size", ".jpg")
        try {
            val body = AiImageEdit.editBody(file, "image/jpeg", "Правка", size = AiPhotoSize.Landscape.parameter)
            fun field(name: String) = body.parts.single {
                it.headers?.get("Content-Disposition")?.contains("name=\"$name\"") == true
            }.body.let { part -> Buffer().also(part::writeTo).readUtf8() }
            assertEquals("1536x1024", field("size"))
            assertEquals("low", field("quality"))
            assertEquals("png", field("output_format"))
            assertTrue(body.singleUse().isOneShot())
        } finally {
            file.delete()
        }
    }

    private class DeferredCall : Call {
        val cancelled = CountDownLatch(1)
        private lateinit var callback: Callback

        override fun request() = Request.Builder().url("https://example.invalid/v1/images/edits").build()
        override fun execute(): Response = error("Only asynchronous requests are supported")
        override fun enqueue(responseCallback: Callback) { callback = responseCallback }
        override fun cancel() = cancelled.countDown()
        override fun isExecuted() = ::callback.isInitialized
        override fun isCanceled() = cancelled.count == 0L
        override fun timeout() = Timeout.NONE
        override fun clone() = DeferredCall()

        fun respond(status: Int, body: ResponseBody) {
            val response = Response.Builder().request(request()).code(status).protocol(Protocol.HTTP_2)
                .message("Response").body(body).build()
            callback.onResponse(this, response)
        }
    }
}
