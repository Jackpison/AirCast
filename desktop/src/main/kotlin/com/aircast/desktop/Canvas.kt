package com.aircast.desktop

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.GradientPaint
import java.awt.Graphics2D
import java.awt.Paint
import java.awt.geom.Area
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D

/** Something on the page that can be chosen. */
class Spot(val area: Rectangle2D.Float, val action: () -> Unit)

/** What every page is drawn with: the colours, words, cards and icons that the TV app has too. */
open class Canvas(val g: Graphics2D, val w: Float, val h: Float, private val spots: MutableList<Spot>, private val focus: Int) {
    fun box(x: Float, y: Float, w: Float, h: Float, r: Float) = RoundRectangle2D.Float(x, y, w, h, r * 2, r * 2)
    fun fill(s: java.awt.Shape, c: Color) { g.paint = c; g.fill(s) }

    fun framed(x: Float, y: Float, w: Float, h: Float, r: Float, inside: Color, line: Color, width: Float = 1f) {
        fill(box(x, y, w, h, r), inside)
        g.paint = line; g.stroke = BasicStroke(width); g.draw(box(x + width / 2, y + width / 2, w - width, h - width, r - width / 2))
    }

    fun surface(x: Float, y: Float, w: Float, h: Float, r: Float = 14f) = framed(x, y, w, h, r, CARD, EDGE)

    /** Marks an area as a choice, and paints it in gold while it has the focus. */
    fun choice(x: Float, y: Float, w: Float, h: Float, r: Float, plain: (() -> Unit)?, action: () -> Unit): Boolean {
        val on = focus == spots.size
        spots += Spot(Rectangle2D.Float(x, y, w, h), action)
        if (on) fill(box(x, y, w, h, r), DEEP) else plain?.invoke()
        return on
    }

    /** A card that is a choice. Its words stay as they are, and a gold frame shows the focus. */
    fun card(x: Float, y: Float, w: Float, h: Float, action: () -> Unit) {
        val on = focus == spots.size
        spots += Spot(Rectangle2D.Float(x, y, w, h), action)
        if (on) framed(x, y, w, h, 14f, Color(0x202020), DEEP, 2f) else surface(x, y, w, h)
    }

    /** Gold means that it is on, or the way to begin. */
    fun badge(name: String, x: Float, y: Float, size: Float, golden: Boolean = false) {
        fill(box(x, y, size, size, 10f), if (golden) TINT else HIGH); icon(name, x + size * .24f, y + size * .24f, size * .52f, if (golden) GOLD else SOFT)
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
        val on = focus == spots.size
        spots += Spot(Rectangle2D.Float(x, y, width, 42f), action)
        framed(x, y, width, 42f, 10f, if (main) DEEP else if (on) EDGE else HIGH, if (on) CREAM else if (main) DEEP else EDGE, if (on) 2f else 1f)
        text(label, x + 22, y + 27, 16f, if (main) INK else CREAM, bold = true)
        return width
    }

