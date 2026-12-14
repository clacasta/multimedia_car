package com.clacasta.multimediacar

import android.app.Application
import com.clacasta.multimediacar.usage.UsageTracker

class App : Application() {

    lateinit var usage: UsageTracker
        private set

    override fun onCreate() {
        super.onCreate()
        usage = UsageTracker(this).also { it.start() }
    }
}
