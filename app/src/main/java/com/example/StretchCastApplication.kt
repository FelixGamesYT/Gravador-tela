package com.example

import android.app.Application
import com.example.logging.AppLogger

class StretchCastApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLogger.init(this)
    }
}
