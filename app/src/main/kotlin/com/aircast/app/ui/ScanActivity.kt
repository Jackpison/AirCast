@file:Suppress("DEPRECATION") // The old camera API is all this needs, and it works the same on every phone since Android 7.

package com.aircast.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.Camera
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import com.aircast.app.App
import com.aircast.app.send.Tv
import com.aircast.core.Qr
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

/** Reads the code that a TV shows, and hands back its address. Pictures stay in memory and are thrown away at once. */
class ScanActivity : PromptActivity(), SurfaceHolder.Callback, Camera.PreviewCallback {
    private lateinit var preview: SurfaceView
    private lateinit var hint: android.widget.TextView
    private var camera: Camera? = null
    private val reader = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean()
    private var done = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        root.setBackgroundColor(Color.BLACK)
        preview = SurfaceView(this)
        preview.holder.addCallback(this)
        root.addView(preview, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
        hint = ui.text(HINT, 16f, ui.soft)
        val panel = ui.column(ui.display("Scan the code on the TV", 24f), hint, ui.button("Cancel") { finish() }, gap = 12).apply {
            setPadding(ui.dp(24), ui.dp(22), ui.dp(24), ui.dp(26))
            background = ui.box(ui.raised, 24)
        }
        root.addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply { val m = ui.dp(12); setMargins(m, m, m, m) })
        if (!allowed && state == null) requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
    }

    private val allowed get() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(request: Int, permissions: Array<out String>, results: IntArray) {
        if (allowed) open() else { App.instance.say("Without the camera, use Enter address instead."); finish() }
    }

    override fun onResume() { super.onResume(); open() }
    override fun onPause() { super.onPause(); shut() }
    override fun onDestroy() { super.onDestroy(); reader.shutdown() }

    override fun surfaceCreated(h: SurfaceHolder) = open()
    override fun surfaceDestroyed(h: SurfaceHolder) = shut()
    override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    private fun open() {
        if (camera != null || !allowed || preview.holder.surface?.isValid != true) return
        try {
            val id = (0 until Camera.getNumberOfCameras()).firstOrNull { info(it).facing == Camera.CameraInfo.CAMERA_FACING_BACK } ?: 0
            val c = Camera.open(id)
            camera = c
            val turn = (info(id).orientation - turned() + 360) % 360
            c.setDisplayOrientation(turn)
            val p = c.parameters
            // Enough for a code across the room, and still quick to read.
            val size = p.supportedPreviewSizes.filter { it.width <= 1920 }.maxByOrNull { if (it.height <= 1080) it.width * it.height else 0 } ?: p.previewSize
            p.setPreviewSize(size.width, size.height)
            listOf(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE, Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO, Camera.Parameters.FOCUS_MODE_AUTO)
                .firstOrNull { it in p.supportedFocusModes.orEmpty() }?.let { p.focusMode = it }
            c.parameters = p
            c.setPreviewDisplay(preview.holder)
            c.setPreviewCallback(this)
            c.startPreview()
            if (turn % 180 == 0) fill(size.width, size.height) else fill(size.height, size.width)
        } catch (e: Exception) {
            Log.w("AirCast", "The camera did not start", e)
            shut()
            hint.text = "The camera did not start. Another app may be using it. You can also go back and enter the address."
        }
    }

    private fun info(id: Int) = Camera.CameraInfo().also { Camera.getCameraInfo(id, it) }
    private fun turned() = when (windowManager.defaultDisplay.rotation) { Surface.ROTATION_90 -> 90; Surface.ROTATION_180 -> 180; Surface.ROTATION_270 -> 270; else -> 0 }

    /** Covers the screen without stretching the picture. */
    private fun fill(w: Int, h: Int) {
        val by = max(root.width.toFloat() / w, root.height.toFloat() / h)
        if (by > 0) preview.layoutParams = FrameLayout.LayoutParams((w * by).toInt(), (h * by).toInt(), Gravity.CENTER)
    }

    private fun shut() {
        camera?.run { setPreviewCallback(null); runCatching { stopPreview() }; release() }
        camera = null
    }

    override fun onPreviewFrame(data: ByteArray?, c: Camera) {
        if (data == null || done || !busy.compareAndSet(false, true)) return // one at a time: old pictures are of no use
        val size = runCatching { c.parameters.previewSize }.getOrNull() ?: return busy.set(false)
        reader.execute {
            val text = runCatching { Qr.read(data, size.width, size.height) }.getOrNull()
            busy.set(false)
            if (text != null) App.ui { onCode(text) }
        }
    }

    internal fun onCode(text: String) {
        if (done || isFinishing) return
        val a = Tv.scanned(text)
        if (a == null) { hint.text = "That code is not from AirCast. $HINT"; return }
        done = true
        setResult(RESULT_OK, Intent().putExtra(ADDRESS, text))
        finish()
    }

    companion object {
        const val ADDRESS = "address"
        private const val HINT = "On the TV, open AirCast and choose Android phone."
    }
}
