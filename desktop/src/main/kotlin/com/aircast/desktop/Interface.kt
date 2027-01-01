package com.aircast.desktop

import com.aircast.core.AccessControl
import com.aircast.core.AccessMode
import com.aircast.core.MediaKind
import com.aircast.core.Qr
import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.LinearGradientPaint
import java.awt.RadialGradientPaint
import java.awt.RenderingHints
import java.awt.geom.Area
import java.awt.geom.Point2D
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.max
import kotlin.math.min

/** What the window can ask for. */
interface Actions {
    fun toggleFullScreen()
    fun openLink(url: String)
    fun restartReceivers()
    fun update()
    fun copy(text: String)
}

/**
 * Draws everything except live pictures: the menu, pages, questions and player controls. The window shows the result
 * on top of them. Sizes are in points of a 1060 × 610 page, which grows with the window as on a TV.
 */
class Interface(private val settings: Settings, private val receiver: Receiver, private val actions: Actions) {
    enum class Page(val title: String) { HOME("Home"), FEATURES("Features"), DEVICES("Devices"), MEDIA("Media"), RECORDINGS("Recordings"), SETTINGS("Settings"), HELP("Help") }

    var page = Page.HOME
        set(v) { field = v; focus = -1; editing = null; if (v == Page.MEDIA || v == Page.RECORDINGS) look() else first = 0; changed = true }
    @Volatile var request: AccessControl.Request? = null
        set(v) { field = v; focus = -1; changed = true }
    @Volatile var pin: String? = null
        set(v) { field = v; changed = true }
    @Volatile var update: String? = null
        set(v) { field = v; changed = true }
    /** What choosing the update does, or how far it is. Null where only the download page can help. */
    @Volatile var updateStep: String? = null
        set(v) { field = v; changed = true }
    @Volatile var changed = true
    var fullScreen = false

    private var spots = ArrayList<Spot>()

    // Lists that can be longer than the page.
    private var library = Library.VIDEOS
    @Volatile private var files: List<File>? = null
    private var first = 0
    private var rows = 0
    private var listed = IntRange.EMPTY // which spots are its lines
    private var length = 0
    private var focus = -1
    private var pointerX = -1f
    private var pointerY = -1f
    private var editing: StringBuilder? = null
    private var notice: String? = null
    private var noticeUntil = 0L
    private var controlsUntil = 0L
    private var tickedAt = 0L
    private var scale = 1f

    /** Where the moving picture of the home page goes, in points, or null on other pages. */
    var banner: Rectangle2D.Float? = null; private set
    val points get() = scale
    val reached get() = length
    val lastShown get() = min(length, first + rows)

    val showing get() = receiver.screens.isNotEmpty() || receiver.media.isActive || receiver.music != null
    private val controls get() = System.currentTimeMillis() < controlsUntil

    fun say(text: String) { notice = text; noticeUntil = System.currentTimeMillis() + 4500; changed = true }

    /** Things that pass by themselves. */
    fun tick() {
        val now = System.currentTimeMillis()
        // Clocks on the page: the position in a film, and the red light of a recording.
        if (now / 500 != tickedAt && ((controls && receiver.media.isActive) || receiver.screens.any { it.recordingSince != null })) { tickedAt = now / 500; changed = true }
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
        if (step > 0 && focus == listed.last && first + rows < length) first++
        else if (step < 0 && focus == listed.first && first > 0) first--
        else if (spots.isNotEmpty()) focus = Math.floorMod(if (focus < 0 && step < 0) -1 else focus + step, spots.size)
        changed = true
    }

    /** Turns of the mouse wheel. */
    fun wheel(lines: Int) { first = (first - lines).coerceIn(0, max(0, length - rows)); changed = true }

    /** Reads the folders of the open page. Large ones can take a moment. */
    private fun look() {
        first = 0; files = null
        val wanted = page; val what = library
        Thread({
            val found = runCatching { if (wanted == Page.RECORDINGS) Library.recorded() else what.files() }.getOrDefault(emptyList())
            if (page == wanted && library == what) { files = found; changed = true }
        }, "AirCast-files").apply { isDaemon = true }.start()
    }

