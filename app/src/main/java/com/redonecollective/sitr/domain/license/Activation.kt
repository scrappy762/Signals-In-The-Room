package com.redonecollective.sitr.domain.license

import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * Yearly activation for the external receivers.
 *
 * A code is issued by the Red One Collective website and signed with a private key only the
 * server holds. The app checks the signature offline with the public keys in [ActivationKeys],
 * so no internet is needed to unlock. A code names one device and an expiry day.
 *
 * Wire format: "SITR1-" + Crockford base32 of (18-byte payload + DER ECDSA P-256 signature).
 * Payload: version(1) · device hash(8) · plan(1) · issued epoch day(2) · expires epoch day(2) · serial(4).
 */
object Activation {
    const val PREFIX = "SITR1"
    const val VERSION: Int = 1
    const val PAYLOAD_LEN = 18
    const val DEVICE_HASH_LEN = 8

    /** Days of grace after expiry before the receivers lock. */
    const val GRACE_DAYS = 30

    /** Days before expiry when the app starts reminding. */
    const val WARN_DAYS = 30

    /** Clock drift tolerated before a backwards clock locks the receivers. */
    const val CLOCK_SLACK_DAYS = 2

    /** Plan 1: external receivers (SDRs and the SITR RX-1). */
    const val PLAN_RECEIVERS = 1

    /**
     * Device hash of a master test code: works on any phone, but only where [status] is called
     * with allowAnyDevice = true, which the app does only for codes signed by a development key
     * (ActivationKeys.masterCapable). Otherwise it is treated as another phone's code.
     */
    val ANY_DEVICE: List<Byte> = List(DEVICE_HASH_LEN) { 0 }

    data class License(
        val deviceHash: List<Byte>,
        val plan: Int,
        val issuedDay: Int,
        val expiresDay: Int,
        val serial: Long,
    )

    enum class State {
        /** No code entered. */
        NONE,
        /** Not a valid, signed SITR code. */
        INVALID,
        /** Signed, but for another phone. */
        OTHER_DEVICE,
        ACTIVE,
        /** Active, expiring within [WARN_DAYS]. */
        EXPIRING,
        /** Expired, inside the grace period: still unlocked. */
        GRACE,
        EXPIRED,
        /** The phone's clock is behind a date it has already seen. */
        CLOCK_BACK,
    }

    data class Status(val state: State, val license: License? = null, val daysLeft: Int = 0) {
        /** Whether the external receivers may be used. */
        val unlocked: Boolean get() = state == State.ACTIVE || state == State.EXPIRING || state == State.GRACE
    }

