package com.rnr.deenfocus

import android.content.Context
import android.os.Looper
import android.os.Process
import android.util.Log
import androidx.annotation.VisibleForTesting
import io.flutter.FlutterInjector
import io.flutter.embedding.engine.FlutterJNI

/**
 * Makes Flutter's process-wide default font manager exist before AudioService
 * runs the Dart entrypoint.
 *
 * Play ANR (armeabi-v7a): `Engine::Run` → `SetupDefaultFontManager` →
 * `txt::GetDefaultFontManager` blocked on `__cxa_guard_acquire` while
 * `flutter-worker-*` was inside `nativePrefetchDefaultFontManager`.
 *
 * [io.flutter.embedding.engine.loader.FlutterLoader] always passes
 * `--prefetched-default-font-manager`, so engine launch calls
 * `GetDefaultFontManager` on the platform thread when the root isolate is
 * created. Loader also fires `prefetchDefaultFontManager()` on a pool thread
 * and does not wait for it. Those two calls take the same C++ static
 * initializer. The UI thread then waits on the guard while the worker is
 * not scheduled (priority inversion).
 *
 * This installs one [FlutterJNI] so every prefetch joins a single background
 * scan. The main thread never enters the native initializer. It only waits
 * on a Java monitor for a scan that has already been running since
 * [android.app.Application.attachBaseContext].
 */
object FlutterFontManagerWarmup {
    private const val TAG = "FlutterFontWarmup"

    @Volatile
    private var hookInstalled = false

    /**
     * Install the JNI hook and start FlutterLoader. Call from
     * [android.app.Application.attachBaseContext] on the main thread, before any
     * other Flutter use. Content providers then overlap the font scan.
     */
    @JvmStatic
    fun install(context: Context) {
        if (hookInstalled) {
            return
        }
        synchronized(this) {
            if (hookInstalled) {
                return
            }
            try {
                val appContext = context.applicationContext ?: context
                val injector = FlutterInjector.Builder()
                    .setFlutterJNIFactory(SerializedFontJniFactory())
                    .build()
                FlutterInjector.setInstance(injector)
                // Schedules native load. Returns immediately. Font prefetch starts
                // from loadLibrary on FlutterLoader's background init task.
                injector.flutterLoader().startInitialization(appContext)
                hookInstalled = true
            } catch (t: Throwable) {
                Log.w(TAG, "Flutter font warmup hook not installed", t)
            }
        }
    }

    /**
     * Block until the background font scan has finished. Does not call native
     * code. Safe to call more than once. Must run on the main thread.
     */
    @JvmStatic
    fun ensureReady(context: Context) {
        install(context)
        if (!hookInstalled) {
            return
        }
        try {
            FontPrefetchGate.awaitSuccess()
        } catch (t: Throwable) {
            // Engine::Run still calls GetDefaultFontManager. The scan thread has
            // already left the C++ guard if it failed.
            Log.w(TAG, "Font prefetch did not finish; engine will initialize fonts itself", t)
        }
    }

    @VisibleForTesting
    fun resetForTest() {
        hookInstalled = false
        FontPrefetchGate.reset()
    }

    @VisibleForTesting
    fun isHookInstalledForTest(): Boolean = hookInstalled

    private class SerializedFontJniFactory : FlutterJNI.Factory() {
        override fun provideFlutterJNI(): FlutterJNI = SerializedFontFlutterJNI()
    }

    private class SerializedFontFlutterJNI : FlutterJNI() {
        override fun loadLibrary(context: Context) {
            try {
                super.loadLibrary(context)
            } catch (t: Throwable) {
                FontPrefetchGate.fail(t)
                throw t
            }
            FontPrefetchGate.arm { super.prefetchDefaultFontManager() }
            // Do not scan fonts on FlutterLoader's init task. That task is what
            // ensureInitializationComplete waits for on the main thread.
            FontPrefetchGate.startOnBackground()
        }

        override fun prefetchDefaultFontManager() {
            FontPrefetchGate.arm { super.prefetchDefaultFontManager() }
            try {
                FontPrefetchGate.runOrAwait(Looper.myLooper() == Looper.getMainLooper())
            } catch (t: Throwable) {
                // FlutterLoader invokes this from its worker and does not catch.
                // An exception here kills the process via the thread's uncaught handler.
                Log.w(TAG, "Joining font prefetch failed", t)
            }
        }
    }
}

/**
 * Single-flight gate for `txt::GetDefaultFontManager()`. Native work runs on
 * one background thread. Every other caller, including the main thread, waits
 * on [monitor] and never enters the C++ static initializer.
 */
internal object FontPrefetchGate {
    private enum class Phase {
        IDLE,
        RUNNING,
        SUCCESS,
        FAILED,
    }

    private val monitor = Object()
    private var phase = Phase.IDLE
    private var failure: Throwable? = null
    private var nativeCall: (() -> Unit)? = null

    fun arm(native: () -> Unit) {
        synchronized(monitor) {
            if (nativeCall == null || phase == Phase.FAILED) {
                nativeCall = native
            }
        }
    }

    fun startOnBackground() {
        val start = synchronized(monitor) {
            if (phase == Phase.SUCCESS || phase == Phase.RUNNING) {
                false
            } else {
                phase = Phase.RUNNING
                true
            }
        }
        if (start) {
            startWorker()
        }
    }

    /**
     * @param callerIsMain when true, this caller never runs [nativeCall] inline
     */
    fun runOrAwait(callerIsMain: Boolean) {
        val lead = synchronized(monitor) {
            when (phase) {
                Phase.SUCCESS -> return
                Phase.RUNNING -> false
                Phase.IDLE, Phase.FAILED -> {
                    phase = Phase.RUNNING
                    true
                }
            }
        }
        if (!lead) {
            awaitSuccess()
            return
        }
        if (callerIsMain) {
            startWorker()
            awaitSuccess()
            return
        }
        runNative()
    }

    fun awaitSuccess() {
        synchronized(monitor) {
            while (phase == Phase.IDLE || phase == Phase.RUNNING) {
                try {
                    monitor.wait()
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw IllegalStateException("Font prefetch interrupted", interrupted)
                }
            }
            if (phase == Phase.FAILED) {
                throw failure ?: IllegalStateException("Font prefetch failed")
            }
        }
    }

    fun fail(t: Throwable) {
        synchronized(monitor) {
            if (phase == Phase.SUCCESS) {
                return
            }
            phase = Phase.FAILED
            failure = t
            monitor.notifyAll()
        }
    }

    fun reset() {
        synchronized(monitor) {
            phase = Phase.IDLE
            failure = null
            nativeCall = null
            monitor.notifyAll()
        }
    }

    private fun startWorker() {
        Thread({
            runNative()
        }, "deen-font-prefetch").apply {
            isDaemon = false
            start()
        }
    }

    private fun runNative() {
        val call = synchronized(monitor) { nativeCall }
        if (call == null) {
            fail(IllegalStateException("Font prefetch was not armed"))
            return
        }
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
        } catch (_: Throwable) {
            // Priority is a hint. The scan still runs.
        }
        try {
            call()
            synchronized(monitor) {
                phase = Phase.SUCCESS
                failure = null
                monitor.notifyAll()
            }
        } catch (t: Throwable) {
            fail(t)
        }
    }
}
