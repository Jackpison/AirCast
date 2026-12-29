package com.aircast.desktop

import com.aircast.core.AccessControl
import com.aircast.core.AccessMode
import com.aircast.core.MediaKind
import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.LinearGradientPaint
import java.awt.RadialGradientPaint
import java.awt.RenderingHints
import java.awt.geom.Area
import java.awt.geom.Path2D
import java.awt.geom.Point2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.math.max
import kotlin.math.min

/** What the window can ask for. */
interface Actions {
    fun toggleFullScreen()
    fun openLink(url: String)
    fun restartReceivers()
}

/**
 * Draws everything except live pictures: the menu, pages, questions and player controls. The window shows the result
 * on top of them. Sizes are in points of a 1060 × 610 page, which grows with the window as on a TV.
 */
class Interface(private val settings: Settings, private val receiver: Receiver, private val actions: Actions) {
    enum class Page(val title: String) { HOME("Home"), HELP("How to share"), SETTINGS("Settings") }

    private class Spot(val area: Rectangle2D.Float, val action: () -> Unit)

    var page = Page.HOME
        set(v) { field = v; focus = -1; editing = null; changed = true }
    @Volatile var request: AccessControl.Request? = null
        set(v) { field = v; focus = -1; changed = true }
    @Volatile var pin: String? = null
        set(v) { field = v; changed = true }
    @Volatile var update: String? = null
        set(v) { field = v; changed = true }
    @Volatile var changed = true
    var fullScreen = false

    private var spots = ArrayList<Spot>()
    private var focus = -1
    private var pointerX = -1f
    private var pointerY = -1f
    private var editing: StringBuilder? = null
    private var notice: String? = null
    private var noticeUntil = 0L
    private var controlsUntil = 0L
    private var scale = 1f

    /** Where the moving picture of the home page goes, in points, or null on other pages. */
    var banner: Rectangle2D.Float? = null; private set
    val points get() = scale

    val showing get() = receiver.screens.isNotEmpty() || receiver.media.isActive || receiver.music != null
    private val controls get() = System.currentTimeMillis() < controlsUntil

    fun say(text: String) { notice = text; noticeUntil = System.currentTimeMillis() + 4500; changed = true }

    /** Things that pass by themselves. */
    fun tick() {
        val now = System.currentTimeMillis()
        if (notice != null && now > noticeUntil) { notice = null; changed = true }
        if (controlsUntil != 0L && now > controlsUntil) { controlsUntil = 0; focus = -1; changed = true }
    }

    // --- Mouse and keys ---

    fun pointer(x: Float, y: Float) {
        val before = spotAt(pointerX, pointerY)
        pointerX = x / scale; pointerY = y / scale
        if (showing) { if (!controls) changed = true; controlsUntil = System.currentTimeMillis() + 3000 }
        val after = spotAt(pointerX, pointerY)
        if (after != before) { focus = after; changed = true }
    }

    private fun spotAt(x: Float, y: Float) = spots.indexOfLast { it.area.contains(x.toDouble(), y.toDouble()) }

    /** False when nothing was there. */
    fun click(): Boolean { val s = spots.getOrNull(spotAt(pointerX, pointerY)) ?: return false; s.action(); changed = true; return true }

    fun move(step: Int) {
        if (showing) controlsUntil = System.currentTimeMillis() + 5000
        if (spots.isNotEmpty()) focus = Math.floorMod(if (focus < 0 && step < 0) -1 else focus + step, spots.size)
        changed = true
    }

    fun press() {
        editing?.let { settings.name = it.toString(); editing = null; actions.restartReceivers(); changed = true; return }
        spots.getOrNull(focus)?.action?.invoke()
        changed = true
    }

    /** Steps back. False when there is nothing left to leave. */
    fun back(): Boolean {
        changed = true
        val r = request
        when {
            r != null -> r.answer(false)
            editing != null -> editing = null
            showing -> receiver.endAll()
            page != Page.HOME -> page = Page.HOME
            else -> return false
        }
        return true
    }

    fun type(c: Int) { editing?.let { if (it.length < 40 && !Character.isISOControl(c)) it.appendCodePoint(c); changed = true } }
    fun erase() { editing?.let { if (it.isNotEmpty()) it.setLength(it.offsetByCodePoints(it.length, -1)); changed = true } }
    val isEditing get() = editing != null

    // --- Drawing ---

