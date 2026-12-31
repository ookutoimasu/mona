package com.example

import android.app.Application
import com.example.diagnostics.CrashReportStore

class MonaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReportStore.installDefaultHandler(this)
    }
}
