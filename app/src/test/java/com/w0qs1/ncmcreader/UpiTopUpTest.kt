package com.w0qs1.ncmcreader

import com.w0qs1.ncmcreader.data.NcmcCard
import com.w0qs1.ncmcreader.topup.UpiTopUp
import org.junit.Assert
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Test

class UpiTopUpTest {
    private val card = NcmcCard("test 4242", "2099-10-31", "2025-01-01", "3.1", "English", 1, 0.0)
    private val vpa = "ncmc.4242P" + "0".repeat(19) + "@mairtel"
    private val expectedBaseUri = "upi://pay?pa=$vpa"
    private val qr = "upi://pay?ver=01&mode=01&orgId=159753&pa=$vpa&pn=Airtel%20NCMC%20Topup" +
        "&mc=7412&qrMedium=04&QRexpire=2099-10-31T23:59:59+05:30"

    @Test
    fun scanAndManualEntryProduceTheSamePrepaidIntent() {
        val scanned = UpiTopUp.fromQr(qr, card)
        val manual = UpiTopUp.fromVpa(" $vpa ", card)
        assertEquals(vpa, scanned.vpa)
        assertEquals(expectedBaseUri, scanned.baseUri)
        assertEquals("$expectedBaseUri&am=100.00&cu=INR", scanned.paymentUri("100"))
        assertEquals(scanned.baseUri, manual.baseUri)
        assertEquals(expectedBaseUri, UpiTopUp.fromQr(qr.replace("+", "%2B").replace("@", "%40"), card).baseUri)
    }

    @Test
    fun linkNeverReusesAnAmountAndKeepsTheOffset() {
        val scanned = UpiTopUp.fromQr("$qr&am=100.00&cu=INR", card)
        val reloaded = UpiTopUp.fromQr(scanned.baseUri, card)
        assertEquals("$expectedBaseUri&am=48.60&cu=INR", reloaded.paymentUri("48.6"))
        assertEquals("$expectedBaseUri&am=0.05&cu=INR", reloaded.paymentUri("0.05"))
    }

    @Test
    fun otherIssuersDoNotInheritAirtelMetadata() {
        val other = UpiTopUp.fromVpa("test@bank", card)
        val bankUri = "upi://pay?pa=test@bank"
        assertEquals("$bankUri&am=50.00&cu=INR", other.paymentUri("50"))
        assertEquals(other.baseUri, UpiTopUp.fromQr(other.baseUri, card).baseUri)
    }

    @Test
    fun scanPinelabsUriQrWithSpaces() {
        val pinelabsVpa = "ncmc.4242p0123456789@pinelabs"
        val inputQr = "upi://pay?ver=01&mode=01&orgId=188847&pa=$pinelabsVpa&pn=PineLabs NCMC Topup&mc=7412&qrMedium=04"
        val expectedUri = "upi://pay?pa=$pinelabsVpa"
        val scanned = UpiTopUp.fromQr(inputQr, card)
        assertEquals(pinelabsVpa, scanned.vpa)
        assertEquals(expectedUri, scanned.baseUri)
        assertEquals("$expectedUri&am=100.00&cu=INR", scanned.paymentUri("100"))
    }

    @Test
    fun wrongCardPanProducesWarningInsteadOfRejection() {
        val wrong = card.copy(pan = "test 2424")
        assertNotNull(UpiTopUp.fromVpa(vpa, wrong))
        assertNotNull(UpiTopUp.fromQr(qr, wrong))
    }

    @Test
    fun rejectExpiredLinks() {
        assertThrows(IllegalArgumentException::class.java) { UpiTopUp.fromQr(qr.replace("2099", "2098"), card) }
        assertThrows(IllegalArgumentException::class.java) {
            UpiTopUp.fromQr(qr.replace("2099", "2001"), card.copy(expiryDate = "2001-10-31"))
        }
    }

    @Test
    fun rejectInvalidOrAmbiguousPaymentTargets() {
        for (link in listOf(
            "https://example.org/?pa=$vpa", "upi://mandate?pa=$vpa", "upi://pay?pn=Test",
            "$qr#fragment", qr.replace("+05:30", "invalid"),
            "upi://pay?pa=test%40bank%26pa%3Dwrong%40bank"
        )) {
            assertThrows(IllegalArgumentException::class.java) { UpiTopUp.fromQr(link, card) }
        }
        for (id in listOf("", "@bank", "missing", "two@@bank", "test@bank&am=20", "te st@bank")) {
            assertThrows(IllegalArgumentException::class.java) { UpiTopUp.fromVpa(id, card) }
        }
    }

    @Test
    fun rejectInvalidAmountsWithoutRounding() {
        val payee = UpiTopUp.fromQr(qr, card)
        for (value in listOf("", "0", "0.00", "-1", "3.145", "5e3", "1,000", "1&pa=wrong@bank")) {
            assertThrows(IllegalArgumentException::class.java) { payee.paymentUri(value) }
        }
    }

    @Test
    fun testIsUpiCode() {
        Assert.assertTrue(UpiTopUp.isUpiCode("upi://pay?pa=test@bank"))
        Assert.assertTrue(UpiTopUp.isUpiCode("test@bank"))
        Assert.assertFalse(UpiTopUp.isUpiCode("https://example.com"))
        Assert.assertFalse(UpiTopUp.isUpiCode("random text"))
    }

    @Test
    fun testHasPanMismatch() {
        val matchingAirtel = UpiTopUp.fromVpa(vpa, card)
        Assert.assertFalse(matchingAirtel.hasPanMismatch(card))

        val mismatchAirtel = UpiTopUp.fromVpa(vpa, card.copy(pan = "test 2424"))
        Assert.assertTrue(mismatchAirtel.hasPanMismatch(card.copy(pan = "test 2424")))

        val pinelabsVpa = "ncmc.4242p0123456789@pinelabs"
        val matchingPine = UpiTopUp.fromVpa(pinelabsVpa, card)
        Assert.assertFalse(matchingPine.hasPanMismatch(card))

        val mismatchPine = UpiTopUp.fromVpa(pinelabsVpa, card.copy(pan = "test 2424"))
        Assert.assertTrue(mismatchPine.hasPanMismatch(card.copy(pan = "test 2424")))

        val otherVpa = UpiTopUp.fromVpa("test@bank", card)
        Assert.assertFalse(otherVpa.hasPanMismatch(card))
        Assert.assertFalse(otherVpa.hasPanMismatch(card.copy(pan = "test 2424")))
    }
}