    fun paint(target: BufferedImage) {
        changed = false
        scale = min(target.width / 1060f, target.height / 610f).coerceAtLeast(0.55f)
        val g = target.createGraphics()
        g.composite = AlphaComposite.Clear; g.fillRect(0, 0, target.width, target.height); g.composite = AlphaComposite.SrcOver
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        g.scale(scale.toDouble(), scale.toDouble())
        val p = Painter(g, target.width / scale, target.height / scale)
        spots = ArrayList()
        banner = null
        if (showing) p.player() else p.window()
        notice?.let { p.notice(it) }
        pin?.let { p.pin(it) }
        request?.let { spots.clear(); p.question(it) }
        if (focus >= spots.size) focus = -1
        g.dispose()
    }

    private inner class Painter(val g: Graphics2D, val w: Float, val h: Float) {
        fun box(x: Float, y: Float, w: Float, h: Float, r: Float) = RoundRectangle2D.Float(x, y, w, h, r * 2, r * 2)
        fun fill(s: java.awt.Shape, c: Color) { g.paint = c; g.fill(s) }

        fun surface(x: Float, y: Float, w: Float, h: Float, r: Float = 18f) {
            val s = box(x, y, w, h, r)
            g.paint = LinearGradientPaint(x, y, x + w, y + h, floatArrayOf(0f, 1f), arrayOf(Color(0x272727), Color(0x1D1D1D))); g.fill(s)
            g.paint = Color(233, 200, 114, 41); g.stroke = BasicStroke(0.8f); g.draw(s)
        }

        /** Marks an area as a choice, and paints it in gold while it has the focus. */
        fun choice(x: Float, y: Float, w: Float, h: Float, r: Float, plain: (() -> Unit)?, action: () -> Unit): Boolean {
            val on = focus == spots.size
            spots += Spot(Rectangle2D.Float(x, y, w, h), action)
            if (on) { g.paint = LinearGradientPaint(x, y, x, y + h, floatArrayOf(0f, 1f), arrayOf(Color(0xFFF1C9), Color(0xE0B248))); g.fill(box(x, y, w, h, r)) } else plain?.invoke()
            return on
        }

        fun text(s: String, x: Float, y: Float, size: Float, c: Color = CREAM, bold: Boolean = false, face: Font = BODY, width: Float = Float.MAX_VALUE): Float {
            g.font = face.deriveFont(if (bold) Font.BOLD else Font.PLAIN, size)
            g.paint = c
            val m = g.fontMetrics
            var t = s
            if (m.stringWidth(t) > width) { while (t.isNotEmpty() && m.stringWidth("$t…") > width) t = t.dropLast(1); t = "$t…" }
            g.drawString(t, x, y)
            return m.getStringBounds(t, g).width.toFloat()
        }

        /** Several lines. Returns where the next one would start. */
        fun lines(s: String, x: Float, y: Float, width: Float, size: Float, c: Color = MUTED): Float {
            g.font = BODY.deriveFont(size)
            val m = g.fontMetrics
            var at = y
            for (paragraph in s.split('\n')) {
                var line = ""
                for (word in paragraph.split(' ')) {
                    val longer = if (line.isEmpty()) word else "$line $word"
                    if (m.stringWidth(longer) > width && line.isNotEmpty()) { text(line, x, at, size, c); at += size * 1.4f; line = word } else line = longer
                }
                text(line, x, at, size, c); at += size * 1.4f
            }
            return at
        }

        fun middle(s: String, y: Float, size: Float, c: Color = CREAM, bold: Boolean = false, face: Font = BODY, centre: Float = w / 2) {
            g.font = face.deriveFont(if (bold) Font.BOLD else Font.PLAIN, size)
            text(s, centre - g.fontMetrics.stringWidth(s) / 2f, y, size, c, bold, face)
        }

        fun button(label: String, x: Float, y: Float, main: Boolean, action: () -> Unit): Float {
            g.font = BODY.deriveFont(Font.BOLD, 16f)
            val width = g.fontMetrics.stringWidth(label) + 44f
            val on = choice(x, y, width, 42f, 21f, {
                fill(box(x, y, width, 42f, 21f), if (main) Color(226, 182, 76, 51) else HIGH)
                if (main) { g.paint = GOLD; g.stroke = BasicStroke(1.4f); g.draw(box(x, y, width, 42f, 21f)) }
            }, action)
            text(label, x + 22, y + 27, 16f, if (on) INK else if (main) GOLD else CREAM, bold = true)
            return width
        }

        // --- Window ---

        fun window() {
            val room = Area(Rectangle2D.Float(0f, 0f, w, h))
            if (page == Page.HOME) {
                val b = Rectangle2D.Float(248f, 34f, w - 288, 200f)
                banner = b
                room.subtract(Area(box(b.x, b.y, b.width, b.height, 26f)))
            }
            fill(room, GROUND)
            g.paint = RadialGradientPaint(Point2D.Float(w, 0f), max(w, h) * 0.75f, floatArrayOf(0f, 0.45f, 1f), arrayOf(Color(217, 169, 58, 44), Color(184, 134, 43, 14), Color(0, 0, 0, 0))); g.fill(room)
            menu()
            when (page) { Page.HOME -> home(); Page.HELP -> help(); Page.SETTINGS -> settings() }
        }

        private fun menu() {
            fill(Rectangle2D.Float(0f, 0f, 208f, h), Color(255, 255, 255, 14))
            mark(28f, 32f, 34f)
            text("AirCast", 74f, 57f, 22f, face = HEADING)
            Page.entries.forEachIndexed { i, p ->
                val y = 92f + i * 50
                val here = page == p
                val on = choice(16f, y, 176f, 44f, 14f, { if (here) fill(box(16f, y, 176f, 44f, 14f), Color(226, 182, 76, 46)) }) { page = p }
                icon(p.name, 30f, y + 11, 22f, if (on) INK else if (here) GOLD else MUTED)
                text(p.title, 68f, y + 28, 16f, if (on) INK else if (here) GOLD else MUTED, bold = true)
            }
            val ready = receiver.webAddress != null
            text(if (ready) "Ready" else "No network", 30f, h - 46, 13f, if (ready) GOOD else MUTED, bold = true)
            text(settings.name, 30f, h - 27, 13f, MUTED, width = 160f)
        }

        fun mark(x: Float, y: Float, size: Float) {
            val s = size / 93.5f
            val old = g.transform
            g.translate(x.toDouble() - 4 * s, y.toDouble() - 10 * s); g.scale(s.toDouble(), s.toDouble())
            val screen = Area(box(22f, 16f, 74f, 56f, 9f))
            fun play(grow: Float) = Path2D.Float().apply { moveTo(5.5f - grow, 20.3f - grow * 1.6f); lineTo(59.6f + grow * 2.2f, 44f); lineTo(5.5f - grow, 67.7f + grow * 1.6f); closePath() }
            screen.subtract(Area(play(4f)))
            fill(screen, CREAM); fill(box(39f, 81f, 40f, 8f, 4f), CREAM)
            g.clip(box(5.5f, 21f, 52f, 46f, 5f))
            g.paint = LinearGradientPaint(5f, 20f, 57f, 68f, floatArrayOf(0f, .5f, 1f), arrayOf(Color(0xFFF0C2), GOLD, Color(0xA87A1C))); g.fill(play(0f))
            g.clip = null
            g.transform = old
        }

        private fun icon(name: String, x: Float, y: Float, s: Float, c: Color) {
            g.paint = c; g.stroke = BasicStroke(s * 0.085f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            fun line(vararg v: Float) = Path2D.Float().apply { moveTo(x + v[0] * s, y + v[1] * s); for (i in 2 until v.size step 2) lineTo(x + v[i] * s, y + v[i + 1] * s) }.let(g::draw)
            fun rect(a: Float, b: Float, w: Float, h: Float, r: Float) = g.draw(box(x + a * s, y + b * s, w * s, h * s, r * s))
            when (name) {
                "HOME" -> { line(.08f, .5f, .5f, .1f, .92f, .5f); line(.2f, .42f, .2f, .9f, .8f, .9f, .8f, .42f) }
                "HELP" -> { rect(.05f, .14f, .9f, .6f, .1f); line(.32f, .92f, .68f, .92f); line(.42f, .3f, .62f, .44f, .42f, .58f, .42f, .3f) }
                "SETTINGS" -> { for ((i, k) in listOf(.66f, .3f, .56f).withIndex()) { val v = .2f + i * .3f; line(.06f, v, .94f, v); fill(box(x + (k - .1f) * s, y + (v - .1f) * s, .2f * s, .2f * s, .1f * s), c) } }
                "phone" -> { rect(.24f, .02f, .52f, .96f, .1f); line(.42f, .12f, .58f, .12f) }
                "laptop" -> { rect(.12f, .16f, .76f, .5f, .06f); line(.02f, .84f, .98f, .84f) }
                "sound" -> { line(.08f, .38f, .28f, .38f, .52f, .16f, .52f, .84f, .28f, .62f, .08f, .62f, .08f, .38f); line(.68f, .36f, .74f, .5f, .68f, .64f); line(.82f, .24f, .92f, .5f, .82f, .76f) }
                "mute" -> { line(.08f, .38f, .28f, .38f, .52f, .16f, .52f, .84f, .28f, .62f, .08f, .62f, .08f, .38f); line(.68f, .38f, .92f, .62f); line(.92f, .38f, .68f, .62f) }
                "fill" -> { line(.1f, .34f, .1f, .1f, .34f, .1f); line(.66f, .1f, .9f, .1f, .9f, .34f); line(.9f, .66f, .9f, .9f, .66f, .9f); line(.34f, .9f, .1f, .9f, .1f, .66f) }
                "rotate" -> { g.draw(java.awt.geom.Arc2D.Float(x + .12f * s, y + .12f * s, .76f * s, .76f * s, 60f, 290f, java.awt.geom.Arc2D.OPEN)); line(.66f, .02f, .72f, .2f, .54f, .28f) }
                "window" -> { rect(.06f, .14f, .88f, .72f, .08f); line(.4f, .5f, .7f, .5f) }
                "end" -> { line(.2f, .2f, .8f, .8f); line(.8f, .2f, .2f, .8f) }
                "pause" -> { line(.34f, .16f, .34f, .84f); line(.66f, .16f, .66f, .84f) }
                "play" -> line(.26f, .14f, .84f, .5f, .26f, .86f, .26f, .14f)
            }
        }

        private fun home() {
            val b = banner!!
            val shape = box(b.x, b.y, b.width, b.height, 26f)
            g.paint = LinearGradientPaint(b.x, 0f, b.x + b.width, 0f, floatArrayOf(0f, .34f, .58f), arrayOf(Color(23, 23, 23, 245), Color(23, 23, 23, 184), Color(23, 23, 23, 0))); g.fill(shape)
            g.paint = Color(233, 200, 114, 71); g.stroke = BasicStroke(0.9f); g.draw(shape)
            val ready = receiver.webAddress != null
            val status = if (ready) "Ready" else "Connect this computer to a network"
            g.font = BODY.deriveFont(Font.BOLD, 13f)
            fill(box(b.x + 28, b.y + 24, g.fontMetrics.stringWidth(status) + 44f, 30f, 15f), Color(255, 255, 255, 31))
            fill(box(b.x + 40, b.y + 34.5f, 9f, 9f, 4.5f), if (ready) GOOD else DANGER)
            text(status, b.x + 58, b.y + 44, 13f, bold = true)
            var size = 50f
            while (size > 26 && HEADING.deriveFont(size).getStringBounds(settings.name, g.fontRenderContext).width > b.width * 0.6) size -= 2
            text(settings.name, b.x + 27, b.y + 108, size, face = HEADING, width = b.width * 0.7f)
            lines("Pick this name on the device\nyou want to share.", b.x + 28, b.y + 140, 400f, 16f, Color(0xD6CFBF))

            val gap = 12f
            val tile = (b.width - gap * 2) / 3
            val y = b.y + b.height + gap + 4
            data class Way(val icon: String, val who: String, val how: String)
            listOf(Way("phone", "iPhone, iPad, Mac", "Control Centre,\nScreen Mirroring"), Way("phone", "Android phone", "The AirCast app,\nShare"),
                Way("laptop", "Another computer", "In a browser, open\n${receiver.webAddress ?: "…"}")).forEachIndexed { i, way ->
                val x = b.x + i * (tile + gap)
                val on = choice(x, y, tile, 112f, 18f, { surface(x, y, tile, 112f) }) { page = Page.HELP }
                text(way.who, x + 18, y + 34, 17f, if (on) INK else CREAM, bold = true)
                lines(way.how, x + 18, y + 58, tile - 90, 13.5f, if (on) INK else MUTED)
                icon(way.icon, x + tile - 66, y + 44, 48f, if (on) INK else Color(226, 182, 76, 190))
            }
            var below = y + 112 + gap + 4
            val trouble = receiver.problems
            if (trouble.isNotEmpty()) below = lines("Not running: ${trouble.joinToString(", ")}. Another casting app may be using the same port, or the firewall may be blocking AirCast.", b.x + 4, below + 16, b.width - 8, 14f, DANGER) + 4
            update?.let { v ->
                val on = choice(b.x, below, b.width, 52f, 14f, { surface(b.x, below, b.width, 52f, 14f) }) { actions.openLink(DOWNLOADS) }
                text("AirCast $v is ready", b.x + 18, below + 32, 16f, if (on) INK else CREAM, bold = true)
                text("Open the download page", b.x + b.width - 200, below + 32, 14f, if (on) INK else GOLD)
            }
        }

        private fun help() {
            text("How to share", 248f, 70f, 34f, face = HEADING)
            val name = "“${settings.name}”"
            val cards = listOf(
                Triple("phone", "iPhone, iPad, Mac", "1. Connect it to the same network as this computer.\n2. Open Control Centre and choose Screen Mirroring.\n3. Pick $name.\n\nTo send one video or song, tap the AirPlay button inside the app instead."),
                Triple("phone", "Android phone", "1. Install the AirCast app on the phone.\n2. Open it and stay on Share.\n3. Choose $name.\n\nThe Cast button in Google's apps lists only devices certified by Google, so AirCast cannot appear there. DLNA apps such as VLC work."),
                Triple("laptop", "Windows, Chromebook, Linux", "1. Open Chrome or Edge.\n2. Go to ${receiver.webAddress ?: "…"}\n3. Accept the certificate: Advanced, then Proceed.\n4. Choose Share screen. For sound, switch on “Also share audio”."))
            val tile = (w - 288 - 24) / 3
            cards.forEachIndexed { i, (icon, who, how) ->
                val x = 248 + i * (tile + 12)
                surface(x, 96f, tile, h - 190)
                icon(icon, x + 20, 116f, 36f, GOLD)
                text(who, x + 20, 184f, 17f, bold = true, width = tile - 36)
                lines(how, x + 20, 210f, tile - 40, 14f)
            }
            text("Films from services such as Netflix show a black picture when mirrored, because those apps block it.", 250f, h - 58, 13f, MUTED, width = w - 290)
        }

        private fun settings() {
            text("Settings", 248f, 70f, 34f, face = HEADING)
            var y = 92f
            fun row(name: String, detail: String, value: String, on: Boolean? = null, action: () -> Unit) {
                val x = 248f; val width = w - 288
                val top = y
                val lit = choice(x, top, width, 54f, 14f, { surface(x, top, width, 54f, 14f) }, action)
                text(name, x + 18, top + 23, 16f, if (lit) INK else CREAM, bold = true)
                text(detail, x + 18, top + 42, 12.5f, if (lit) INK else MUTED, width = width - 210)
                if (on != null) {
                    fill(box(x + width - 62, top + 15, 42f, 24f, 12f), if (on) (if (lit) INK else GOLD) else HIGH)
                    fill(box(x + width - (if (on) 40 else 58), top + 19, 16f, 16f, 8f), if (on) (if (lit) GOLD else INK) else MUTED)
                } else { g.font = BODY.deriveFont(Font.BOLD, 15f); val s = g.fontMetrics.stringWidth(value).coerceAtMost(240); text(value, x + width - 20 - s, top + 33, 15f, if (lit) INK else GOLD, bold = true, width = 240f) }
                y += 60
            }
            val e = editing
            row("Name", if (e != null) "Type the new name, then press Enter" else "What others see when they look for this computer", if (e != null) "$e|" else settings.name) { if (e == null) editing = StringBuilder(settings.name) else press() }
            val modes = listOf(AccessMode.ASK, AccessMode.PIN, AccessMode.OPEN)
            row("New devices", when (settings.mode) { AccessMode.ASK -> "You approve each device once"; AccessMode.PIN -> "Safest. Each device enters a PIN once"; AccessMode.OPEN -> "Anyone on this network can cast without asking" },
                when (settings.mode) { AccessMode.ASK -> "Ask me"; AccessMode.PIN -> "PIN"; AccessMode.OPEN -> "Allow all" }) { settings.setMode(modes[(modes.indexOf(settings.mode) + 1) % 3]); actions.restartReceivers() }
            val known = settings.load().size
            row("Remembered devices", "They connect without asking. Click to forget them all", known.toString()) { receiver.access.forgetAll(); say("AirCast will ask again") }
            val sizes = listOf(0, 720, 1080, 1440, 2160)
            row("iPhone and Mac resolution", "Automatic follows this display", settings.resolution.let { if (it == 0) "Automatic" else if (it == 2160) "4K" else "${it}p" }) { settings.resolution = sizes[(sizes.indexOf(settings.resolution) + 1) % sizes.size]; actions.restartReceivers() }
            val delays = listOf(40, 70, 100, 150, 250, 400)
            row("Delay", "Raise it if something stutters, lower it for games", "${settings.delayMs} ms") { settings.delayMs = delays[(delays.indexOf(settings.delayMs) + 1) % delays.size] }
            row("Fill the display", "Switch to full screen when something is shared", "", settings.fullScreen) { settings.fullScreen = !settings.fullScreen }
            row("Look for updates", "Once a day, from AirCast's page on GitHub", "", settings.updates) { settings.updates = !settings.updates }
            text("AirCast ${Computer.version}. Free software under the GNU GPL v3, built on UxPlay, FFmpeg, OpenSSL and LWJGL.", 250f, min(y + 22, h - 12), 12f, MUTED, width = w - 290)
        }

        // --- Player ---

        fun player() {
            val music = receiver.music
            val media = receiver.media
            when {
                receiver.screens.isNotEmpty() -> Unit
                music != null -> song(music.track.title.ifEmpty { "Playing from ${music.from}" }, listOf(music.track.artist, music.track.album).filter { it.isNotEmpty() }.joinToString(" · "), cover(music.cover))
                media.item?.kind == MediaKind.AUDIO -> song(media.item?.title.orEmpty().ifEmpty { "Music" }, media.item?.artist.orEmpty(), null)
                media.photo != null -> media.photo!!.let { p -> val k = min(w / p.width, h / p.height); fill(Rectangle2D.Float(0f, 0f, w, h), Color.BLACK); g.drawImage(p, ((w - p.width * k) / 2).toInt(), ((h - p.height * k) / 2).toInt(), (p.width * k).toInt(), (p.height * k).toInt(), null) }
                media.state == com.aircast.core.MediaControl.State.LOADING -> middle("Loading…", h / 2, 18f, MUTED)
            }
            if (!controls && music == null) return
            class Control(val icon: String, val label: String, val on: Boolean, val act: () -> Unit)
            val list = ArrayList<Control>()
            val s = receiver.screens.lastOrNull { !it.muted } ?: receiver.screens.lastOrNull()
            if (s != null) {
                if (receiver.screens.size > 1) list += Control("window", "Switch", false) { val all = receiver.screens.toList(); val next = all[(all.indexOf(s) + 1) % all.size]; all.forEach { it.mute(it !== next) }; say("Sound and controls: ${next.name}") }
                list += Control(if (s.muted) "mute" else "sound", if (s.muted) "Unmute" else "Mute", s.muted) { s.mute(!s.muted) }
                list += Control("rotate", "Rotate", false) { s.turns = (s.turns + 1) % 4 }
                list += Control("fill", "Fill", settings.fill) { settings.fill = !settings.fill }
            } else if (media.isActive && media.item?.kind != MediaKind.IMAGE) {
                val playing = media.state == com.aircast.core.MediaControl.State.PLAYING
                list += Control(if (playing) "pause" else "play", if (playing) "Pause" else "Play", false) { if (playing) media.pause() else media.play() }
                list += Control(if (media.muted) "mute" else "sound", if (media.muted) "Unmute" else "Mute", media.muted) { media.muted = !media.muted }
            }
            list += Control("window", if (fullScreen) "Window" else "Full screen", false) { actions.toggleFullScreen() }
            list += Control("end", "End", false) { if (s != null) s.end() else receiver.endAll() }
            val size = 84f
            val width = list.size * size + 16
            val x = (w - width) / 2; val y = h - 106
            g.paint = LinearGradientPaint(0f, h - 190, 0f, h, floatArrayOf(0f, 1f), arrayOf(Color(0, 0, 0, 0), Color(0, 0, 0, 170))); g.fill(Rectangle2D.Float(0f, h - 190, w, 190f))
            fill(box(x, y, width, 80f, 26f), Color(23, 23, 23, 240))
            list.forEachIndexed { i, c ->
                val cx = x + 8 + i * size
                val on = choice(cx, y + 8, size, 64f, 18f, null, c.act)
                val color = if (on) INK else if (c.on) GOLD else CREAM
                icon(c.icon, cx + size / 2 - 12, y + 17, 24f, color)
                middle(c.label, y + 61, 12.5f, color, bold = true, centre = cx + size / 2)
            }
            (s?.let { "${it.name} · ${it.width}×${it.height}" } ?: media.item?.title)?.let { middle(it, y - 14, 15f, bold = true) }
        }

        private fun song(title: String, artist: String, cover: BufferedImage?) {
            fill(Rectangle2D.Float(0f, 0f, w, h), GROUND)
            g.paint = RadialGradientPaint(Point2D.Float(w * .3f, h * .4f), w * .6f, floatArrayOf(0f, 1f), arrayOf(Color(217, 169, 58, 50), Color(0, 0, 0, 0))); g.fill(Rectangle2D.Float(0f, 0f, w, h))
            val side = 280f; val x = w / 2 - 330; val y = h / 2 - 180
            surface(x, y, side, side, 20f)
            if (cover != null) { g.clip = box(x, y, side, side, 20f); g.drawImage(cover, x.toInt(), y.toInt(), side.toInt(), side.toInt(), null); g.clip = null } else mark(x + 80, y + 85, 120f)
            text(title, x + side + 44, h / 2 - 50, 36f, face = HEADING, width = w - x - side - 80)
            text(artist, x + side + 44, h / 2 - 14, 18f, MUTED, width = w - x - side - 80)
        }

        // --- On top ---

        fun notice(s: String) {
            g.font = BODY.deriveFont(Font.BOLD, 15f)
            val width = g.fontMetrics.stringWidth(s) + 40f
            fill(box((w - width) / 2, 24f, width, 40f, 12f), CREAM)
            middle(s, 49f, 15f, INK, bold = true)
        }

        fun pin(code: String) {
            val x = w / 2 - 210; val y = h / 2 - 90
            surface(x, y, 420f, 180f, 26f)
            middle("Enter this PIN on your device", y + 48, 17f, MUTED)
            middle(code.toList().joinToString(" "), y + 130, 68f, face = HEADING)
        }

        fun question(r: AccessControl.Request) {
            fill(Rectangle2D.Float(0f, 0f, w, h), Color(0, 0, 0, 170))
            val x = w / 2 - 290; val y = h / 2 - 110
            surface(x, y, 580f, 220f, 26f)
            text("${r.name} wants to connect", x + 34, y + 58, 27f, face = HEADING, width = 512f)
            lines("Through ${r.via}. AirCast remembers the devices you allow. You can remove them in Settings.", x + 34, y + 92, 512f, 15f)
            val first = button("Allow", x + 34, y + 146, true) { r.answer(true) }
            button("Not now", x + 34 + first + 14, y + 146, false) { r.answer(false) }
        }
    }

    private var coverOf: ByteArray? = null
    private var coverImage: BufferedImage? = null

    private fun cover(data: ByteArray?): BufferedImage? {
        if (data !== coverOf) {
            coverOf = data
            coverImage = data?.let { d -> runCatching {
                val reader = ImageIO.getImageReaders(ImageIO.createImageInputStream(d.inputStream())).next()
                reader.input = ImageIO.createImageInputStream(d.inputStream())
                val step = max(1, max(reader.getWidth(0), reader.getHeight(0)) / 1000)
                reader.read(0, reader.defaultReadParam.apply { setSourceSubsampling(step, step, 0, 0) }).also { reader.dispose() }
            }.getOrNull() }
        }
        return coverImage
    }

    companion object {
        const val DOWNLOADS = "https://github.com/Jackpison/AirCast/releases/latest"
        val GROUND = Color(0x171717)
        private val HIGH = Color(0x313131)
        private val CREAM = Color(0xF7F2E6)
        private val MUTED = Color(0xAAA499)
        private val GOLD = Color(0xE2B64C)
        private val INK = Color(0x171208)
        private val GOOD = Color(0x8FD694)
        private val DANGER = Color(0xFF7B6B)
        private val HEADING: Font = Interface::class.java.getResourceAsStream("/bricolage-bold.ttf")!!.use { Font.createFont(Font.TRUETYPE_FONT, it) }
        private val BODY = Font(when (Computer.kind) { Computer.Kind.WINDOWS -> "Segoe UI"; Computer.Kind.MAC -> "Helvetica Neue"; Computer.Kind.LINUX -> "Noto Sans" }, Font.PLAIN, 16)
    }
}
