package com.aircast.desktop

import com.aircast.core.Report
import java.io.OutputStream
import java.io.PrintStream

/** Everything that helps to find a fault on a computer that is not at hand. [Report] takes out what is private. */
object ProblemReport {
    private const val KEPT = 300
    private val messages = ArrayDeque<String>()

    /** Remembers what the program says, which nobody sees in an app without a console. */
    fun listen() {
        System.setErr(PrintStream(Copy(System.err), true))
        System.setOut(PrintStream(Copy(System.out), true))
    }

    private class Copy(private val to: PrintStream) : OutputStream() {
        private val line = java.io.ByteArrayOutputStream()
        @Synchronized override fun write(b: Int) {
            to.write(b)
            if (b == '\n'.code) { keep(line.toString()); line.reset() } else if (line.size() < 400) line.write(b)
        }
        override fun flush() = to.flush()
    }

    internal fun keep(text: String) = synchronized(messages) {
        messages += java.time.LocalTime.now().withNano(0).toString() + " " + text.trimEnd()
        while (messages.size > KEPT) messages.removeFirst()
    }

    fun write(settings: Settings, receiver: Receiver): String = Report.write(listOf(
        Report.Part("AirCast", listOf(
            "${Computer.version}, computer app",
            "${System.getProperty("os.name")} ${System.getProperty("os.version")}, ${System.getProperty("os.arch")}")),
        Report.Part("Receiving", listOf(
            "web page at ${receiver.webAddress ?: "no address: not on a home network"}",
            "not running: ${receiver.problems.joinToString().ifEmpty { "nothing" }}",
            "now: ${receiver.screens.joinToString { it.via }.ifEmpty { "no screens" }}${if (receiver.media.isActive) ", media" else ""}${if (receiver.music != null) ", music" else ""}")),
        Report.Part("Settings", listOf(
            "new devices ${settings.mode}, allowed ${settings.load().size}, resolution ${settings.resolution} on a display of ${receiver.displayHeight} lines, delay ${settings.delayMs} ms, full screen ${settings.fullScreen}")),
        Report.Part("Messages", synchronized(messages) { messages.toList() }),
    ), listOf(settings.name, System.getProperty("user.name").orEmpty()) + settings.load().map { it.name } + receiver.screens.map { it.name })
}