    private fun record(s: Screen) {
        if (s.recordingSince != null) { s.stopRecording(); return }
        s.record(Library.newRecording(s.name)) { file, problem ->
            say(problem?.let { "Recording stopped: $it" } ?: "Saved as ${file.name}")
            if (page == Page.RECORDINGS) look()
        }
        say("Recording ${s.name}")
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
        spots = ArrayList(); listed = IntRange.EMPTY; length = 0
        val p = Painter(g, target.width / scale, target.height / scale)
        banner = null
        if (showing) p.player() else p.window()
        notice?.let { p.notice(it) }
        pin?.let { p.pin(it) }
        request?.let { spots.clear(); p.question(it) }
        if (focus >= spots.size) focus = -1
        g.dispose()
    }

    private inner class Painter(g: Graphics2D, w: Float, h: Float) : Canvas(g, w, h, spots, focus) {
        // --- Window ---

        fun window() {
            val room = Area(Rectangle2D.Float(0f, 0f, w, h))
            if (page == Page.HOME) {
                val b = Rectangle2D.Float(248f, 34f, w - 288, (h - 34 - BELOW - (if (receiver.problems.isNotEmpty()) 56 else 0) - (if (update != null) 64 else 0)).coerceAtLeast(170f))
                banner = b
                room.subtract(Area(box(b.x, b.y, b.width, b.height, 16f)))
            }
            fill(room, GROUND)
            menu()
            when (page) { Page.HOME -> home(); Page.FEATURES -> features(); Page.DEVICES -> devices(); Page.MEDIA -> media(); Page.RECORDINGS -> recordings(); Page.SETTINGS -> settings(); Page.HELP -> help() }
        }

        private fun menu() {
            fill(Rectangle2D.Float(0f, 0f, 208f, h), Color(0x0E0E0E)); fill(Rectangle2D.Float(207f, 0f, 1f, h), EDGE)
            mark(28f, 32f, 34f)
            text("Cast", 74f + text("Air", 74f, 57f, 22f, face = HEADING), 57f, 22f, GOLD, face = HEADING)
            Page.entries.forEachIndexed { i, p ->
                val y = 92f + i * 50
                val here = page == p
                val on = focus == spots.size
                spots += Spot(Rectangle2D.Float(16f, y, 176f, 44f)) { page = p }
                if (on) framed(16f, y, 176f, 44f, 14f, if (here) CHOSEN else HIGH, DEEP, 1.5f) else if (here) fill(box(16f, y, 176f, 44f, 14f), CHOSEN)
                icon(p.name, 30f, y + 11, 22f, if (here) GOLD else CREAM)
                text(p.title, 68f, y + 28, 16f, if (here) GOLD else CREAM, bold = true)
            }
            val ready = receiver.webAddress != null
            text(if (ready) "Ready" else "No network", 30f, h - 46, 13f, if (ready) GOOD else MUTED, bold = true)
            text(settings.name, 30f, h - 27, 13f, MUTED, width = 160f)
        }

        private fun home() {
            val b = banner!!
            val shape = box(b.x, b.y, b.width, b.height, 16f)
            g.paint = LinearGradientPaint(b.x, 0f, b.x + b.width, 0f, floatArrayOf(0f, .34f, .62f), arrayOf(Color(14, 14, 14, 225), Color(14, 14, 14, 130), Color(14, 14, 14, 0))); g.fill(shape)
            g.paint = EDGE; g.stroke = BasicStroke(1f); g.draw(shape)
            val ready = receiver.webAddress != null
            val status = if (ready) "Ready" else "Connect this computer to a network"
            g.font = BODY.deriveFont(Font.BOLD, 13f)
            val foot = b.y + b.height
            var size = if (b.height > 260) 64f else 48f
            framed(b.x + 26, foot - 92 - size, g.fontMetrics.stringWidth(status) + 44f, 30f, 15f, Color(23, 23, 23, 204), Color(0x333333))
            fill(box(b.x + 38, foot - 81.5f - size, 9f, 9f, 4.5f), if (ready) GOOD else DANGER)
            text(status, b.x + 56, foot - 72.5f - size, 13f, bold = true)
            while (size > 26 && HEADING.deriveFont(size).getStringBounds(settings.name, g.fontRenderContext).width > b.width * 0.7) size -= 2
            text(settings.name, b.x + 25, foot - 54, size, face = HEADING, width = b.width * 0.8f)
            text("Pick this name on the device you want to share.", b.x + 26, foot - 24, 15.5f, Color(0xD6D1CA))

            var y = foot + 30
            text("Share from", b.x + 2, y, 16f, bold = true)
            y += 12
            val gap = 12f
            val tile = (b.width - gap * 2) / 3
            data class Way(val icon: String, val who: String, val how: String)
            listOf(Way("phone", "iPhone, iPad, Mac", "Control Centre,\nScreen Mirroring"), Way("android", "Android phone", "The AirCast app,\nShare"),
                Way("laptop", "Another computer", "In a browser\n${receiver.webAddress ?: "…"}")).forEachIndexed { i, way ->
                val x = b.x + i * (tile + gap)
                card(x, y, tile, 82f) { page = Page.HELP }
                badge(way.icon, x + 14, y + 20, 42f, golden = true)
                text(way.who, x + 70, y + 29, 15.5f, bold = true, width = tile - 80)
                lines(way.how, x + 70, y + 48, tile - 74, 12.5f)
            }
            y += 82 + gap
            val left = (b.width - gap) * .53f
            panel("phone", "Allowed devices", b.x, y, left, Page.DEVICES)
            val known = settings.load().map { it.name }.takeLast(4).reversed()
            if (known.isEmpty()) lines("None yet. Devices you allow show up in this list and connect without asking.", b.x + 18, y + 62, left - 36, 13.5f)
            known.forEachIndexed { i, name -> line(i, b.x, y, left); text(name, b.x + 18, y + 61 + i * 30, 13.5f, bold = true, width = left - 36) }
            val x = b.x + left + gap; val width = b.width - left - gap
            panel("laptop", "This computer", x, y, width, Page.SETTINGS)
            listOf("Address" to (receiver.webAddress ?: "Not connected"), "Screens at once" to "Up to 4", "Resolution" to resolution(),
                "New devices" to when (settings.mode) { AccessMode.ASK -> "Ask first"; AccessMode.PIN -> "Need a PIN"; AccessMode.OPEN -> "Always allowed" }).forEachIndexed { i, (name, value) ->
                line(i, x, y, width)
                text(name, x + 18, y + 61 + i * 30, 13.5f, MUTED)
                g.font = BODY.deriveFont(Font.BOLD, 13.5f)
                text(value, x + width - 18 - g.fontMetrics.stringWidth(value), y + 61 + i * 30, 13.5f, bold = true)
            }
            var below = y + PANEL + gap
            val trouble = receiver.problems
            if (trouble.isNotEmpty()) below = lines("Not running: ${trouble.joinToString(", ")}. Another casting app may be using the same port, or the firewall may be blocking AirCast.", b.x + 4, below + 14, b.width - 8, 14f, DANGER) + 4
            update?.let { v ->
                card(b.x, below, b.width, 52f) { actions.update() }
                text("Update available: AirCast $v", b.x + 18, below + 32, 16f, bold = true)
                val step = updateStep ?: "Open the download page"
                g.font = BODY.deriveFont(Font.BOLD, 14f)
                text(step, b.x + b.width - 18 - g.fontMetrics.stringWidth(step), below + 32, 14f, GOLD, bold = true)
            }
        }

        private fun panel(icon: String, title: String, x: Float, y: Float, width: Float, opens: Page) {
            card(x, y, width, PANEL) { page = opens }
            icon(icon, x + 18, y + 14, 17f, MUTED)
            text(title, x + 45, y + 28, 15.5f, bold = true)
        }

        private fun line(i: Int, x: Float, y: Float, width: Float) { if (i > 0) fill(Rectangle2D.Float(x + 18, y + 41 + i * 30, width - 36, 1f), EDGE) }

        /** A line in a card that holds several, with a hairline above all but the first. */
        private fun line(i: Int, x: Float, y: Float, width: Float, height: Float, act: () -> Unit) {
            val on = focus == spots.size
            spots += Spot(Rectangle2D.Float(x, y, width, height), act)
            if (i > 0) fill(Rectangle2D.Float(x + 14, y, width - 28, 1f), EDGE)
            if (on) framed(x + 4, y + 3, width - 8, height - 5, 13f, HIGH, DEEP, 2f)
        }

        private fun resolution() = settings.resolution.let { if (it == 0) "Automatic" else if (it == 2160) "4K" else "${it}p" }

        private fun title(s: String) = text(s, 248f, 70f, 34f, face = HEADING)

        private fun features() {
            title("Features")
            class Feature(val icon: String, val name: String, val detail: String, val value: String? = null, val on: Boolean? = null, val act: () -> Unit)
            fun later(what: String) = { say("Share a screen first. Then move the mouse and choose $what.") }
            val list = listOf(
                Feature("RECORDINGS", "Record", "Save what a device shows", act = later("Record")),
                Feature("FEATURES", "Several screens", "Up to four devices side by side", "4") { page = Page.HELP },
                Feature("rotate", "Rotate", "Turn a sideways picture upright", act = later("Rotate")),
                Feature("mute", "Mute", "Silence one screen, keep the others", act = later("Mute")),
                Feature("fill", "Fill the window", "No black bars; the edges are cut off", on = settings.fill) { settings.fill = !settings.fill },
                Feature("window", "Full screen", "When something is shared", on = settings.fullScreen) { settings.fullScreen = !settings.fullScreen },
                Feature("bolt", "Game mode", "The shortest delay, for good Wi-Fi", on = settings.delayMs <= 40) { settings.delayMs = if (settings.delayMs <= 40) 100 else 40 },
                Feature("image", "Resolution", "What iPhones and Macs send", resolution()) { nextResolution() },
                Feature("lock", "Who can connect", "Ask, use a PIN, or allow all", mode()) { nextMode() },
                Feature("film", "Play your files", "Videos, music and photos") { page = Page.MEDIA },
                Feature("DEVICES", "Allowed devices", "They connect without asking", settings.load().size.toString()) { page = Page.DEVICES },
                Feature("update", "Updates", update?.let { v -> "$v: ${updateStep ?: "open the download page"}" } ?: "Open the download page", Computer.version) { if (update == null) actions.openLink(DOWNLOADS) else actions.update() })
            val gap = 12f; val width = (w - 288 - gap * 2) / 3; val height = min(124f, (h - 96 - 30 - gap * 3) / 4)
            list.forEachIndexed { i, f ->
                val x = 248 + i % 3 * (width + gap); val y = 96 + i / 3 * (height + gap)
                card(x, y, width, height, f.act)
                badge(f.icon, x + 14, y + 13, 34f, golden = f.on == true)
                if (f.on != null) toggle(x + width - 56, y + 18, f.on)
                f.value?.let { v -> g.font = BODY.deriveFont(Font.BOLD, 14f); text(v, x + width - 16 - g.fontMetrics.stringWidth(v), y + 35, 14f, SOFT, bold = true) }
                text(f.name, x + 15, y + height - 34, 15.5f, bold = true, width = width - 28)
                text(f.detail, x + 15, y + height - 15, 12.5f, MUTED, width = width - 28)
            }
        }

        /** As many lines as fit. The wheel and the arrow keys reach the others. */
        private fun <T> list(all: List<T>, y: Float, icon: (T) -> String, name: (T) -> String, detail: (T) -> String, value: String, act: (T) -> Unit) {
            val step = 56f
            length = all.size; rows = max(1, ((h - y - 34) / step).toInt()); first = first.coerceIn(0, max(0, length - rows))
            val begin = spots.size
            val shown = all.drop(first).take(rows)
            surface(248f, y, w - 288, shown.size * step)
            shown.forEachIndexed { i, item ->
                val top = y + i * step
                line(i, 248f, top, w - 288, step) { act(item) }
                badge(icon(item), 262f, top + 11, 34f)
                g.font = BODY.deriveFont(Font.BOLD, 14f)
                val right = g.fontMetrics.stringWidth(value)
                text(name(item), 308f, top + 24, 15.5f, bold = true, width = w - 288 - 100 - right)
                text(detail(item), 308f, top + 42, 12.5f, MUTED, width = w - 288 - 100 - right)
                text(value, w - 60 - right, top + 33, 14f, SOFT, bold = true)
            }
            listed = begin until spots.size
            if (length > rows) {
                val space = rows * step; val part = max(24f, space * rows / length)
                fill(box(w - 32, y, 4f, space, 2f), EDGE); fill(box(w - 32, y + (space - part) * first / (length - rows), 4f, part, 2f), GOLD)
                middle("${first + 1} to ${min(length, first + rows)} of $length", h - 14, 12.5f, MUTED, centre = 248 + (w - 288) / 2)
            }
        }

        private fun devices() {
            title("Devices")
            val known = settings.load().reversed()
            if (known.isEmpty()) return empty("DEVICES", "No devices yet", "Devices you allow are listed here. They can connect again without asking.", 96f)
            text("These connect without asking. Choose one to forget it.", 250f, 96f, 14f, MUTED)
            list(known, 114f, { if (it.id.startsWith("ip:")) "film" else "phone" }, { it.name }, { if (it.id.startsWith("airplay")) "AirPlay" else if (it.id.startsWith("ip:")) "DLNA" else "AirCast app or browser" }, "Forget") {
                receiver.access.forget(it.id); say("${it.name} has to ask again")
            }
        }

        private fun media() {
            title("Media")
            var x = 248f
            for (l in Library.entries) {
                g.font = BODY.deriveFont(Font.BOLD, 15f)
                val width = g.fontMetrics.stringWidth(l.title) + 36f
                val on = focus == spots.size; val here = l == library
                spots += Spot(Rectangle2D.Float(x, 92f, width, 38f)) { library = l; look() }
                framed(x, 92f, width, 38f, 10f, if (here) CHOSEN else HIGH, if (on) DEEP else if (here) CHOSEN else EDGE, if (on) 2f else 1f)
                text(l.title, x + 18, 116f, 15f, if (here) GOLD else CREAM, bold = true)
                x += width + 10
            }
            files(library.kind, 146f, "No ${library.title.lowercase()} here", "AirCast looks in ${library.folder.path}")
        }

        private fun recordings() {
            title("Recordings")
            g.font = BODY.deriveFont(Font.BOLD, 16f)
            button("Open folder", w - 40 - g.fontMetrics.stringWidth("Open folder") - 44, 38f, false) { Computer.openFolder(Library.recordings) }
            files(MediaKind.VIDEO, 96f, "Nothing recorded yet", "While a screen is showing, move the mouse and choose Record.")
        }

        private fun files(kind: MediaKind, y: Float, none: String, hint: String) {
            val icon = when (kind) { MediaKind.AUDIO -> "music"; MediaKind.IMAGE -> "image"; else -> "film" }
            val all = files ?: return empty(icon, "Looking…", "", y)
            if (all.isEmpty()) return empty(icon, none, hint, y)
            list(all, y, { icon }, { it.nameWithoutExtension }, { f -> "${DAY.format(java.util.Date(f.lastModified()))} · ${f.length() / 100_000 / 10f} MB" }, if (kind == MediaKind.IMAGE) "Show" else "Play") { receiver.media.open(it) }
        }

        private fun mode() = when (settings.mode) { AccessMode.ASK -> "Ask me"; AccessMode.PIN -> "PIN"; AccessMode.OPEN -> "Allow all" }
        private fun nextMode() { val all = listOf(AccessMode.ASK, AccessMode.PIN, AccessMode.OPEN); settings.setMode(all[(all.indexOf(settings.mode) + 1) % 3]); actions.restartReceivers() }
        private fun nextResolution() { val all = listOf(0, 720, 1080, 1440, 2160); settings.resolution = all[(all.indexOf(settings.resolution) + 1) % all.size]; actions.restartReceivers() }

        private fun help() {
            title("How to share")
            val name = "“${settings.name}”"
            val web = receiver.webAddress
            val cards = listOf(
                Triple("phone", "iPhone, iPad, Mac", "1. Connect it to the same network as this computer.\n2. Open Control Centre and choose Screen Mirroring.\n3. Pick $name.\n\nTo send one video or song, tap the AirPlay button inside the app instead."),
                Triple("android", "Android phone", "1. Install the AirCast app on the phone.\n2. On Share, choose $name, or scan this code.\n3. Allow screen capture."),
                Triple("laptop", "Another computer", "1. Open Chrome or Edge.\n2. Go to ${web ?: "…"}\n3. Accept the certificate: Advanced, then Proceed.\n4. Choose Share screen. For sound, switch on “Also share audio”."))
            val tile = (w - 288 - 24) / 3
            val height = min(h - 190, 350f)
            cards.forEachIndexed { i, (icon, who, how) ->
                val x = 248 + i * (tile + 12)
                surface(x, 96f, tile, height)
                badge(icon, x + 20, 116f, 42f, golden = true)
                text(who, x + 20, 184f, 17f, bold = true, width = tile - 36)
                val end = lines(how, x + 20, 210f, tile - 40, 14f)
                val room = min(96 + height - end - 6, tile - 40).coerceAtMost(120f)
                if (icon == "android" && web != null && room > 80) code("http://$web/", x + 20, end - 6, room)
            }
            val y = min(h - 72, 466f)
            text("Films from Netflix and similar apps stay black, because those apps block mirroring.", 250f, y + 26, 13f, MUTED, width = w - 510)
            button("Copy problem report", w - 40 - 207, y, false) { actions.copy(ProblemReport.write(settings, receiver)); say("Copied. Paste it into a message to whoever helps you. It holds no names or addresses.") }
        }

        /** A code for the phone app, black on white as readers expect. */
        private fun code(content: String, x: Float, y: Float, size: Float) {
            val c = Qr.squares(content)
            val one = kotlin.math.floor(size * points / c.size) / points // whole pixels, or thin lines show between the squares
            fill(box(x, y, one * c.size, one * c.size, 4f), Color.WHITE)
            for (row in c.indices) for (col in c.indices) if (c[row][col]) fill(Rectangle2D.Float(x + col * one, y + row * one, one, one), Color.BLACK)
        }

        private fun settings() {
            title("Settings")
            var y = 96f; var at = 0
            surface(248f, y, w - 288, 7 * 56f)
            fun row(name: String, detail: String, value: String, on: Boolean? = null, action: () -> Unit) {
                val x = 248f; val width = w - 288
                val top = y
                line(at++, x, top, width, 56f, action)
                text(name, x + 18, top + 23, 16f, bold = true)
                text(detail, x + 18, top + 42, 12.5f, MUTED, width = width - 210)
                if (on != null) {
                    toggle(x + width - 62, top + 15, on)
                } else { g.font = BODY.deriveFont(Font.BOLD, 15f); val s = g.fontMetrics.stringWidth(value).coerceAtMost(240); text(value, x + width - 20 - s, top + 33, 15f, SOFT, bold = true, width = 240f) }
                y += 56
            }
            val e = editing
            row("Name", if (e != null) "Type the new name, then press Enter" else "What others see when they look for this computer", if (e != null) "$e|" else settings.name) { if (e == null) editing = StringBuilder(settings.name) else press() }
            row("New devices", when (settings.mode) { AccessMode.ASK -> "You approve each device once"; AccessMode.PIN -> "Safest. Each device enters a PIN once"; AccessMode.OPEN -> "Anyone on this network can cast without asking" },
                mode()) { nextMode() }
            val known = settings.load().size
            row("Allowed devices", "They connect without asking. See or forget them", known.toString()) { page = Page.DEVICES }
            row("Resolution", "For iPhone, iPad and Mac. Automatic follows this display", resolution()) { nextResolution() }
            row("Frame rate", "60 is smoothest, 30 is steadier on weak Wi-Fi", "${settings.fps} fps") { settings.fps = if (settings.fps == 60) 30 else 60; actions.restartReceivers() }
            val delays = listOf(40, 70, 100, 150, 250, 400)
            row("Delay", "Higher is smoother, lower is quicker for games", "${settings.delayMs} ms") { settings.delayMs = delays[(delays.indexOf(settings.delayMs) + 1) % delays.size] }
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
            receiver.screens.firstOrNull { it.recordingSince != null }?.let { r ->
                val t = (System.currentTimeMillis() - r.recordingSince!!.coerceAtMost(System.currentTimeMillis())) / 1000
                fill(box(w - 132, 24f, 108f, 34f, 17f), Color(14, 14, 14, 215))
                if (t % 2 == 0L) fill(box(w - 118, 35.5f, 11f, 11f, 5.5f), DANGER)
                text("%d:%02d".format(t / 60, t % 60), w - 98, 46f, 15f, bold = true)
            }
            if (!controls && music == null) return
            class Control(val icon: String, val label: String, val on: Boolean, val act: () -> Unit)
            val list = ArrayList<Control>()
            val s = receiver.screens.lastOrNull { !it.muted } ?: receiver.screens.lastOrNull()
            if (s != null) {
                if (receiver.screens.size > 1) list += Control("window", "Switch", false) { val all = receiver.screens.toList(); val next = all[(all.indexOf(s) + 1) % all.size]; all.forEach { it.mute(it !== next) }; say("Sound and controls: ${next.name}") }
                list += Control(if (s.muted) "mute" else "sound", if (s.muted) "Unmute" else "Mute", s.muted) { s.mute(!s.muted) }
                list += Control(if (s.recordingSince != null) "stop" else "RECORDINGS", if (s.recordingSince != null) "Stop" else "Record", s.recordingSince != null) { record(s) }
                list += Control("rotate", "Rotate", false) { s.turns = (s.turns + 1) % 4 }
                list += Control("fill", "Fill", settings.fill) { settings.fill = !settings.fill }
            } else if (media.isActive && media.item?.kind != MediaKind.IMAGE) {
                list += Control("back", "Back 10 s", false) { media.seekTo((media.positionMs - 10_000).coerceAtLeast(0)) }
                val playing = media.state == com.aircast.core.MediaControl.State.PLAYING
                list += Control(if (playing) "pause" else "play", if (playing) "Pause" else "Play", false) { if (playing) media.pause() else media.play() }
                list += Control("forward", "Skip 10 s", false) { media.seekTo(media.positionMs + 10_000) }
                list += Control(if (media.muted) "mute" else "sound", if (media.muted) "Unmute" else "Mute", media.muted) { media.muted = !media.muted }
            }
            list += Control("window", if (fullScreen) "Window" else "Full screen", false) { actions.toggleFullScreen() }
            list += Control("end", "End", false) { if (s != null) s.end() else receiver.endAll() }
            val timed = s == null && media.durationMs > 0
            val size = 84f
            val width = list.size * size + 16
            val x = (w - width) / 2; val y = h - 106
            g.paint = LinearGradientPaint(0f, h - 190, 0f, h, floatArrayOf(0f, 1f), arrayOf(Color(0, 0, 0, 0), Color(0, 0, 0, 170))); g.fill(Rectangle2D.Float(0f, h - 190, w, 190f))
            fill(box(x, y, width, 80f, 18f), Color(23, 23, 23, 240))
            list.forEachIndexed { i, c ->
                val cx = x + 8 + i * size
                val on = choice(cx, y + 8, size, 64f, 12f, null, c.act)
                val color = if (on) INK else if (c.on) GOLD else CREAM
                icon(c.icon, cx + size / 2 - 12, y + 17, 24f, color)
                middle(c.label, y + 61, 12.5f, color, bold = true, centre = cx + size / 2)
            }
            (s?.let { "${it.name} · ${it.width}×${it.height}" } ?: media.item?.title)?.let { middle(it, y - if (timed) 40 else 14, 15f, bold = true) }
            if (timed) { progress(x, y - 20, width, media.positionMs, media.durationMs) }
        }

        private fun progress(x: Float, y: Float, width: Float, at: Long, of: Long) {
            fun clock(ms: Long) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)
            text(clock(at), x, y + 5, 13f, bold = true)
            g.font = BODY.deriveFont(Font.BOLD, 13f); val end = g.fontMetrics.stringWidth(clock(of))
            text(clock(of), x + width - end, y + 5, 13f, bold = true)
            val space = width - 110
            fill(box(x + 55, y - 2, space, 5f, 2.5f), Color(255, 255, 255, 60)); fill(box(x + 55, y - 2, space * (at.toFloat() / of).coerceIn(0f, 1f), 5f, 2.5f), DEEP)
        }

