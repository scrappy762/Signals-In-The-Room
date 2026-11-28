package com.redonecollective.sitr.domain.license

import java.security.PublicKey

/**
 * Public keys that may sign activation codes (ECDSA P-256, X.509 SubjectPublicKeyInfo, base64).
 * Only public keys belong here. The matching private key stays on the Red One Collective server.
 *
 * DEV is a development key for testing. Before selling, make a production key with
 * `python3 scripts/sitr_license.py keygen`, add its public key as PRODUCTION, and remove DEV.
 */
object ActivationKeys {
    const val DEV = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEIvFDwtdBzOq4dK+k/ocGNDv5khxjxGNIyCyxFgOwVzfegK/ee42E8RfDQuOwJBWRcpkCBcGMpwfpybNwf/dVEg=="

    /** Check-in endpoint on the website. See docs/activation.md. */
    const val CHECK_IN_URL = "https://www.redonecollective.com/_functions/sitrCheckIn"

    val trusted: List<PublicKey> by lazy { listOf(DEV).map(Activation::publicKey) }

    /**
     * Keys whose any-device master test codes are honoured. Only the DEV key: master codes stop
     * working everywhere as soon as DEV is removed for the production release.
     */
    val masterCapable: List<PublicKey> by lazy { listOf(DEV).map(Activation::publicKey) }
}
