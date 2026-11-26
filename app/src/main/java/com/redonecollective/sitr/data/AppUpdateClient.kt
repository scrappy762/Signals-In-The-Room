package com.redonecollective.sitr.data

import java.io.File

/**
 * App updates. This app is offline-only and never downloads builds. New versions are
 * installed by hand from an APK file. Both calls always return null.
 */
object AppUpdateClient {
    const val ENABLED = false

    @Suppress("UNUSED_PARAMETER")
    fun fetchNote(userAgent: String = ""): String? = null

    @Suppress("UNUSED_PARAMETER")
    fun downloadApk(
        cacheDir: File,
        userAgent: String = "",
        running: () -> Boolean = { true },
    ): File? = null
}
