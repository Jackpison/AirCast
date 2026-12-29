package com.aircast.core

/** The AirPlay library in native/. Android and computers use the same one. */
object AirPlayNative {
    private var loaded = false

    /** Has to come before anything else. [path] is for computers, where the library is not part of an installed app. */
    @Synchronized fun load(path: String? = null) {
        if (loaded) return
        if (path == null) System.loadLibrary("aircast") else System.load(path)
        loaded = true
    }

    /** Called from the library's own threads. Text arrives as UTF-8 bytes. */
    interface Listener {
        fun video(data: ByteArray, ptsUs: Long, h265: Boolean)
        fun videoSize(width: Int, height: Int, h265: Boolean)
        fun videoPaused(paused: Boolean)
        fun audioFormat(ct: Int, samplesPerFrame: Int, withScreen: Boolean)
        fun audio(data: ByteArray, ptsUs: Long, ct: Int)
        fun audioFlush()
        fun volume(gain: Float)
        fun metadata(dmap: ByteArray)
        fun coverArt(image: ByteArray)
        fun progress(position: Double, duration: Double)
        fun clientRequest(id: ByteArray, model: ByteArray, name: ByteArray): Boolean
        fun clientPaired(id: ByteArray, publicKey: ByteArray, name: ByteArray)
        fun clientKnown(publicKey: ByteArray): Boolean
        fun showPin(pin: ByteArray)
        fun mirrorStopped()
        fun allDisconnected()
        fun playUrl(url: ByteArray, start: Float)
        fun seek(position: Float)
        fun rate(rate: Float)
        fun stopUrl()
        fun playbackInfo(out: DoubleArray)
    }

    /** [address] is this device's IPv4 address on the home network. Returns the port, or a negative error code. */
    external fun start(listener: Listener, name: ByteArray, deviceId: ByteArray, keyFile: String, width: Int, height: Int,
                       fps: Int, h265: Boolean, videoCast: Boolean, requirePin: Boolean, port: Int, languages: String, address: ByteArray): Int
    external fun stop()
    external fun disconnectClients()
}