    /** The logo, with the shapes and colours of assets/logo.py. */
    fun mark(x: Float, y: Float, size: Float) {
        val s = size / 84.0
        val old = g.transform
        g.translate(x - 8 * s, y - 11 * s); g.scale(s, s)
        g.stroke = BasicStroke(4.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        fun side(paint: Paint, vararg p: Float) = Path2D.Float().apply { moveTo(p[0], p[1]); for (i in 2 until p.size step 2) lineTo(p[i], p[i + 1]); closePath() }.let { g.paint = paint; g.fill(it); g.draw(it) }
        side(GradientPaint(50f, 42f, Color(0x8A5600), 80f, 62f, Color(0xF9BE1E)), 56f, 15f, 59.5f, 15f, 88.5f, 85f, 68.5f, 85f, 46f, 32f)
        side(GradientPaint(40f, 12f, Color.WHITE, 20f, 88f, Color(0xE9E4D6)), 39.5f, 15f, 59f, 15f, 31f, 85f, 11.5f, 85f)
        g.transform = old
    }

    fun icon(name: String, x: Float, y: Float, s: Float, c: Color) {
        g.paint = c; g.stroke = BasicStroke(s * 0.085f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        fun line(vararg v: Float) = Path2D.Float().apply { moveTo(x + v[0] * s, y + v[1] * s); for (i in 2 until v.size step 2) lineTo(x + v[i] * s, y + v[i + 1] * s) }.let(g::draw)
        fun rect(a: Float, b: Float, w: Float, h: Float, r: Float) = g.draw(box(x + a * s, y + b * s, w * s, h * s, r * s))
        when (name) {
            "android" -> { g.draw(java.awt.geom.Arc2D.Float(x + .12f * s, y + .22f * s, .76f * s, .9f * s, 0f, 180f, java.awt.geom.Arc2D.CHORD)); line(.28f, .1f, .36f, .28f); line(.72f, .1f, .64f, .28f); fill(box(x + .33f * s, y + .46f * s, .08f * s, .08f * s, .04f * s), c); fill(box(x + .59f * s, y + .46f * s, .08f * s, .08f * s, .04f * s), c) }
            "HOME" -> { line(.08f, .5f, .5f, .1f, .92f, .5f); line(.2f, .42f, .2f, .9f, .8f, .9f, .8f, .42f) }
            "HELP" -> { g.draw(java.awt.geom.Ellipse2D.Float(x + .06f * s, y + .06f * s, .88f * s, .88f * s)); line(.36f, .4f, .4f, .29f, .5f, .25f, .61f, .3f, .64f, .4f, .58f, .48f, .5f, .54f, .5f, .6f); fill(box(x + .45f * s, y + .69f * s, .1f * s, .1f * s, .05f * s), c) }
            "FEATURES" -> for (a in 0..1) for (b in 0..1) rect(.08f + a * .47f, .08f + b * .47f, .36f, .36f, .08f)
            "DEVICES" -> { rect(.04f, .16f, .66f, .48f, .06f); line(.2f, .82f, .5f, .82f); fill(box(x + .6f * s, y + .36f * s, .38f * s, .56f * s, .08f * s), GROUND); g.paint = c; rect(.64f, .4f, .3f, .5f, .07f) }
            "MEDIA", "film" -> { rect(.06f, .14f, .88f, .72f, .14f); line(.41f, .37f, .41f, .63f, .63f, .5f, .41f, .37f) }
            "RECORDINGS" -> { g.draw(java.awt.geom.Ellipse2D.Float(x + .06f * s, y + .06f * s, .88f * s, .88f * s)); fill(java.awt.geom.Ellipse2D.Float(x + .3f * s, y + .3f * s, .4f * s, .4f * s), c) }
            "stop" -> fill(box(x + .2f * s, y + .2f * s, .6f * s, .6f * s, .08f * s), c)
            "lock" -> { rect(.16f, .44f, .68f, .48f, .08f); line(.3f, .44f, .3f, .26f, .4f, .12f, .6f, .12f, .7f, .26f, .7f, .44f) }
            "bolt" -> line(.56f, .06f, .2f, .56f, .48f, .56f, .42f, .94f, .8f, .42f, .52f, .42f, .56f, .06f)
            "image" -> { rect(.06f, .14f, .88f, .72f, .08f); line(.12f, .76f, .36f, .46f, .54f, .66f, .66f, .54f, .88f, .76f); fill(box(x + .62f * s, y + .26f * s, .14f * s, .14f * s, .07f * s), c) }
            "music" -> { line(.36f, .78f, .36f, .18f, .82f, .1f, .82f, .68f); for ((a, b) in listOf(.14f to .68f, .6f to .58f)) fill(java.awt.geom.Ellipse2D.Float(x + a * s, y + b * s, .24f * s, .2f * s), c) }
            "update" -> { line(.5f, .08f, .5f, .62f); line(.28f, .42f, .5f, .64f, .72f, .42f); line(.1f, .9f, .9f, .9f) }
            "back" -> { line(.44f, .2f, .14f, .5f, .44f, .8f); line(.86f, .2f, .56f, .5f, .86f, .8f) }
            "forward" -> { line(.14f, .2f, .44f, .5f, .14f, .8f); line(.56f, .2f, .86f, .5f, .56f, .8f) }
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

    /** A list that has nothing in it yet: a picture in fading rings, and what to do about it. */
    fun empty(icon: String, name: String, detail: String, y: Float) {
        val middle = 248 + (w - 288) / 2
        val top = y + maxOf(0f, (h - y - 330) / 2)
        g.stroke = BasicStroke(1.5f)
        for (i in 0..2) { val r = 44f + i * 17; g.paint = Color(245, 183, 10, 96 - i * 32); g.draw(java.awt.geom.Ellipse2D.Float(middle - r, top + 84 - r, r * 2, r * 2)) }
        fill(java.awt.geom.Ellipse2D.Float(middle - 36, top + 48, 72f, 72f), CHOSEN)
        icon(icon, middle - 17, top + 67, 34f, GOLD)
        middle(name, top + 206, 24f, face = HEADING, centre = middle)
        middle(detail, top + 236, 15f, MUTED, centre = middle)
    }

    fun toggle(x: Float, y: Float, on: Boolean) {
        fill(box(x, y, 42f, 24f, 12f), if (on) DEEP else Color(0x333333))
        fill(box(x + if (on) 22 else 4, y + 4, 16f, 16f, 8f), if (on) INK else MUTED)
    }

    companion object {
        // The colours of the TV app: app/src/main/res/values/colors.xml
        val GROUND = Color(0x0A0A0A)
        val CARD = Color(0x171717)
        val EDGE = Color(0x2A2A2A)
        val HIGH = Color(0x222222)
        val CREAM = Color(0xFFFFFF)
        val SOFT = Color(0xD6D1CA)
        val MUTED = Color(0xA39D96)
        val GOLD = Color(0xFBBF24)
        val DEEP = Color(0xF5B70A)
        val TINT = Color(245, 183, 10, 31)
        val CHOSEN = Color(0x2A2312)
        val INK = Color(0x1A1405)
        val GOOD = Color(0x4ADE80)
        val DANGER = Color(0xF87171)
        val HEADING: Font = Canvas::class.java.getResourceAsStream("/bricolage-bold.ttf")!!.use { Font.createFont(Font.TRUETYPE_FONT, it) }
        val BODY = Font(when (Computer.kind) { Computer.Kind.WINDOWS -> "Segoe UI"; Computer.Kind.MAC -> "Helvetica Neue"; Computer.Kind.LINUX -> "Noto Sans" }, Font.PLAIN, 16)
    }
}