    // ---------- base32 (Crockford, no padding) ----------

    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    fun base32(bytes: ByteArray): String {
        val out = StringBuilder((bytes.size * 8 + 4) / 5)
        var buffer = 0
        var bits = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xff)
            bits += 8
            while (bits >= 5) {
                out.append(ALPHABET[(buffer shr (bits - 5)) and 31])
                bits -= 5
            }
        }
        if (bits > 0) out.append(ALPHABET[(buffer shl (5 - bits)) and 31])
        return out.toString()
    }

    fun unbase32(text: String): ByteArray? {
        val out = java.io.ByteArrayOutputStream(text.length * 5 / 8)
        var buffer = 0
        var bits = 0
        for (raw in text) {
            val c = when (val u = raw.uppercaseChar()) {
                'O' -> '0'
                'I', 'L' -> '1'
                else -> u
            }
            val v = ALPHABET.indexOf(c)
            if (v < 0) return null
            buffer = (buffer shl 5) or v
            bits += 5
            if (bits >= 8) {
                out.write((buffer shr (bits - 8)) and 0xff)
                bits -= 8
            }
            buffer = buffer and 0xff
        }
        return out.toByteArray()
    }

    // ---------- device code ----------

    fun deviceHash(androidId: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest("sitr-device:$androidId".toByteArray(Charsets.UTF_8)).copyOf(DEVICE_HASH_LEN)

    /** "K7Q2-9XMA-B4D1R": what the customer types on the website. */
    fun deviceCode(hash: ByteArray): String {
        val s = base32(hash)
        return listOf(s.substring(0, 4), s.substring(4, 8), s.substring(8)).joinToString("-")
    }

    fun parseDeviceCode(code: String): ByteArray? {
        val clean = code.filter { it.isLetterOrDigit() }
        if (clean.length != 13) return null
        return unbase32(clean)?.takeIf { it.size == DEVICE_HASH_LEN }
    }

    // ---------- codes ----------

    fun payload(l: License): ByteArray {
        val b = ByteArray(PAYLOAD_LEN)
        b[0] = VERSION.toByte()
        for (i in 0 until DEVICE_HASH_LEN) b[1 + i] = l.deviceHash[i]
        b[9] = l.plan.toByte()
        b[10] = (l.issuedDay ushr 8).toByte(); b[11] = l.issuedDay.toByte()
        b[12] = (l.expiresDay ushr 8).toByte(); b[13] = l.expiresDay.toByte()
        b[14] = (l.serial ushr 24).toByte(); b[15] = (l.serial ushr 16).toByte()
        b[16] = (l.serial ushr 8).toByte(); b[17] = l.serial.toByte()
        return b
    }

    fun parsePayload(b: ByteArray): License? {
        if (b.size != PAYLOAD_LEN || (b[0].toInt() and 0xff) != VERSION) return null
        fun u(i: Int) = b[i].toInt() and 0xff
        return License(
            deviceHash = b.copyOfRange(1, 1 + DEVICE_HASH_LEN).toList(),
            plan = u(9),
            issuedDay = (u(10) shl 8) or u(11),
            expiresDay = (u(12) shl 8) or u(13),
            serial = ((u(14).toLong() shl 24) or (u(15).toLong() shl 16) or (u(16).toLong() shl 8) or u(17).toLong()),
        )
    }

    fun encode(payload: ByteArray, signatureDer: ByteArray): String = "$PREFIX-" + base32(payload + signatureDer)

    /** Payload and signature from a typed, pasted or scanned code. Spaces, dashes and case are ignored. */
    fun decode(code: String): Pair<ByteArray, ByteArray>? {
        val clean = code.trim().uppercase().filter { it.isLetterOrDigit() }
        if (!clean.startsWith(PREFIX)) return null
        val bytes = unbase32(clean.removePrefix(PREFIX)) ?: return null
        if (bytes.size < PAYLOAD_LEN + 8) return null
        return bytes.copyOfRange(0, PAYLOAD_LEN) to bytes.copyOfRange(PAYLOAD_LEN, bytes.size)
    }

    fun publicKey(x509Base64: String): PublicKey =
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(x509Base64)))

    /** The licence inside [code] when one of [keys] signed it, else null. */
    fun verify(code: String, keys: List<PublicKey>): License? {
        val (payload, sig) = decode(code) ?: return null
        val license = parsePayload(payload) ?: return null
        val ok = keys.any { key ->
            runCatching {
                Signature.getInstance("SHA256withECDSA").run {
                    initVerify(key)
                    update(payload)
                    verify(sig)
                }
            }.getOrDefault(false)
        }
        return if (ok) license else null
    }

    /**
     * Where this phone stands. [today] is the phone's epoch day; [lastSeenDay] is the latest day the
     * app has seen, including GPS time, so winding the clock back does not stretch a licence.
     */
    fun status(
        code: String,
        keys: List<PublicKey>,
        ownHash: ByteArray,
        today: Int,
        lastSeenDay: Int,
        allowAnyDevice: Boolean = false,
    ): Status {
        if (code.isBlank()) return Status(State.NONE)
        val lic = verify(code, keys) ?: return Status(State.INVALID)
        if (lic.plan != PLAN_RECEIVERS) return Status(State.INVALID, lic)
        val master = allowAnyDevice && lic.deviceHash == ANY_DEVICE
        if (!master && !lic.deviceHash.toByteArray().contentEquals(ownHash)) return Status(State.OTHER_DEVICE, lic)
        if (today < lastSeenDay - CLOCK_SLACK_DAYS) return Status(State.CLOCK_BACK, lic)
        val day = maxOf(today, lastSeenDay)
        val left = lic.expiresDay - day
        return when {
            left > WARN_DAYS -> Status(State.ACTIVE, lic, left)
            left >= 0 -> Status(State.EXPIRING, lic, left)
            left >= -GRACE_DAYS -> Status(State.GRACE, lic, GRACE_DAYS + left)
            else -> Status(State.EXPIRED, lic, 0)
        }
    }

    /** A renewal reminder to show once; [key] changes with each milestone and each new code. */
    data class Reminder(val key: String, val title: String, val text: String)

    /**
     * The reminder due for [s], if any: 30, 7 and 1 days before expiry, when the grace period starts, and
     * when the receivers lock. The caller shows it when [Reminder.key] differs from the last one shown.
     */
    fun reminderFor(s: Status, dayText: (Int) -> String): Reminder? {
        val lic = s.license ?: return null
        val exp = lic.expiresDay
        val date = dayText(exp)
        return when (s.state) {
            State.EXPIRING -> when {
                s.daysLeft <= 1 -> Reminder("w1:$exp", "SITR subscription ends tomorrow", "Renew at redonecollective.com, then check in. Expires $date.")
                s.daysLeft <= 7 -> Reminder("w7:$exp", "SITR subscription ends in ${s.daysLeft} days", "Renew at redonecollective.com, then check in. Expires $date.")
                else -> Reminder("w30:$exp", "SITR subscription renews soon", "Your external receivers are active until $date. Check in after renewing.")
            }
            State.GRACE -> Reminder("grace:$exp", "SITR subscription expired", "External receivers keep working for ${s.daysLeft} more days. Renew and check in to keep them.")
            State.EXPIRED -> Reminder("expired:$exp", "External receivers locked", "Your SITR subscription ended $date. Renew at redonecollective.com and check in to unlock.")
            else -> null
        }
    }

    /** Days between silent check-ins: weekly while active, daily near and after expiry, never before activation. */
    fun checkInIntervalDays(s: Status): Int? = when (s.state) {
        State.ACTIVE -> 7
        State.EXPIRING, State.GRACE, State.EXPIRED -> 1
        else -> null
    }

    /** One line for Settings and the receiver screens. */
    fun describe(s: Status, dayText: (Int) -> String): String = when (s.state) {
        State.NONE -> "Not activated. External receivers need a yearly subscription."
        State.INVALID -> "That code is not a valid Signals in the Room activation code."
        State.OTHER_DEVICE -> "That code was issued for a different phone."
        State.ACTIVE -> "Active until ${dayText(s.license!!.expiresDay)}."
        State.EXPIRING -> "Active until ${dayText(s.license!!.expiresDay)}: check in within ${s.daysLeft} day${if (s.daysLeft == 1) "" else "s"}."
        State.GRACE -> "Expired ${dayText(s.license!!.expiresDay)}. Grace period: ${s.daysLeft} day${if (s.daysLeft == 1) "" else "s"} left to check in."
        State.EXPIRED -> "Expired ${dayText(s.license!!.expiresDay)}. Check in to unlock the external receivers."
        State.CLOCK_BACK -> "The phone's date is earlier than a date it has already seen. Set the correct date to unlock."
    }
}
