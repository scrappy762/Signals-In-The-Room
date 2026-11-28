package com.redonecollective.sitr.domain.license

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

class ActivationTest {

    /** Issued by scripts/sitr_license.py with the DEV key, for device "test-android-id", 2026-11-26 + 365 days, serial 4242. */
    private val pythonCode =
        "SITR1-05769QV1QBWKBRR1A4QN570000894C2608GG1F74468RBJ3E3CY6XWVGCTT2XAE4H9TX5E92PX92MK38XMQTRB3Q08GG1JGNBBY558NQ7YBKNMCQFCV6KFAR8TEHZX238YAR1CYP0ACYJQEE"
    private val issuedDay = 20783
    private val ownHash = Activation.deviceHash("test-android-id")
    private val devKeys = listOf(Activation.publicKey(ActivationKeys.DEV))

    private fun keyPair() = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    private fun sign(key: PrivateKey, lic: Activation.License): String {
        val payload = Activation.payload(lic)
        val sig = Signature.getInstance("SHA256withECDSA").run { initSign(key); update(payload); sign() }
        return Activation.encode(payload, sig)
    }

    @Test
    fun base32RoundTripsAnyLength() {
        val rnd = java.util.Random(3)
        for (n in 0..40) {
            val b = ByteArray(n).also(rnd::nextBytes)
            assertTrue(b.contentEquals(Activation.unbase32(Activation.base32(b))))
        }
        assertNull(Activation.unbase32("ABC!"))
    }

    @Test
    fun deviceCodeIsGroupedAndParsesBack() {
        val code = Activation.deviceCode(ownHash)
        assertEquals("9SJD-YRDT-Z4TY6", code)
        assertTrue(ownHash.contentEquals(Activation.parseDeviceCode(code)))
        assertTrue(ownHash.contentEquals(Activation.parseDeviceCode(code.lowercase().replace("-", " "))))
        assertNull(Activation.parseDeviceCode("1234"))
    }

    @Test
    fun codeFromThePythonIssuerVerifiesInTheApp() {
        val lic = Activation.verify(pythonCode, devKeys)
        assertNotNull(lic)
        lic!!
        assertEquals(issuedDay, lic.issuedDay)
        assertEquals(issuedDay + 365, lic.expiresDay)
        assertEquals(4242L, lic.serial)
        assertEquals(Activation.PLAN_RECEIVERS, lic.plan)
        assertTrue(lic.deviceHash.toByteArray().contentEquals(ownHash))
    }

    /** Signed by the Wix backend code (website/wix/backend/sitrLicense.js) with the DEV key, serial 777. */
    private val websiteCode =
        "SITR1-05769QV1QBWKBRR1A4QN5700001GJC2408G4FW5ASB4VTVD58WH6P4ZKZ4B3M6P2P3FGRESXMH2D0NWXH6B4640241RR9R504RV3KJCG1CHSSGYJ9DRG709TE7BAS7S9Y218Q18G6GE9P"

    @Test
    fun codeFromTheWebsiteBackendVerifiesInTheApp() {
        val lic = Activation.verify(websiteCode, devKeys)!!
        assertEquals(777L, lic.serial)
        assertEquals(issuedDay + 365, lic.expiresDay)
        assertEquals(Activation.State.ACTIVE, Activation.status(websiteCode, devKeys, ownHash, issuedDay, issuedDay).state)
    }

    @Test
    fun typingVariationsStillVerify() {
        val messy = "  " + pythonCode.lowercase().chunked(5).joinToString(" ") + "\n"
        assertNotNull(Activation.verify(messy, devKeys))
    }

    @Test
    fun oneChangedCharacterFails() {
        val i = 30
        val swapped = pythonCode.substring(0, i) + (if (pythonCode[i] == 'A') 'B' else 'A') + pythonCode.substring(i + 1)
        assertNull(Activation.verify(swapped, devKeys))
    }

    @Test
    fun aCodeSignedByAnotherKeyFails() {
        val other = keyPair()
        val lic = Activation.License(ownHash.toList(), Activation.PLAN_RECEIVERS, issuedDay, issuedDay + 365, 1)
        assertNull(Activation.verify(sign(other.private, lic), devKeys))
        assertNotNull(Activation.verify(sign(other.private, lic), listOf(other.public)))
    }

    @Test
    fun statusThroughTheYear() {
        fun st(today: Int, lastSeen: Int = today) = Activation.status(pythonCode, devKeys, ownHash, today, lastSeen)
        val exp = issuedDay + 365
        assertEquals(Activation.State.ACTIVE, st(issuedDay).state)
        assertEquals(365, st(issuedDay).daysLeft)
        assertEquals(Activation.State.EXPIRING, st(exp - 10).state)
        assertEquals(10, st(exp - 10).daysLeft)
        assertEquals(Activation.State.EXPIRING, st(exp).state)
        assertEquals(Activation.State.GRACE, st(exp + 1).state)
        assertTrue(st(exp + 1).unlocked)
        assertEquals(Activation.State.GRACE, st(exp + Activation.GRACE_DAYS).state)
        assertEquals(Activation.State.EXPIRED, st(exp + Activation.GRACE_DAYS + 1).state)
        assertFalse(st(exp + Activation.GRACE_DAYS + 1).unlocked)
    }

