package com.aircast.app

import com.aircast.app.media.Recordings
import com.aircast.app.media.Subtitles
import com.aircast.core.WebPages
import java.security.SecureRandom

/** Unlocks file transfer in the browser while the matching screen is open on the TV. */
object ShareCode {
    var code: String? = null; private set
    private var wrong = 0

    @Synchronized fun open(): String = "%06d".format(java.util.Locale.US, SecureRandom().nextInt(1_000_000)).also { code = it; wrong = 0 }
    @Synchronized fun close() { code = null }
    @Synchronized fun check(entered: String?): Boolean {
        if (code == null) return false
        if (entered == code) return true
        if (++wrong >= 10) code = null
        return false
    }
}

/** What the browser can reach with that code. */
object SharedFiles : WebPages.Files {
    override fun check(code: String?) = ShareCode.check(code)
    override fun recordings() = Recordings.list()
    override fun saveSubtitle(name: String, data: ByteArray) = Subtitles.save(name, data)
    override fun report() = ProblemReport.write()
}
