package com.example.ioslock

import android.app.Application

/** Starts the ads once, when the app process starts, so ads are ready before they are needed. */
class AdsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Ads.init(this)
    }
}
