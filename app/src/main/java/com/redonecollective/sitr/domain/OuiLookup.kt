package com.redonecollective.sitr.domain

object OuiLookup {
    fun vendor(mac: String): String? = RadioDb.vendorForMac(mac)
}
