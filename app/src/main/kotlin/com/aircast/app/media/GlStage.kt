package com.aircast.app.media

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Takes decoded pictures and draws them to several places at once: the TV, a recorder, another TV.
 *
 * Plain mirroring never comes through here; the decoder writes directly to the display, which costs
 * nothing. This stage is switched in the first time someone rotates, records or relays.
 */
class GlStage {
    class Output internal constructor(internal val surface: Surface, internal val width: Int, internal val height: Int, internal val timed: Boolean) {
        internal var egl = EGL14.EGL_NO_SURFACE
    }

    private val thread = HandlerThread("AirCast-gl", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)
    private val outputs = ArrayList<Output>()
    private var display = EGL14.EGL_NO_DISPLAY
    private var context = EGL14.EGL_NO_CONTEXT
    private var config: EGLConfig? = null
    private var idle = EGL14.EGL_NO_SURFACE
    private var program = 0
    private var texture = 0
    private var input: SurfaceTexture? = null
    private var inputSurface: Surface? = null
    private var pictureWidth = 16
    private var pictureHeight = 9
    private var quarterTurns = 0
    private var hasPicture = false
    private val textureMatrix = FloatArray(16)
    private val vertexMatrix = FloatArray(16)
    private val quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
        .apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }

    /** Calls back with the surface that the decoder should draw on, or null if GL is unavailable. */
    fun open(width: Int, height: Int, ready: (Surface?) -> Unit) = handler.post {
        pictureWidth = width; pictureHeight = height
        try { setUp() } catch (e: RuntimeException) { Log.e(TAG, "No GL", e) }
        ready(inputSurface)
    }

    fun setPicture(width: Int, height: Int) = handler.post { pictureWidth = width; pictureHeight = height }
    fun setRotation(turns: Int) = handler.post { quarterTurns = turns and 3; redraw() }

    /** Draws the latest picture once more. */
    fun again() = handler.post { redraw() }

    fun add(surface: Surface, width: Int, height: Int, timed: Boolean): Output {
        val o = Output(surface, width, height, timed)
        handler.post {
            if (context === EGL14.EGL_NO_CONTEXT) return@post
            // The decoder may take a moment to let go of the display surface.
            repeat(5) {
                o.egl = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
                if (o.egl != null && o.egl !== EGL14.EGL_NO_SURFACE) { outputs += o; redraw(); return@post }
                EGL14.eglGetError()
                Thread.sleep(40)
            }
            Log.w(TAG, "Could not attach an output")
        }
        return o
    }

    fun remove(o: Output, done: () -> Unit = {}) = handler.post {
        if (outputs.remove(o)) {
            EGL14.eglMakeCurrent(display, idle, idle, context)
            EGL14.eglDestroySurface(display, o.egl)
        }
        done()
    }

    fun close() {
        handler.post {
            if (context !== EGL14.EGL_NO_CONTEXT) {
                EGL14.eglMakeCurrent(display, idle, idle, context)
                outputs.forEach { EGL14.eglDestroySurface(display, it.egl) }
                inputSurface?.release(); input?.release()
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(display, idle)
                EGL14.eglDestroyContext(display, context)
                EGL14.eglReleaseThread()
                context = EGL14.EGL_NO_CONTEXT
            }
            outputs.clear()
            thread.quitSafely()
        }
    }

    private fun setUp() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize" }
        val configs = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        val wanted = intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE)
        check(EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, n, 0) && n[0] > 0) { "eglChooseConfig" }
        config = configs[0]
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        check(context !== EGL14.EGL_NO_CONTEXT) { "eglCreateContext" }
        idle = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, idle, idle, context)) { "eglMakeCurrent" }

        program = GLES20.glCreateProgram()
        for ((type, source) in listOf(GLES20.GL_VERTEX_SHADER to VERTEX, GLES20.GL_FRAGMENT_SHADER to FRAGMENT)) {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] == 1) { GLES20.glGetShaderInfoLog(shader) }
            GLES20.glAttachShader(program, shader)
        }
        GLES20.glLinkProgram(program)
        val names = IntArray(1)
        GLES20.glGenTextures(1, names, 0)
        texture = names[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        for (p in listOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) {
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, p, GLES20.GL_LINEAR)
        }
        for (p in listOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) {
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, p, GLES20.GL_CLAMP_TO_EDGE)
        }
        input = SurfaceTexture(texture).apply {
            setDefaultBufferSize(pictureWidth, pictureHeight)
            setOnFrameAvailableListener({
                EGL14.eglMakeCurrent(display, idle, idle, context)
                it.updateTexImage()
                it.getTransformMatrix(textureMatrix)
                hasPicture = true
                redraw()
            }, handler)
        }
        inputSurface = Surface(input)
    }

    private fun redraw() {
        if (!hasPicture || context === EGL14.EGL_NO_CONTEXT) return
        val now = System.nanoTime()
        val gone = outputs.filterNot { draw(it, now) }
        for (o in gone) {
            outputs -= o
            EGL14.eglMakeCurrent(display, idle, idle, context)
            EGL14.eglDestroySurface(display, o.egl)
        }
    }

    private fun draw(o: Output, now: Long): Boolean {
        if (!EGL14.eglMakeCurrent(display, o.egl, o.egl, context)) return false
        // The display's surface changes size with its view, so ask for the current one.
        val size = IntArray(2)
        EGL14.eglQuerySurface(display, o.egl, EGL14.EGL_WIDTH, size, 0)
        EGL14.eglQuerySurface(display, o.egl, EGL14.EGL_HEIGHT, size, 1)
        val w = if (size[0] > 0) size[0] else o.width
        val h = if (size[1] > 0) size[1] else o.height
        val sideways = quarterTurns % 2 == 1
        val aspect = (if (sideways) pictureHeight.toFloat() / pictureWidth else pictureWidth.toFloat() / pictureHeight)
        val fitW = minOf(w, (h * aspect + 0.5f).toInt())
        val fitH = minOf(h, (w / aspect + 0.5f).toInt())
        GLES20.glViewport(0, 0, w, h)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glViewport((w - fitW) / 2, (h - fitH) / 2, fitW, fitH)
        GLES20.glUseProgram(program)
        Matrix.setRotateM(vertexMatrix, 0, -90f * quarterTurns, 0f, 0f, 1f)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "turn"), 1, false, vertexMatrix, 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "crop"), 1, false, textureMatrix, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        val at = GLES20.glGetAttribLocation(program, "corner")
        GLES20.glEnableVertexAttribArray(at)
        GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        if (o.timed) EGLExt.eglPresentationTimeANDROID(display, o.egl, now)
        else EGL14.eglSwapInterval(display, 0)
        return EGL14.eglSwapBuffers(display, o.egl)
    }

    private companion object {
        const val TAG = "AirCastGl"
        const val VERTEX = """
            attribute vec2 corner; uniform mat4 turn; uniform mat4 crop; varying vec2 at;
            void main() {
                gl_Position = turn * vec4(corner, 0.0, 1.0);
                at = (crop * vec4(corner * 0.5 + 0.5, 0.0, 1.0)).xy;
            }"""
        const val FRAGMENT = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float; varying vec2 at; uniform samplerExternalOES picture;
            void main() { gl_FragColor = texture2D(picture, at); }"""
    }
}
