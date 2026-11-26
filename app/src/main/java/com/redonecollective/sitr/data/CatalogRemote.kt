package com.redonecollective.sitr.data

/**
 * Stock catalog download. This app is offline-only: there is no download.
 * Catalog updates arrive as files (Settings → Signatures → Import). The types stay so
 * existing callers compile; [fetch] always reports that it did not reach anything.
 */
object CatalogRemote {
    enum class Reason {
        REACH, TRUST, SERVER, LARGE, EMPTY, OTHER,
    }

    sealed class Fetch {
        data class Ok(val text: String) : Fetch()
        data class Failed(val reason: Reason, val code: Int = 0) : Fetch()
    }

    @Suppress("UNUSED_PARAMETER")
    fun failReason(error: Exception): Reason = Reason.OTHER

    @Suppress("UNUSED_PARAMETER")
    fun fetch(userAgent: String = ""): Fetch = Fetch.Failed(Reason.REACH)
}
