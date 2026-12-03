package com.rnr.deenfocus

import android.app.Application
import android.util.Log

/**
 * Custom Application so TikTok App Events can initialize before the first Flutter frame
 * (InstallApp / LaunchAPP auto events). Embedding v2 does not require FlutterApplication.
 */
class DeenFocusApplication : Application() {
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(base)
        // Start FlutterLoader before content providers so the font scan overlaps
        // them. AudioService binds to its own class, so this process-wide hook is
        // what covers a media-button cold start as well as the activity.
        FlutterFontManagerWarmup.install(this)
    }

    override fun onCreate() {
        super.onCreate()
        try {
            TikTokAppEventsBridge.attach(this)
            TikTokAppEventsBridge.initializeFromBuildConfig(this)
        } catch (t: Throwable) {
            Log.w("DeenFocusApplication", "TikTok early init failed safely", t)
        }
        try {
            MetaAppEventsBridge.attach(this)
            MetaAppEventsBridge.initializeFromBuildConfig(this)
        } catch (t: Throwable) {
            Log.w("DeenFocusApplication", "Meta early init failed safely", t)
        }
        // Join the scan after the analytics init above so that work overlaps it.
        // Service.onCreate and Activity.onCreate both run after this returns.
        FlutterFontManagerWarmup.ensureReady(this)
    }
}
