package com.aircast.app

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h860dp-port-xhdpi")
class PhoneScreensTest : Screens(false) {
    @Test fun `opens on sharing, and receives only when asked`() {
        open()
        assertShows("Share this phone")
        shot("phone-share")
        tap("Receive"); assertShows("Start receiving"); shot("phone-receive")
        tap("Settings"); assertShows("Who can connect"); shot("phone-settings")
        tap("Media"); assertShows("Recordings")
        tap("Help"); assertShows("What are you sharing from?")
        tap("Features"); assertShows("Second TV"); shot("phone-features")
    }

    @Test fun `asks for nothing that only a TV needs`() {
        val asked = app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().map { it.substringAfterLast('.') }
        assertTrue(asked.toString(), "INTERNET" in asked)
        for (p in listOf("REQUEST_INSTALL_PACKAGES", "SYSTEM_ALERT_WINDOW", "RECEIVE_BOOT_COMPLETED")) assertFalse(p, p in asked)
    }
}
