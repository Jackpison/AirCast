package com.aircast.desktop

import org.lwjgl.opengl.GL11.*
import org.lwjgl.opengl.GL12.GL_BGRA
import org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE
import org.lwjgl.opengl.GL12.GL_UNSIGNED_INT_8_8_8_8_REV
import org.lwjgl.opengl.GL13.GL_TEXTURE0
import org.lwjgl.opengl.GL13.glActiveTexture
import org.lwjgl.opengl.GL20.*
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt

/** Draws with OpenGL 2.1, which every supported computer has, the Raspberry Pi included. */
class Renderer {
    private class Planes(val ids: IntArray) { var width = 0; var height = 0; var full = false; var hd = true; var ready = false }

    private val yuv = program(YUV)
    private val flat = program(FLAT)
    private val strands = program(THREADS.replace("COUNT", if (Computer.isSmall) "20" else "64"))
    private val planes = HashMap<Any, Planes>()
    private val overlay = texture()
    private var image: BufferedImage? = null
    private var width = 0
    private var height = 0
    private val began = System.nanoTime()

    fun begin(w: Int, h: Int) {
        width = w; height = h
        glViewport(0, 0, w, h)
        glClearColor(0f, 0f, 0f, 1f); glClear(GL_COLOR_BUFFER_BIT)
        glDisable(GL_BLEND); glDisable(GL_DEPTH_TEST)
    }