        private fun song(title: String, artist: String, cover: BufferedImage?) {
            fill(Rectangle2D.Float(0f, 0f, w, h), GROUND)
            g.paint = RadialGradientPaint(Point2D.Float(w * .3f, h * .4f), w * .6f, floatArrayOf(0f, 1f), arrayOf(Color(245, 183, 10, 26), Color(10, 10, 10, 0))); g.fill(Rectangle2D.Float(0f, 0f, w, h))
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
            surface(x, y, 420f, 180f, 18f)
            middle("Enter this PIN on your device", y + 48, 17f, MUTED)
            middle(code.toList().joinToString(" "), y + 130, 68f, face = HEADING)
        }

        fun question(r: AccessControl.Request) {
            fill(Rectangle2D.Float(0f, 0f, w, h), Color(0, 0, 0, 170))
            val x = w / 2 - 290; val y = h / 2 - 110
            surface(x, y, 580f, 220f, 18f)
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
        private val DAY = java.text.SimpleDateFormat("d MMM yyyy, HH:mm")
        const val DOWNLOADS = "https://github.com/Jackpison/AirCast/releases/latest"
        /** What the home page needs below its banner, and how high its two panels are. */
        private const val PANEL = 170f
        private const val BELOW = 42f + 82 + 12 + PANEL + 34
    }
}
