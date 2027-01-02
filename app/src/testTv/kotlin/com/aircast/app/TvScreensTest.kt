package com.aircast.app

import android.graphics.Bitmap
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.aircast.app.media.Hub
import com.aircast.app.ui.MainActivity
import com.aircast.core.AccessMode
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class TvScreensTest : Screens(true) {
    @Test fun `shows a code to scan, and where to read a problem report`() {
        receiving(); open()
        tap("Help"); tap("Android phone")
        assertTrue(described().toString(), "QR code for http://192.168.1.20:8080" in described()); shot("tv-help-android")
        press(KeyEvent.KEYCODE_BACK)
        tap("Something is not working"); assertShows("Problem report"); assertShows("Connected by Wi-Fi, 5 GHz"); assertShows("Fast enough for video"); shot("tv-help-trouble")
        val key = texts().first { "/r/" in it }.substringAfter("/r/")
        assertTrue("QR code for http://192.168.1.20:8080/r/$key" in described()); assertTrue(SharedFiles.opensReport(key.uppercase()))
        (activity as MainActivity).refresh(); settle(); assertShows(key) // still the same code after the page was drawn again
        assertFalse("it opens no files", SharedFiles.check(key))
        press(KeyEvent.KEYCODE_BACK); assertFalse("the code ends with the page", SharedFiles.opensReport(key))
    }

    @Test fun `a TV keeps its Wi-Fi awake, also after a screen has ended`() {
        val service = Robolectric.buildService(ReceiverService::class.java).create()
        fun held() = ReflectionHelpers.getField<android.net.wifi.WifiManager.WifiLock>(service.get(), "wifi").isHeld
        try {
            assertTrue(held())
            val s = Hub.open("Sam's phone", "Browser", {}, {})!!; settle(); s.end(); settle()
            assertTrue(Hub.isIdle); assertTrue(held())
        } finally { service.destroy() }
    }

    @Test fun `one button makes the TV visible again`() {
        receiving(); open(); tap("Help"); tap("Something is not working")
        val shown = org.robolectric.Shadows.shadowOf(app); while (shown.nextStartedService != null) Unit
        tap("Make this TV visible again")
        assertEquals("restart", shown.nextStartedService?.action)
        assertNotNull("the remote still has a place", activity.window.decorView.findFocus())
    }

    @Test fun `a cropped picture is explained, but not for ever`() {
        fun note(w: Int, h: Int): Boolean {
            val s = Hub.open("Sam's phone", "Browser", {}, {})!!.also { it.videoFormat(com.aircast.core.Cast.VideoFormat("h264", w, h)) }
            val player = Robolectric.buildActivity(com.aircast.app.ui.PlayerActivity::class.java).setup(); activity = player.get(); settle()
            return texts().any { "edges are cut off" in it }.also { if (it) shot("tv-cropped"); s.end(); settle(); player.pause().stop() }
        }
        assertFalse("everything is visible", note(2340, 1080))
        app.prefs.fill = true
        assertFalse("it fits by itself", note(1920, 1080))
        repeat(3) { assertTrue("${it + 1}", note(2340, 1080)) }
        assertFalse("the fourth time it is known", note(2340, 1080))
    }

    @Test fun `guessing the code of a report ends it`() {
        val key = ReportLink.open()
        repeat(50) { assertFalse(ReportLink.check("wrong")) }
        assertFalse(ReportLink.check(key))
    }

    private fun installed(first: Long, last: Long) = org.robolectric.Shadows.shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).let { it.firstInstallTime = first; it.lastUpdateTime = last }

    @Test fun `after an update it tells what is new, once`() {
        val now = System.currentTimeMillis(); val hour = 3_600_000L
        installed(now - 900 * hour, now - hour); receiving(); open()
        val line = "New in AirCast ${BuildConfig.VERSION_NAME}"
        assertShows(line); shot("tv-news-line"); tap(line)
        com.aircast.core.Release.highlights(BuildConfig.CHANGES).also { assertTrue(it.isNotEmpty()) }.take(6).forEach(::assertShows); assertShows("New in ${BuildConfig.VERSION_NAME}"); shot("tv-news")
        tap("OK"); assertFalse(line in texts()); assertNotNull("the remote still has a place", activity.window.decorView.findFocus())
        app.prefs.newsSeen = ""; open(); tap(line); tap("All changes"); assertShows("What's new in"); assertTrue(News.waiting().isEmpty())
    }

    @Test fun `an update waits for its answer without getting stuck`() {
        val r = com.aircast.core.Release("9.9.9", "https://example.invalid", 1, null, "")
        fun field(name: String, v: Any?) = ReflectionHelpers.setField(Updater, name, v)
        fun answer(status: Int, session: Int, question: android.content.Intent? = null) { Updater.Result().onReceive(app, android.content.Intent()
            .putExtra("android.content.pm.extra.STATUS", status).putExtra("android.content.pm.extra.SESSION_ID", session).putExtra(android.content.Intent.EXTRA_INTENT, question)); settle() }
        val shown = org.robolectric.Shadows.shadowOf(app)
        try {
            receiving(); open()
            field("state", Updater.Installing); field("offered", r); field("session", 7); while (shown.nextStartedActivity != null) Unit
            ReflectionHelpers.setField(app, "visible", null) // the question comes while another app is on the screen
            answer(-1, 7, android.content.Intent("ASK"))
            assertNull("Android would not open it now", shown.nextStartedActivity)
            ReflectionHelpers.setField(app, "visible", activity); Updater.ask()
            assertEquals("it opens when AirCast is back", "ASK", shown.nextStartedActivity?.action)
            Updater.ask(); assertNull("once", shown.nextStartedActivity)
            (activity as MainActivity).refresh(); settle(); assertShows("This can take a minute or two"); shot("tv-update-waits")
            answer(3, 6); assertEquals("an earlier installation has no say", Updater.Installing, Updater.state)
            val clock = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            clock.idleFor(java.time.Duration.ofSeconds(120)); assertEquals("slow is not stuck", Updater.Installing, Updater.state)
            clock.idleFor(java.time.Duration.ofSeconds(70)); settle(); assertEquals(r, (Updater.state as Updater.Failed).release)
            field("state", Updater.Installing); answer(3, 7); assertEquals(Updater.Available(r), Updater.state)
        } finally { field("state", Updater.Idle); field("offered", null); field("session", 0) }
    }

    @Test fun `a first install and an old update tell nothing`() {
        val now = System.currentTimeMillis(); val day = 24 * 3_600_000L
        for ((first, last) in listOf(now to now, now - 90 * day to now - 8 * day)) {
            app.prefs.newsSeen = ""; installed(first, last); assertEquals(emptyList<String>(), News.waiting()); assertEquals(BuildConfig.VERSION_NAME, app.prefs.newsSeen)
        }
    }

    private fun described(v: android.view.View = activity.window.decorView): List<String> =
        listOfNotNull(v.contentDescription?.toString()) + ((v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { described(g.getChildAt(it)) } } ?: emptyList())

    @Test fun `a press that was meant for something else answers no question`() {
        receiving(); open()
        val answer = java.util.concurrent.FutureTask { app.access.ask("0123456789abcdef", "Mallory", "AirPlay", 20_000) }
        Thread(answer).start()
        repeat(200) { settle(); if (texts().none { "Mallory" in it }) Thread.sleep(10) }
        assertShows("Mallory wants to connect")
        press(KeyEvent.KEYCODE_BACK)
        assertShows("Mallory wants to connect")
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(1))
        press(KeyEvent.KEYCODE_BACK)
        assertFalse(answer.get(5, java.util.concurrent.TimeUnit.SECONDS)); settle()
        assertTrue(texts().none { "Mallory" in it })
    }

    @Test fun home() {
        val was = listOf(Triple("Priya's iPhone", "Screen mirroring, AirPlay", 0), Triple("Pixel 9", "Screen mirroring, Android", 2), Triple("Laptop", "Screen mirroring, Browser", 26))
        app.getSharedPreferences("history", android.content.Context.MODE_PRIVATE).edit().putString("entries", org.json.JSONArray(was.map { (name, what, hours) ->
            org.json.JSONObject(mapOf("n" to name, "w" to what, "t" to System.currentTimeMillis() - hours * 3_600_000L)) }).toString()).commit()
        receiving(); open()
        for (t in listOf("Living room", "Ready", "192.168.1.20:8080", "Wi-Fi · 5 GHz", "433 Mbps", "Priya's iPhone")) assertShows(t)
        assertNotNull("the remote has a starting point", activity.window.decorView.findFocus())
        shot("tv-home")
    }

    @Test fun `it opens with the logo, and then shows the home page`() {
        ReflectionHelpers.setStaticField(MainActivity::class.java, "opened", false)
        app.prefs.intro = true
        receiving(); open()
        assertShows("Pick this name")
        assertNotNull("the remote works afterwards", activity.window.decorView.findFocus()); press(KeyEvent.KEYCODE_DPAD_DOWN)
        var done = 0
        val intro = com.aircast.app.ui.Intro((activity as MainActivity).ui) { done++ }
        activity.setContentView(intro); settle()
        for (ms in listOf(150, 420, 900, 1100)) { intro.at(ms.toFloat()); shot("tv-intro-$ms") }
        intro.play(); intro.skip(); settle()
        assertEquals(1, done)
    }

    @Test fun `a long name stays on one line`() {
        app.prefs.name = "Fire TV in the bedroom"; receiving(); open()
        fun name(v: View): TextView? = if (v is TextView && v.text.toString() == app.prefs.name) v else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { name(g.getChildAt(it)) } }
        assertEquals(1, name(activity.window.decorView)!!.lineCount)
        shot("tv-long-name")
    }

    @Test fun `every section opens and Back returns home`() {
        receiving(); open()
        for ((section, expected) in listOf("Features" to "Second TV", "Media" to "Videos", "Recordings" to "Nothing recorded yet", "Settings" to "Security", "Help" to "What are you sharing from?")) {
            tap(section); assertShows(expected)
            assertEquals("one open page in the menu", listOf(section), marked(activity.window.decorView))
            assertNotNull(activity.window.decorView.findFocus())
            shot("tv-${section.lowercase()}")
            press(KeyEvent.KEYCODE_BACK)
            assertShows("Pick this name")
        }
    }

    @Test fun `features switch in place and lead to their pages`() {
        receiving(); open(); tap("Features")
        tap("Fill the screen"); assertTrue(app.prefs.fill)
        tap("Game mode"); assertEquals(40, app.prefs.delayMs); tap("Game mode"); assertEquals(100, app.prefs.delayMs)
        tap("Screens at once"); tap("2"); assertEquals(2, app.prefs.maxScreens)
        tap("Second TV"); assertShows("Open AirCast on the other TV first"); tap("OK")
        tap("Updates"); assertShows("Check now"); press(KeyEvent.KEYCODE_BACK)
        tap("Features"); tap("Subtitles"); assertShows("To add subtitle files"); press(KeyEvent.KEYCODE_BACK); assertShows("Pick this name")
    }

    /** The lines of the menu that are marked as open. */
    private fun marked(v: View): List<String> = if (v.isSelected && v.isFocusable) listOf(v.contentDescription.toString()) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { marked(g.getChildAt(it)) } }.orEmpty()

    @Test fun `the menu leads to every page and back`() {
        repeat(2) { com.aircast.app.media.Recordings.folder.resolve("$it.mp4").writeText("x") }
        ReflectionHelpers.setField(Updater, "state", Updater.Available(com.aircast.core.Release("9.9.9", "https://github.com/x", 1, null, "Faster start.")))
        try {
            receiving(); open()
            fun menu(v: View = activity.window.decorView): com.aircast.app.ui.SideMenu? = v as? com.aircast.app.ui.SideMenu ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { menu(g.getChildAt(it)) } }
            val menu = menu()!!
            fun inMenu() = menu.hasFocus()
            assertFalse("starts on the page", inMenu()); shot("menu-closed")
            val start = activity.window.decorView.findFocus()
            press(KeyEvent.KEYCODE_DPAD_LEFT); assertTrue("from ${start?.contentDescription ?: start} to ${activity.window.decorView.findFocus()}", inMenu()); assertEquals("Home", focused()); shot("menu-open")
            for (t in listOf("Ready to receive", "2 recordings", "9.9.9 available", "Connect a device")) assertTrue(t, t in texts(menu))
            press(KeyEvent.KEYCODE_DPAD_LEFT); press(KeyEvent.KEYCODE_DPAD_UP); assertEquals("Home", focused())
            press(KeyEvent.KEYCODE_DPAD_RIGHT); assertSame("back to where it was", start, activity.window.decorView.findFocus()); assertFalse(inMenu())
            press(KeyEvent.KEYCODE_DPAD_LEFT); repeat(5) { press(KeyEvent.KEYCODE_DPAD_DOWN) }; assertEquals("Updates", focused()); shot("menu-updates")
            activity.window.decorView.findFocus().performClick(); settle()
            assertFalse("a choice leads to its page", inMenu()); assertShows("Faster start."); shot("menu-page")
            repeat(9) { press(KeyEvent.KEYCODE_DPAD_UP); press(KeyEvent.KEYCODE_DPAD_DOWN); press(KeyEvent.KEYCODE_DPAD_RIGHT); assertFalse(inMenu()) }
            press(KeyEvent.KEYCODE_BACK); assertShows("Pick this name"); assertFalse(inMenu())
            for (page in listOf("Features", "Media", "Recordings", "Settings", "Help")) {
                menu.enter(); settle(); while (focused() != page) press(KeyEvent.KEYCODE_DPAD_DOWN)
                activity.window.decorView.findFocus().performClick(); settle(); assertFalse(page, inMenu())
                repeat(6) { if (!inMenu()) press(KeyEvent.KEYCODE_DPAD_LEFT) }; assertTrue("$page leads back to the menu", inMenu()); assertEquals(page, focused())
                press(KeyEvent.KEYCODE_BACK)
            }
        } finally { ReflectionHelpers.setField(Updater, "state", Updater.Idle); com.aircast.app.media.Recordings.list().forEach { it.delete() } }
    }

    @Test fun `help has a guide for each device`() {
        receiving(); open(); tap("Help")
        for (g in listOf("iPhone or iPad", "Mac", "Android phone", "Other computer", "Opening by itself on Fire TV", "Something is not working")) {
            tap(g); assertShows("1"); shot("tv-help-${g.take(6).trim()}")
            press(KeyEvent.KEYCODE_BACK); assertShows("What are you sharing from?")
        }
    }

    @Test fun `settings switch and keep the remote's place`() {
        receiving(); open(); tap("Settings"); tap("Connections")
        press(KeyEvent.KEYCODE_DPAD_DOWN); press(KeyEvent.KEYCODE_DPAD_DOWN)
        val row = focused()
        assertTrue(row, row.startsWith("DLNA") && row.endsWith("On"))
        activity.window.decorView.findFocus().performClick(); settle()
        assertFalse(app.prefs.dlna)
        assertEquals("the remote stays on the same row", row.removeSuffix("On") + "Off", focused())
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue("left leads back to the group", texts(activity.window.decorView.findFocus()).contains("Connections"))
        assertShows("DLNA")
    }

    @Test fun `every settings group opens`() {
        receiving(); open(); tap("Settings")
        for ((group, row) in listOf("General" to "Start with the TV", "Connections" to "Proxy", "Security" to "Allowed devices", "Picture & sound" to "Hardware decoding", "Recording" to "Recording quality",
            "Updates" to "What's new in")) { tap(group); assertShows(row); shot("tv-settings-${group.take(7).trim()}") }
    }

    @Test fun `a sheet keeps the remote to itself`() {
        receiving(); open(); tap("Settings"); tap("Picture & sound")
        activity.window.decorView.findFocus().performClick(); settle(); Thread.sleep(250); settle()
        assertShows("The best this TV and network can do")
        assertTrue("starts on the current choice", texts(activity.window.decorView.findFocus()).contains("Automatic"))
        shot("tv-sheet")
        repeat(12) { press(KeyEvent.KEYCODE_DPAD_LEFT); press(KeyEvent.KEYCODE_DPAD_UP) }
        assertTrue(texts(activity.window.decorView.findFocus()).contains("Automatic"))
        press(KeyEvent.KEYCODE_BACK)
        assertFalse(texts().any { "The best this TV" in it })
        assertTrue(focused().contains("Resolution"))
        activity.window.decorView.findFocus().performClick(); settle(); tap("4K")
        assertEquals(2160, app.prefs.resolution)
        tap("Frame rate"); tap("30 fps"); assertEquals(30, app.prefs.fps); assertShows("30 fps"); shot("tv-settings-picture")
    }

    @Test fun `an update is offered on the home screen`() {
        receiving(); open()
        ReflectionHelpers.setField(Updater, "state", Updater.Available(com.aircast.core.Release("9.9.9", "https://github.com/x", 1, null, "Faster start.")))
        Updater.onChanged!!(); settle()
        assertShows("Update available: AirCast 9.9.9"); assertShows("Update available"); shot("tv-update")
        tap("Settings"); tap("Updates"); assertShows("Faster start."); shot("tv-about")
        tap("Home")
        ReflectionHelpers.setField(Updater, "state", Updater.Failed("The download failed.", com.aircast.core.Release("9.9.9", "https://github.com/x", 1, null, "")))
        Updater.onChanged!!(); settle()
        assertShows("AirCast 9.9.9 was not installed"); assertShows("The download failed.")
        ReflectionHelpers.setField(Updater, "state", Updater.Idle)
    }

    @Test fun `says why a question was not seen, and how to change that`() {
        app.prefs.unseen = false
        // Another app is in front, and this one may not open over it.
        val waiting = Thread { app.access.ask("test-device-0002", "Sam's phone", "AirPlay", 2000) }.apply { start() }
        Thread.sleep(300); settle()
        assertEquals("Sam's phone wants to connect. Open AirCast.", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        waiting.join(4000); settle()
        receiving(); open()
        assertShows("AirCast could not open by itself"); shot("tv-unseen")
        ReflectionHelpers.setStaticField(android.os.Build::class.java, "MANUFACTURER", "Amazon")
        tap("AirCast could not open by itself")
        assertShows("appops set ${app.packageName} SYSTEM_ALERT_WINDOW allow"); shot("tv-help-firetv")
        press(KeyEvent.KEYCODE_BACK); tap("Home")
        assertFalse("said once is enough", texts().any { "could not open by itself" in it })
    }

    @Test fun `its own name says that it is AirCast, and which one`() {
        fun number(id: String): String {
            android.provider.Settings.Secure.putString(app.contentResolver, android.provider.Settings.Secure.ANDROID_ID, id)
            app.prefs.name = ""
            return app.prefs.name
        }
        val one = number("1f2e3d4c5b6a7988")
        assertTrue(one, Regex("AirCast-[1-9][0-9]{3}").matches(one))
        assertEquals(one, app.prefs.announcedName("AirPlay"))
        assertNotEquals("another TV", one, number("99aabbccddeeff00"))
        assertEquals("the same TV, installed again", one, number("1f2e3d4c5b6a7988"))
        app.prefs.name = "Kitchen"
        assertEquals("a chosen name stays as it is", "Kitchen", app.prefs.name)
    }

    @Test fun `opening AirCast shows a screen that could not open by itself`() {
        receiving()
        val s = Hub.open("Sam's phone", "AirPlay", null) {}!!
        settle()
        val started = org.robolectric.Shadows.shadowOf(app)
        s.view = null // the player of another test may have taken it
        generateSequence { started.nextStartedActivity }.count() // the first attempt, which Android would have refused
        open()
        val now = (generateSequence { started.nextStartedActivity } + generateSequence { org.robolectric.Shadows.shadowOf(activity).nextStartedActivity }).map { it.component?.className }.toList()
        s.end(); settle()
        assertTrue("$now", com.aircast.app.ui.PlayerActivity::class.java.name in now)
        assertTrue(Hub.mirrors.isEmpty())
    }

    private fun focused() = activity.window.decorView.findFocus().let { it.contentDescription?.toString() ?: texts(it).joinToString() }

    @Test fun `music shows its cover and progress`() {
        val cover = java.io.ByteArrayOutputStream().also { o -> Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF2F6F8F.toInt()) }.compress(Bitmap.CompressFormat.JPEG, 80, o) }.toByteArray()
        val view = com.aircast.app.ui.MusicView(com.aircast.app.ui.Ui(Robolectric.buildActivity(MainActivity::class.java).setup().get().also { activity = it }))
        activity.setContentView(view)
        val n = Hub.NowPlaying("Phone").apply { track = com.aircast.core.TrackInfo("A Song", "An Artist", "An Album"); this.cover = cover; durationMs = 200_000; positionMs = 50_000; positionAt = System.nanoTime() / 1_000_000 }
        view.show(n); settle()
        assertShows("An Artist · An Album"); assertShows("/ 3:20"); shot("tv-music")
    }

    @Test fun `asks before a new device connects`() {
        receiving(); open()
        var answer: Boolean? = null
        val waiting = Thread { answer = app.access.ask("test-device-0001", "Sam's phone", "AirPlay", 10_000) }.apply { start() }
        Thread.sleep(300); settle()
        assertShows("Sam's phone wants to connect")
        shot("tv-ask")
        tap("Allow")
        waiting.join(3000); settle()
        assertEquals(true, answer)
        assertFalse(texts().any { "wants to connect" in it })
        assertTrue(app.access.isKnown("test-device-0001"))
    }

    @Test fun `player shows two screens and its controls`() {
        fun send(name: String) = Hub.open(name, "Browser", {}, {})!!.also { it.videoFormat(com.aircast.core.Cast.VideoFormat("h264", 1280, 720)) }
        val first = send("Laptop"); val second = send("Sam's phone")
        settle()
        activity = Robolectric.buildActivity(com.aircast.app.ui.PlayerActivity::class.java).setup().get()
        Thread.sleep(200); settle()
        assertTrue("only the newest screen has sound", first.muted && !second.muted)
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertShows("Switch to Laptop"); assertShows("Sam's phone\n")
        shot("tv-player")
        activity.window.decorView.findFocus().performClick(); settle()
        assertTrue("sound follows the choice", !first.muted && second.muted)
        press(KeyEvent.KEYCODE_BACK) // closes the controls
        assertFalse(activity.isFinishing)
        press(KeyEvent.KEYCODE_BACK); assertShows("Press Back again")
        press(KeyEvent.KEYCODE_BACK); settle()
        assertTrue(first.ended && second.ended && Hub.mirrors.isEmpty() && activity.isFinishing)
    }

    @Test fun `settings can go back to how they were, but security stays`() {
        receiving(); val p = app.prefs; val name = p.name
        p.fps = 30; p.fill = true; p.hevc = false; p.delayMs = 250; p.accessMode = AccessMode.PIN
        open(); tap("Settings"); tap("Reset settings"); shot("tv-reset"); tap("Keep my settings"); assertEquals(30, p.fps)
        tap("Reset settings"); tap("Reset")
        assertEquals(listOf(60, false, true, 100, AccessMode.PIN, name), listOf(p.fps, p.fill, p.hevc, p.delayMs, p.accessMode, p.name))
    }

    @Test fun `game mode brings back the delay from before`() {
        receiving(); app.prefs.delayMs = 250
        open(); tap("Settings"); tap("Picture & sound")
        tap("Game mode"); assertEquals(40, app.prefs.delayMs); tap("Game mode"); assertEquals(250, app.prefs.delayMs)
    }

    @Test fun `shows a PIN`() { receiving(); open(); Prompts.pin("4821"); settle(); assertShows("4821"); shot("tv-pin"); Prompts.pin(null) }
}