    /** Hands a picture to the graphics chip, which turns it into colours and scales it. */
    fun upload(owner: Any, p: Picture) {
        val t = planes.getOrPut(owner) { Planes(IntArray(3) { texture() }) }
        val sized = t.width == p.width && t.height == p.height
        t.width = p.width; t.height = p.height; t.full = p.fullRange; t.hd = p.hd; t.ready = true
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
        for (i in 0..2) {
            val w = if (i == 0) p.width else (p.width + 1) / 2
            val h = if (i == 0) p.height else (p.height + 1) / 2
            glBindTexture(GL_TEXTURE_2D, t.ids[i])
            glPixelStorei(GL_UNPACK_ROW_LENGTH, p.frame.linesize(i))
            val data = p.frame.data(i).address()
            if (sized) nglTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, w, h, GL_LUMINANCE, GL_UNSIGNED_BYTE, data)
            else nglTexImage2D(GL_TEXTURE_2D, 0, GL_LUMINANCE, w, h, 0, GL_LUMINANCE, GL_UNSIGNED_BYTE, data)
        }
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0)
    }

    /** Shows the newest picture of [owner] as large as fits, or cropped to [fill] the area. */
    fun video(owner: Any, x: Int, y: Int, w: Int, h: Int, aspect: Float, turns: Int, fill: Boolean) {
        val t = planes[owner]?.takeIf { it.ready } ?: return
        val a = if (aspect > 0) aspect else t.width.toFloat() / t.height
        var pw = minOf(w.toFloat(), h * a); var ph = pw / a
        if (fill) { val k = maxOf(w / pw, h / ph); pw *= k; ph *= k }
        glUseProgram(yuv)
        for ((i, name) in listOf("y", "u", "v").withIndex()) { glActiveTexture(GL_TEXTURE0 + i); glBindTexture(GL_TEXTURE_2D, t.ids[i]); glUniform1i(glGetUniformLocation(yuv, name), i) }
        glActiveTexture(GL_TEXTURE0)
        glUniform2f(glGetUniformLocation(yuv, "range"), if (t.full) 0f else 16 / 255f, if (t.full) 1f else 255 / 219f)
        val c = if (t.hd) floatArrayOf(1.5748f, -0.1873f, -0.4681f, 1.8556f) else floatArrayOf(1.402f, -0.3441f, -0.7141f, 1.772f)
        val s = if (t.full) 1f else 255 / 224f
        glUniform4f(glGetUniformLocation(yuv, "matrix"), c[0] * s, c[1] * s, c[2] * s, c[3] * s)
        quad(x + (w - pw) / 2, y + (h - ph) / 2, pw, ph, turns)
    }

    fun keepOnly(owners: List<Any?>) {
        if (planes.keys.all { it in owners }) return
        planes.entries.removeAll { (o, p) -> (o !in owners).also { if (it) glDeleteTextures(p.ids) } }
    }

    /** Threads of light flowing from left to right, behind the home page. */
    fun threads(x: Float, y: Float, w: Float, h: Float) {
        glUseProgram(strands)
        glUniform4f(glGetUniformLocation(strands, "area"), x, height - y - h, w, h)
        glUniform1f(glGetUniformLocation(strands, "time"), (System.nanoTime() - began) / 1e9f)
        quad(x, y, w, h, 0)
    }

    fun overlay(ui: Interface) {
        val old = image
        val fresh = old == null || old.width != width || old.height != height
        val i = if (fresh) BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB_PRE).also { image = it } else old!!
        glBindTexture(GL_TEXTURE_2D, overlay)
        if (fresh || ui.changed) {
            ui.paint(i)
            val pixels = (i.raster.dataBuffer as DataBufferInt).data
            glPixelStorei(GL_UNPACK_ALIGNMENT, 4)
            if (fresh) glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_BGRA, GL_UNSIGNED_INT_8_8_8_8_REV, pixels)
            else glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, GL_BGRA, GL_UNSIGNED_INT_8_8_8_8_REV, pixels)
        }
        glUseProgram(flat)
        glUniform1i(glGetUniformLocation(flat, "picture"), 0)
        glEnable(GL_BLEND); glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA) // colours come multiplied by their opacity
        quad(0f, 0f, width.toFloat(), height.toFloat(), 0)
        glDisable(GL_BLEND)
    }

    private fun quad(x: Float, y: Float, w: Float, h: Float, turns: Int) {
        val l = x / width * 2 - 1; val r = (x + w) / width * 2 - 1; val t = 1 - y / height * 2; val b = 1 - (y + h) / height * 2
        val corners = listOf(l to t, r to t, r to b, l to b)
        val places = listOf(0f to 0f, 1f to 0f, 1f to 1f, 0f to 1f)
        glBegin(GL_QUADS)
        for (i in 0..3) { val p = places[(i - turns + 4) % 4]; glTexCoord2f(p.first, p.second); glVertex2f(corners[i].first, corners[i].second) }
        glEnd()
    }

    private fun texture() = glGenTextures().also {
        glBindTexture(GL_TEXTURE_2D, it)
        for (p in listOf(GL_TEXTURE_MIN_FILTER, GL_TEXTURE_MAG_FILTER)) glTexParameteri(GL_TEXTURE_2D, p, GL_LINEAR)
        for (p in listOf(GL_TEXTURE_WRAP_S, GL_TEXTURE_WRAP_T)) glTexParameteri(GL_TEXTURE_2D, p, GL_CLAMP_TO_EDGE)
    }

    private fun program(fragment: String): Int {
        fun shader(type: Int, code: String) = glCreateShader(type).also {
            glShaderSource(it, "#version 120\n$code"); glCompileShader(it)
            check(glGetShaderi(it, GL_COMPILE_STATUS) == GL_TRUE) { "The graphics driver refused a shader: ${glGetShaderInfoLog(it)}" }
        }
        val p = glCreateProgram()
        glAttachShader(p, shader(GL_VERTEX_SHADER, "varying vec2 at; void main() { at = gl_MultiTexCoord0.xy; gl_Position = gl_Vertex; }"))
        glAttachShader(p, shader(GL_FRAGMENT_SHADER, fragment))
        glLinkProgram(p)
        check(glGetProgrami(p, GL_LINK_STATUS) == GL_TRUE) { "The graphics driver refused a program" }
        return p
    }

    private companion object {
        const val YUV = """
            varying vec2 at; uniform sampler2D y, u, v; uniform vec2 range; uniform vec4 matrix;
            void main() {
                float l = (texture2D(y, at).r - range.x) * range.y;
                float b = texture2D(u, at).r - 0.50196; float r = texture2D(v, at).r - 0.50196;
                gl_FragColor = vec4(l + matrix.x * r, l + matrix.y * b + matrix.z * r, l + matrix.w * b, 1.0);
            }"""
        const val FLAT = "varying vec2 at; uniform sampler2D picture; void main() { gl_FragColor = texture2D(picture, at); }"
        const val THREADS = """
            varying vec2 at; uniform vec4 area; uniform float time;
            vec3 gold(float x) { return mix(mix(vec3(.10, .055, .006), vec3(.90, .40, .02), smoothstep(0., .55, x)), vec3(1., .72, .30), smoothstep(.55, 1., x)); }
            void main() {
                float w = 0.5236 * time;
                vec2 p = (gl_FragCoord.xy - area.xy - .5 * area.zw) / area.w * 1.8;
                float px = 1.8 / area.w;
                vec3 c = vec3(.0055);
                for (int i = 0; i < COUNT; i++) {
                    float k = float(i) / float(COUNT - 1);
                    float y = .34 * sin(p.x * 1.35 + w + k * 1.9) * (.35 + .65 * k) + .13 * sin(p.x * 2.9 - w + k * 4.2) + (k - .5) * .22 * sin(p.x * .8 + 1.2);
                    float d = abs(p.y - y);
                    float thin = max(.0016 + .0010 * sin(k * 40.), px * .6);
                    float a = exp(-d * d / (thin * thin)) * .55 * min(1., .0022 / thin) + .0011 / (d + .004) * exp(-9. * d);
                    float g = .35 + .65 * pow(.5 + .5 * sin(p.x * 1.1 + k * 3. - w), 2.);
                    c += gold(.35 + .6 * g * k + .1) * a * g * .42 * 64. / float(COUNT);
                }
                c = min(c, vec3(4.));
                c = (c * (2.51 * c + .03)) / (c * (2.43 * c + .59) + .14);
                c = pow(max(c, 0.), vec3(1. / 2.2));
                c += (fract(sin(dot(gl_FragCoord.xy, vec2(127.1, 311.7))) * 43758.5453) - .5) / 255.;
                gl_FragColor = vec4(c, 1.);
            }"""
    }
}
