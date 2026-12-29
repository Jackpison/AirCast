package com.aircast.desktop

import com.aircast.core.Release
import com.aircast.core.ScreenLayout
import org.lwjgl.glfw.GLFW.*
import org.lwjgl.glfw.GLFWErrorCallback
import org.lwjgl.glfw.GLFWImage
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL11.*
import org.lwjgl.system.MemoryUtil.NULL
import org.lwjgl.system.MemoryUtil
import java.awt.image.BufferedImage
import java.net.URI
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import javax.imageio.ImageIO
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    System.setProperty("java.awt.headless", "true") // drawing only: the window belongs to GLFW
    if ("--version" in args) { println(Computer.version); return }
    if ("--self-test" in args) exitProcess(SelfTest.run())
    // For the check of the Windows packages, whose programs have no console to print to.
    args.firstOrNull { it.startsWith("--where-settings=") }?.let { java.io.File(it.substringAfter('=')).writeText(Settings.defaultFolder().path); return }
    ProblemReport.listen()
    val settings = Settings()
    // A second copy would fight over the same ports.
    val lock = FileChannel.open(Settings.defaultFolder().toPath().resolve("lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE).tryLock()
    if (lock == null) { System.err.println("AirCast is already running"); exitProcess(1) }
    Receiver.loadNative()
    Window(settings).run()
    exitProcess(0) // threads of a decoder or a slow server must not keep the program alive
}

/** AirCast's window: live pictures below, the interface on top. */
class Window(private val settings: Settings) : Actions {
    private val receiver = Receiver(settings) { ui.changed = true; glfwPostEmptyEvent() }
    private val ui: Interface = Interface(settings, receiver, this)
    private var window = NULL
    private var fullScreen = false
    private var restore = intArrayOf(100, 100, 1180, 680)
    private var wasShowing = false

    fun run() {
        GLFWErrorCallback.createPrint(System.err).set()
        check(glfwInit()) { "No display was found" }
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE)
        glfwWindowHint(GLFW_SCALE_TO_MONITOR, GLFW_TRUE)
        glfwWindowHintString(GLFW_X11_CLASS_NAME, "aircast"); glfwWindowHintString(GLFW_WAYLAND_APP_ID, "aircast")
        window = glfwCreateWindow(1180, 680, "AirCast", NULL, NULL)
        check(window != NULL) { "The window could not be opened. AirCast needs OpenGL 2.1." }
        glfwSetWindowSizeLimits(window, 640, 380, GLFW_DONT_CARE, GLFW_DONT_CARE)
        if (Computer.kind != Computer.Kind.MAC) setIcon()
        glfwMakeContextCurrent(window)
        GL.createCapabilities()
        glfwSwapInterval(1)
        listen()
        glfwGetVideoMode(glfwGetPrimaryMonitor())?.let { receiver.displayHeight = it.height() * if (Computer.kind == Computer.Kind.MAC) 2 else 1 }
        receiver.access.onAsk = { ui.request = it; glfwPostEmptyEvent() }
        receiver.access.onPin = { ui.pin = it; glfwPostEmptyEvent() }
        receiver.access.onNotice = { ui.say(it); glfwPostEmptyEvent() }
        receiver.start()
        lookForUpdates()
        glfwShowWindow(window)
        val renderer = Renderer()
        while (!glfwWindowShouldClose(window)) frame(renderer)
        receiver.close()
        Computer.keepAwake(false)
        glfwDestroyWindow(window); glfwTerminate()
    }

    private fun frame(renderer: Renderer) {
        val showing = ui.showing
        if (showing != wasShowing) started(showing)
        if (ui.request != null && glfwGetWindowAttrib(window, GLFW_ICONIFIED) == GLFW_TRUE) glfwRestoreWindow(window)
        ui.tick()
        val live = receiver.screens.isNotEmpty() || receiver.media.isActive
        val visible = glfwGetWindowAttrib(window, GLFW_ICONIFIED) == GLFW_FALSE
        // Nothing moves on the other pages, so they wait for something to happen instead of drawing on.
        val moving = live || (visible && ui.banner != null && glfwGetWindowAttrib(window, GLFW_FOCUSED) == GLFW_TRUE)
        if (moving && visible) glfwPollEvents() else glfwWaitEventsTimeout(0.25)
        val w = IntArray(1); val h = IntArray(1)
        glfwGetFramebufferSize(window, w, h)
        if (w[0] == 0 || h[0] == 0 || !visible) { receiver.screens.forEach { it.next(System.nanoTime() / 1000)?.close() }; return }
        renderer.begin(w[0], h[0])
        val now = System.nanoTime() / 1000
        val screens = receiver.screens.toList()
        if (screens.isNotEmpty()) {
            ScreenLayout.arrange(screens.size, screens.map { it.aspect }, w[0], h[0]).forEachIndexed { i, t ->
                val s = screens[i]
                s.next(now)?.use { renderer.upload(s, it) }
                renderer.video(s, t.x, t.y, t.width, t.height, s.aspect, s.turns, settings.fill && screens.size == 1)
            }
        } else if (receiver.media.isActive) {
            val m = receiver.media
            m.next(now)?.use { renderer.upload(m, it) }
            renderer.video(m, 0, 0, w[0], h[0], 0f, 0, settings.fill)
        }
        renderer.keepOnly(screens + receiver.media.takeIf { it.isActive })
        ui.banner?.let { b -> if (!showing) renderer.threads(b.x * ui.points, b.y * ui.points, b.width * ui.points, b.height * ui.points) }
        renderer.overlay(ui)
        glfwSwapBuffers(window)
        if (!live && moving) Thread.sleep(15) // the home page does not need every refresh of a fast display
    }

    private fun started(showing: Boolean) {
        wasShowing = showing
        Computer.keepAwake(showing)
        ui.changed = true
        if (showing) {
            glfwRestoreWindow(window); glfwShowWindow(window); glfwFocusWindow(window)
            if (settings.fullScreen && !fullScreen) { toggleFullScreen(); filled = true }
            ui.say("Move the mouse for sound, rotation and more")
        } else if (filled && fullScreen) { toggleFullScreen(); filled = false }
    }

    /** Whether AirCast itself went to full screen, and so should come back. */
    private var filled = false

    private fun listen() {
        var x = 0f; var y = 0f
        fun ratio(): Float { val a = IntArray(1); val b = IntArray(1); glfwGetFramebufferSize(window, a, null as IntArray?); glfwGetWindowSize(window, b, null as IntArray?); return if (b[0] == 0) 1f else a[0].toFloat() / b[0] }
        glfwSetCursorPosCallback(window) { _, px, py ->
            val r = ratio(); x = px.toFloat() * r; y = py.toFloat() * r
            ui.pointer(x, y)
            glfwSetInputMode(window, GLFW_CURSOR, GLFW_CURSOR_NORMAL)
        }
        glfwSetMouseButtonCallback(window) { _, button, action, _ -> if (button == GLFW_MOUSE_BUTTON_LEFT && action == GLFW_PRESS) ui.click() }
        glfwSetScrollCallback(window) { _, _, dy -> ui.wheel(if (dy > 0) 1 else if (dy < 0) -1 else 0) }
        glfwSetCharCallback(window) { _, c -> ui.type(c) }
        glfwSetFramebufferSizeCallback(window) { _, _, _ -> ui.changed = true }
        glfwSetWindowRefreshCallback(window) { ui.changed = true }
        glfwSetKeyCallback(window) { _, key, _, action, _ ->
            if (action == GLFW_RELEASE) return@glfwSetKeyCallback
            if (ui.isEditing) when (key) { GLFW_KEY_ENTER, GLFW_KEY_KP_ENTER -> ui.press(); GLFW_KEY_BACKSPACE -> ui.erase(); GLFW_KEY_ESCAPE -> ui.back() }
            else when (key) {
                GLFW_KEY_DOWN, GLFW_KEY_RIGHT, GLFW_KEY_TAB -> ui.move(1)
                GLFW_KEY_UP, GLFW_KEY_LEFT -> ui.move(-1)
                GLFW_KEY_ENTER, GLFW_KEY_KP_ENTER, GLFW_KEY_SPACE -> ui.press()
                GLFW_KEY_F, GLFW_KEY_F11 -> toggleFullScreen()
                GLFW_KEY_M -> receiver.screens.lastOrNull()?.let { it.mute(!it.muted) }
                GLFW_KEY_ESCAPE -> if (fullScreen && !filled) toggleFullScreen() else ui.back()
            }
        }
    }

    override fun toggleFullScreen() {
        if (!fullScreen) {
            val a = IntArray(1); val b = IntArray(1)
            glfwGetWindowPos(window, a, b); restore[0] = a[0]; restore[1] = b[0]
            glfwGetWindowSize(window, a, b); restore[2] = a[0]; restore[3] = b[0]
            val monitor = monitorOfWindow()
            val mode = glfwGetVideoMode(monitor) ?: return
            glfwSetWindowMonitor(window, monitor, 0, 0, mode.width(), mode.height(), mode.refreshRate())
        } else glfwSetWindowMonitor(window, NULL, restore[0], restore[1].coerceAtLeast(30), restore[2], restore[3], GLFW_DONT_CARE)
        glfwSwapInterval(1)
        fullScreen = !fullScreen
        filled = false
        ui.fullScreen = fullScreen; ui.changed = true
    }

    /** The display that shows most of the window. */
    private fun monitorOfWindow(): Long {
        val x = IntArray(1); val y = IntArray(1); val w = IntArray(1); val h = IntArray(1)
        glfwGetWindowPos(window, x, y); glfwGetWindowSize(window, w, h)
        val all = glfwGetMonitors() ?: return glfwGetPrimaryMonitor()
        return (0 until all.limit()).map { all.get(it) }.maxByOrNull { m ->
            val mx = IntArray(1); val my = IntArray(1); glfwGetMonitorPos(m, mx, my)
            val mode = glfwGetVideoMode(m) ?: return@maxByOrNull 0L
            val across = (minOf(x[0] + w[0], mx[0] + mode.width()) - maxOf(x[0], mx[0])).coerceAtLeast(0)
            val down = (minOf(y[0] + h[0], my[0] + mode.height()) - maxOf(y[0], my[0])).coerceAtLeast(0)
            across.toLong() * down
        } ?: glfwGetPrimaryMonitor()
    }

    override fun openLink(url: String) { Computer.openLink(url) }
    override fun restartReceivers() = receiver.restart()
    override fun copy(text: String) = glfwSetClipboardString(window, text)

    private fun setIcon() {
        val image = ImageIO.read(javaClass.getResource("/icon.png") ?: return)
        val pixels = MemoryUtil.memAlloc(image.width * image.height * 4)
        for (y in 0 until image.height) for (x in 0 until image.width) { val c = image.getRGB(x, y); pixels.put((c shr 16).toByte()).put((c shr 8).toByte()).put(c.toByte()).put((c ushr 24).toByte()) }
        GLFWImage.malloc(1).use { it.width(image.width).height(image.height).pixels(pixels.flip()); glfwSetWindowIcon(window, it) }
        MemoryUtil.memFree(pixels)
    }

    /** Says so when there is a newer version. Installing it is up to the owner of the computer. */
    private fun lookForUpdates() = Thread({
        while (true) {
            if (settings.updates) runCatching {
                val c = URI("https://api.github.com/repos/Jackpison/AirCast/releases/latest").toURL().openConnection().apply { connectTimeout = 10_000; readTimeout = 15_000; setRequestProperty("User-Agent", "AirCast") }
                val v = Release.version(String(c.getInputStream().use { it.readNBytes(1_000_000) }))
                if (v != null && Release.isNewer(v, Computer.version)) { ui.update = v; glfwPostEmptyEvent() }
            }
            Thread.sleep(24 * 3_600_000L)
        }
    }, "AirCast-updates").apply { isDaemon = true }.start()
}