    @Test
    fun windingTheClockBackLocks() {
        val exp = issuedDay + 365
        val s = Activation.status(pythonCode, devKeys, ownHash, today = issuedDay + 100, lastSeenDay = exp + 60)
        assertEquals(Activation.State.CLOCK_BACK, s.state)
        assertFalse(s.unlocked)
        // A day or two of drift is fine, and the later date counts.
        val ok = Activation.status(pythonCode, devKeys, ownHash, today = exp - 41, lastSeenDay = exp - 40)
        assertEquals(Activation.State.ACTIVE, ok.state)
        assertEquals(40, ok.daysLeft)
    }

    @Test
    fun otherPhoneBlankAndGarbage() {
        val other = Activation.deviceHash("another-phone")
        assertEquals(Activation.State.OTHER_DEVICE, Activation.status(pythonCode, devKeys, other, issuedDay, issuedDay).state)
        assertEquals(Activation.State.NONE, Activation.status("  ", devKeys, ownHash, issuedDay, issuedDay).state)
        assertEquals(Activation.State.INVALID, Activation.status("hello", devKeys, ownHash, issuedDay, issuedDay).state)
        assertEquals(Activation.State.INVALID, Activation.status("SITR1-ZZZZ", devKeys, ownHash, issuedDay, issuedDay).state)
    }

    @Test
    fun masterCodeWorksOnAnyPhoneOnlyWhenAllowed() {
        val k = keyPair()
        val master = sign(k.private, Activation.License(Activation.ANY_DEVICE, Activation.PLAN_RECEIVERS, issuedDay, issuedDay + 400, 1))
        val phone = Activation.deviceHash("whatever-phone")
        val keys = listOf(k.public)
        assertEquals(Activation.State.ACTIVE, Activation.status(master, keys, phone, issuedDay, issuedDay, allowAnyDevice = true).state)
        assertEquals(Activation.State.OTHER_DEVICE, Activation.status(master, keys, phone, issuedDay, issuedDay).state)
        // A normal code is still tied to its phone even when master codes are allowed.
        assertEquals(Activation.State.OTHER_DEVICE, Activation.status(pythonCode, devKeys, phone, issuedDay, issuedDay, allowAnyDevice = true).state)
    }

    /** The master test code handed out for testing: DEV key, any device, 2026-11-26 to 2027-12-31. */
    private val masterCode =
        "SITR1-0400000000000001A4QN5FR000004C2608GG1YNYM8AMRKN81A35Q7A4SPB4PBS8BHHFFHPPAR6S8Q1CW5PWA20N08GG1TVXKMGXPVMS0AQKA6AKT03ED1CPAZBWY8NYMKD37PBD43CD5W13"

    @Test
    fun issuedMasterCodeUnlocksAnyPhoneThroughEndOf2027() {
        val allow = Activation.verify(masterCode, ActivationKeys.masterCapable) != null
        assertTrue(allow)
        val lic = Activation.verify(masterCode, ActivationKeys.trusted)!!
        assertEquals(Activation.ANY_DEVICE, lic.deviceHash)
        assertEquals(java.time.LocalDate.of(2027, 12, 31).toEpochDay().toInt(), lic.expiresDay)
        for (id in listOf("phone-a", "tablet-b", "unknown-device")) {
            val s = Activation.status(masterCode, ActivationKeys.trusted, Activation.deviceHash(id), issuedDay, issuedDay, allowAnyDevice = allow)
            assertEquals(Activation.State.ACTIVE, s.state)
        }
        val nearEnd = java.time.LocalDate.of(2027, 12, 20).toEpochDay().toInt()
        assertEquals(Activation.State.EXPIRING, Activation.status(masterCode, ActivationKeys.trusted, ownHash, nearEnd, nearEnd, allowAnyDevice = allow).state)
    }

    @Test
    fun remindersAtEachMilestoneWithKeysThatChange() {
        fun st(day: Int) = Activation.status(pythonCode, devKeys, ownHash, day, day)
        val exp = issuedDay + 365
        val day = { d: Int -> "D$d" }
        assertNull(Activation.reminderFor(st(issuedDay), day))
        val k30 = Activation.reminderFor(st(exp - 30), day)!!.key
        val k20 = Activation.reminderFor(st(exp - 20), day)!!.key
        val k7 = Activation.reminderFor(st(exp - 7), day)!!.key
        val k1 = Activation.reminderFor(st(exp - 1), day)!!.key
        val kGrace = Activation.reminderFor(st(exp + 3), day)!!.key
        val kLocked = Activation.reminderFor(st(exp + Activation.GRACE_DAYS + 1), day)!!.key
        assertEquals(k30, k20) // same milestone: shown once
        assertEquals(5, setOf(k30, k7, k1, kGrace, kLocked).size)
        assertTrue(k30.endsWith(":$exp"))
        assertNull(Activation.reminderFor(Activation.Status(Activation.State.NONE), day))
    }

    @Test
    fun checkInIntervals() {
        assertEquals(7, Activation.checkInIntervalDays(Activation.Status(Activation.State.ACTIVE)))
        assertEquals(1, Activation.checkInIntervalDays(Activation.Status(Activation.State.EXPIRING)))
        assertEquals(1, Activation.checkInIntervalDays(Activation.Status(Activation.State.EXPIRED)))
        assertNull(Activation.checkInIntervalDays(Activation.Status(Activation.State.NONE)))
        assertNull(Activation.checkInIntervalDays(Activation.Status(Activation.State.OTHER_DEVICE)))
    }

    @Test
    fun describeCoversEveryState() {
        for (state in Activation.State.entries) {
            val lic = Activation.License(ownHash.toList(), 1, issuedDay, issuedDay + 365, 1)
            val text = Activation.describe(Activation.Status(state, lic, 5)) { "day $it" }
            assertTrue(text.isNotBlank())
        }
    }
}
