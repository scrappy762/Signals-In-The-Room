package com.redonecollective.sitr.domain.license

import java.security.PublicKey

/**
 * Public keys that may sign activation codes (ECDSA P-256, X.509 SubjectPublicKeyInfo, base64).
 * Only public keys belong here. The matching private key stays on the Red One Collective server.
 *
 * PRODUCTION is the key generated on www.redonecollective.com (SITR Admin → Overview & key). Its
 * private half lives only in the site's Wix Secrets Manager as SITR_SIGNING_KEY.
 *
 * DEV is a development key for testing. Remove it from [trusted] and [masterCapable] before the
 * production release so dev and master test codes stop working.
 */
object ActivationKeys {
    const val PRODUCTION = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE+YVajdHxDXwVqpXcZXc6HlSDUeOyJe+GL1NfVPgZLDrL99SBMKg1JKZ51GYTkRTUF8htV1fc4ppVmNfHQX4s/A=="

    const val DEV = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEIvFDwtdBzOq4dK+k/ocGNDv5khxjxGNIyCyxFgOwVzfegK/ee42E8RfDQuOwJBWRcpkCBcGMpwfpybNwf/dVEg=="

    /** Check-in endpoint on the website (Wix HTTP function). See docs/activation.md. */
    const val CHECK_IN_URL = "https://www.redonecollective.com/_functions/sitrCheckIn"

    val trusted: List<PublicKey> by lazy { listOf(PRODUCTION, DEV).map(Activation::publicKey) }

    /**
     * Keys whose any-device master test codes are honoured. Only the DEV key: master codes stop
     * working everywhere as soon as DEV is removed for the production release.
     */
    val masterCapable: List<PublicKey> by lazy { listOf(DEV).map(Activation::publicKey) }
}
