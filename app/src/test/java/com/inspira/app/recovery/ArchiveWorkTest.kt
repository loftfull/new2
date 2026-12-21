package com.inspira.app.recovery

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ArchiveWorkTest {
    @Test fun anActiveArchiveRejectsDuplicateWorkAndWaitsForResultAcknowledgment() {
        val scope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)
        val work = ArchiveWork(scope)
        val entered = CountDownLatch(1)
        val allowFinish = CountDownLatch(1)
        val ranTwice = java.util.concurrent.atomic.AtomicBoolean(false)
        try {
            work.start(ArchiveOperation.Writing, "Запись не завершена") {
                entered.countDown()
                check(allowFinish.await(10, TimeUnit.SECONDS))
                ArchiveCompletion.Written
            }
            shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            assertEquals(ArchiveOperation.Writing, work.operation)
            work.start(ArchiveOperation.Restoring, "Проверка не завершена") {
                ranTwice.set(true)
                ArchiveCompletion.Written
            }
            allowFinish.countDown()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (work.completion == null && System.nanoTime() < deadline) {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                Thread.sleep(5)
            }
            assertSame(ArchiveCompletion.Written, work.completion)
            assertNull(work.operation)
            work.start(ArchiveOperation.Writing, "Повтор") {
                ranTwice.set(true)
                ArchiveCompletion.Written
            }
            assertNull(work.operation)
            assertFalse(ranTwice.get())
            work.acknowledge(ArchiveCompletion.Written)
            assertNull(work.completion)
        } finally {
            allowFinish.countDown()
            scope.cancel()
        }
    }
}
