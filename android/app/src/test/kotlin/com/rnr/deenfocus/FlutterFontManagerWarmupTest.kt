package com.rnr.deenfocus

import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FlutterFontManagerWarmupTest {

    @Before
    fun reset() {
        FontPrefetchGate.reset()
    }

    @Test
    fun flutterLoaderStylePrefetch_runsNativeOnce() {
        val calls = AtomicInteger(0)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        FontPrefetchGate.arm {
            calls.incrementAndGet()
            entered.countDown()
            assertTrue(release.await(2, TimeUnit.SECONDS))
        }

        val finished = CountDownLatch(2)
        repeat(2) {
            Thread {
                FontPrefetchGate.runOrAwait(callerIsMain = false)
                finished.countDown()
            }.start()
        }

        assertTrue(entered.await(2, TimeUnit.SECONDS))
        assertEquals(1, calls.get())
        release.countDown()
        assertTrue(finished.await(2, TimeUnit.SECONDS))
        assertEquals(1, calls.get())
    }

    @Test
    fun mainThreadCaller_doesNotRunNativeInline() {
        val nativeThread = AtomicReference<Thread>()
        FontPrefetchGate.arm {
            nativeThread.set(Thread.currentThread())
        }

        FontPrefetchGate.runOrAwait(callerIsMain = true)

        assertNotEquals(Looper.getMainLooper().thread, nativeThread.get())
        assertNotEquals(Thread.currentThread(), nativeThread.get())
    }

    @Test
    fun awaitOnMain_waitsForBackgroundScanThenReturns() {
        val nativeThread = AtomicReference<Thread>()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        FontPrefetchGate.arm {
            nativeThread.set(Thread.currentThread())
            started.countDown()
            assertTrue(release.await(2, TimeUnit.SECONDS))
        }
        FontPrefetchGate.startOnBackground()
        assertTrue(started.await(2, TimeUnit.SECONDS))

        val finished = CountDownLatch(1)
        val waiter = Thread {
            FontPrefetchGate.awaitSuccess()
            finished.countDown()
        }
        waiter.start()
        Thread.sleep(40)
        assertEquals(1, finished.count)
        release.countDown()

        assertTrue(finished.await(2, TimeUnit.SECONDS))
        assertNotEquals(Looper.getMainLooper().thread, nativeThread.get())
        // Second join is instant and does not scan again.
        FontPrefetchGate.awaitSuccess()
    }

    @Test
    fun failure_unblocksWaiter_andRetryRunsNativeAgain() {
        val calls = AtomicInteger(0)
        FontPrefetchGate.arm {
            calls.incrementAndGet()
            error("scan failed")
        }
        FontPrefetchGate.startOnBackground()
        try {
            FontPrefetchGate.awaitSuccess()
            fail("expected prefetch failure")
        } catch (t: IllegalStateException) {
            assertTrue(t.message?.contains("scan failed") == true)
        }
        assertEquals(1, calls.get())

        FontPrefetchGate.arm { calls.incrementAndGet() }
        FontPrefetchGate.startOnBackground()
        FontPrefetchGate.awaitSuccess()
        assertEquals(2, calls.get())
    }

    @Test
    fun success_isSticky_forLaterFlutterLoaderPrefetch() {
        val calls = AtomicInteger(0)
        FontPrefetchGate.arm { calls.incrementAndGet() }
        FontPrefetchGate.startOnBackground()
        FontPrefetchGate.awaitSuccess()

        FontPrefetchGate.runOrAwait(callerIsMain = false)
        FontPrefetchGate.runOrAwait(callerIsMain = true)
        assertEquals(1, calls.get())
        assertSame(Thread.currentThread(), Looper.getMainLooper().thread)
    }
}
