package com.aircast.app

import com.aircast.core.Release

/** Tells once after an update what it brought. */
object News {
    private const val WEEK = 7 * 24 * 3_600_000L

    /** The headlines of this version, until they were opened or a week has passed. Empty after a first install. */
    fun waiting(): List<String> {
        val app = App.instance
        if (app.prefs.newsSeen == BuildConfig.VERSION_NAME) return emptyList()
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        if (info.firstInstallTime == info.lastUpdateTime || System.currentTimeMillis() - info.lastUpdateTime > WEEK) { seen(); return emptyList() }
        return Release.highlights(BuildConfig.CHANGES)
    }

    fun seen() { App.instance.prefs.newsSeen = BuildConfig.VERSION_NAME }
}
