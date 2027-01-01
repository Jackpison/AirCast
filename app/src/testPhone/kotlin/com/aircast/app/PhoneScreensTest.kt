package com.aircast.app

import android.content.pm.PackageManager
import android.view.KeyEvent
import com.aircast.app.send.ShareTile
import com.aircast.app.send.Tv
import com.aircast.app.ui.MainActivity
import com.aircast.app.ui.ScanActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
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
        tap("Settings"); assertShows("Security"); shot("phone-settings")
        tap("Picture & sound"); assertShows("Hardware decoding"); shot("phone-picture")
        press(KeyEvent.KEYCODE_BACK); assertShows("Security")
        tap("Help"); assertShows("What are you sharing from?")
        press(KeyEvent.KEYCODE_BACK); assertShows("Security")
        tap("Features"); assertShows("Second TV"); shot("phone-features")
        press(KeyEvent.KEYCODE_BACK); press(KeyEvent.KEYCODE_BACK); assertShows("Share this phone")
    }

    @Test fun `starts an address with the numbers of this network`() {
        open()
        tap("Enter address")
        assertShows("192.168.1."); assertShows(":8080"); assertShows("Connect"); shot("phone-address")
    }

    @Test fun `says what is wrong when an address does not answer`() {
        open()
        fun page(v: Any) = com.aircast.app.ui.SharePage(activity as MainActivity).show("192.168.1.45", v as com.aircast.core.Finder.Place, true) { chosen = it }.also { settle() }
        page(com.aircast.core.Finder.Silent(true)); assertShows("Other devices on this Wi-Fi answer"); shot("phone-silent"); tap("OK")
        page(com.aircast.core.Finder.Silent(false)); assertShows("AP isolation"); tap("OK")
        page(com.aircast.core.Finder.Elsewhere(listOf(com.aircast.core.Finder.Receiver("a", "Den", "192.168.1.46", 8444)))); assertShows("new address"); shot("phone-elsewhere"); tap("Den")
        assertEquals("192.168.1.46", chosen?.host)
    }
    private var chosen: Tv? = null

    @Test fun `understands an address as the TV shows it`() {
        assertEquals("192.168.1.45" to null, Tv.typed("192.168.1.45")!!.let { it.host to it.port })
        assertEquals("192.168.1.45" to 8080, Tv.typed(" 192.168.1.45:8080")!!.let { it.host to it.port })
        assertEquals("192.168.1.45" to 8081, Tv.typed("http://192.168.1.45:8081/")!!.let { it.host to it.port })
        for (wrong in listOf("", "192.168.1.", "192.168.1.458080", "192.168.1.45:", "tv")) assertNull(wrong, Tv.typed(wrong))
    }

    @Test fun `offers the camera and the last TV`() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
        app.prefs.lastTv = "192.168.1.45"; app.prefs.lastTvName = "Bedroom"; app.prefs.lastTvId = "abc"
        open()
        assertShows("Scan the code on the TV"); assertShows("Bedroom"); assertShows("Connect again"); assertShows("Quick settings button"); shot("phone-share-last")
        tap("Scan the code on the TV")
        assertEquals(ScanActivity::class.java.name, shadowOf(activity).nextStartedActivityForResult.intent.component!!.className)
    }

    @Test fun `takes codes and links of devices at home only`() {
        for (good in listOf("http://192.168.1.45:8080/", "aircast://192.168.1.45:8080/", "http://10.0.0.7")) assertEquals(good, Tv.typed(good)!!.host, Tv.scanned(good)?.host)
        for (bad in listOf("http://8.8.8.8:8080/", "aircast://93.184.216.34/", "https://example.com/", "192.168.1.45", "ftp://192.168.1.45/", "aircast://", "WIFI:S:home;;")) assertNull(bad, Tv.scanned(bad))
    }

    @Test fun `the scanner hands back an address and nothing else`() {
        val scan = Robolectric.buildActivity(ScanActivity::class.java).setup().get()
        scan.onCode("https://example.com/menu"); settle()
        assertFalse(scan.isFinishing)
        scan.onCode("http://192.168.1.45:8080/"); settle()
        assertTrue(scan.isFinishing)
        assertEquals("http://192.168.1.45:8080/", shadowOf(scan).resultIntent.getStringExtra(ScanActivity.ADDRESS))
    }

    @Test fun `the quick settings button opens sharing`() {
        val tile = Robolectric.buildService(ShareTile::class.java).create().get()
        tile.onStartListening() // the click needs a real panel around it
        assertEquals(MainActivity.CONNECT, ShareTile.intent(app).action)
        activity = Robolectric.buildActivity(MainActivity::class.java, ShareTile.intent(app)).setup().get(); settle()
        assertShows("Share this phone")
    }

    @Test fun `makes a problem report without names`() {
        app.prefs.lastTv = "192.168.1.45"; app.prefs.lastTvName = "Grandma's TV"
        open(); tap("Settings"); tap("Help"); tap("Something is not working")
        assertShows("Problem report"); assertShows("Copy"); shot("phone-report")
        val r = ProblemReport.write()
        for (wanted in listOf("AirCast", "Wi-Fi, 5 GHz", "last search", "Messages")) assertTrue("$wanted in $r", wanted in r)
        for (private in listOf("Grandma", "Living room", "192.168.")) assertFalse("$private in $r", private in r)
    }

    @Test fun `asks for nothing that only a TV needs`() {
        val asked = app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().map { it.substringAfterLast('.') }
        assertTrue(asked.toString(), "INTERNET" in asked)
        for (p in listOf("SYSTEM_ALERT_WINDOW", "RECEIVE_BOOT_COMPLETED")) assertFalse(p, p in asked)
    }
}
