package com.aircast.app

import android.view.KeyEvent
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
        tap("Media"); assertShows("Recordings"); shot("phone-media")
        tap("Settings"); assertShows("Who can connect"); shot("phone-settings")
        tap("Picture"); assertShows("Hardware decoding"); shot("phone-picture")
        press(KeyEvent.KEYCODE_BACK); assertShows("Who can connect")
        tap("Help"); assertShows("What are you sharing from?")
        press(KeyEvent.KEYCODE_BACK); assertShows("Who can connect")
        tap("Features"); assertShows("Second TV"); shot("phone-features")
        press(KeyEvent.KEYCODE_BACK); press(KeyEvent.KEYCODE_BACK); assertShows("Share this phone")
    }

    @Test fun `starts an address with the numbers of this network`() {
        open()
        tap("Enter address")
        assertShows("192.168.1."); assertShows("Connect"); shot("phone-address")
    }

    @Test fun `asks for nothing that only a TV needs`() {
        val asked = app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().map { it.substringAfterLast('.') }
        assertTrue(asked.toString(), "INTERNET" in asked)
        for (p in listOf("REQUEST_INSTALL_PACKAGES", "SYSTEM_ALERT_WINDOW", "RECEIVE_BOOT_COMPLETED")) assertFalse(p, p in asked)
    }
}
