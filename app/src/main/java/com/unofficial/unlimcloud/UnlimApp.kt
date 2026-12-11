package com.unofficial.unlimcloud

import android.app.Application

class UnlimApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLogger.install(this)
        Lang.init(this)
        Security.init(this)
    }
}
