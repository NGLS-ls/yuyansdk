package com.yuyan.imemodule

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import com.yuyan.imemodule.application.Launcher
import com.yuyan.imemodule.utils.thread.ThreadPoolUtils
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal object ImeTestEnv {
    private val initialized = AtomicBoolean(false)

    val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    fun ensureInitialized() {
        if (initialized.compareAndSet(false, true)) {
            onMain { Launcher.instance.initData(context.applicationContext) }
            val latch = CountDownLatch(1)
            ThreadPoolUtils.executeSingleton { latch.countDown() }
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw IllegalStateException("Timed out waiting for Launcher initialization")
            }
        }
    }

    fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            result = runCatching(block)
        }
        return result!!.getOrThrow()
    }
}
