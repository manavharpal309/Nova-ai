package com.nova.live

import android.app.Application
import android.content.Context

class NovaApp : Application() {
    override fun onCreate() {
        super.onCreate()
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
    }
}
