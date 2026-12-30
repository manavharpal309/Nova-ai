package com.nova.live

import android.app.Application
import android.content.Context
import android.os.SystemClock

class NovaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        processStartElapsed = SystemClock.elapsedRealtime()
        appContext = applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                Diag.recordCrash(this, throwable)
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    companion object {
        @Volatile
        var appContext: Context? = null
            private set

        @Volatile
        var processStartElapsed: Long = 0L
            private set
    }
}
