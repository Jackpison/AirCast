package com.aircast.app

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
