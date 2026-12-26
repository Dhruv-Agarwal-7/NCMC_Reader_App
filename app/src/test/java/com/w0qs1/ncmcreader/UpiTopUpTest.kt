package com.w0qs1.ncmcreader

import com.w0qs1.ncmcreader.data.NcmcCard
import com.w0qs1.ncmcreader.topup.UpiTopUp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class UpiTopUpTest {
    private val card = NcmcCard("test 4242", "2099-10-31", "2025-01-01", "3.1", "English", 1, 0.0)
    private val vpa = "ncmc.4242P" + "0".repeat(19) + "@mairtel"
    private val qr = "upi://pay?ver=01&mode=01&orgId=159753&pa=$vpa&pn=Airtel%20NCMC%20Topup" +
        "&mc=7412&qrMedium=04&QRexpire=2099-10-31T23:59:59+05:30"

    @Test
    fun scanAndManualEntryProduceTheSamePrepaidIntent() {
        val scanned = UpiTopUp.fromQr(qr, card)
        val manual = UpiTopUp.fromVpa(" $vpa ", card)
        assertEquals(vpa, scanned.vpa)
        assertEquals(qr, scanned.baseUri)
        assertEquals("$qr&am=100.00&cu=INR", scanned.paymentUri("100"))
        assertEquals(scanned.baseUri, manual.baseUri)
        assertEquals(qr, UpiTopUp.fromQr(qr.replace("+", "%2B").replace("@", "%40"), card).baseUri)
    }

    @Test
    fun linkNeverReusesAnAmountAndKeepsTheOffset() {
        val scanned = UpiTopUp.fromQr("$qr&am=100.00&cu=INR", card)
        val reloaded = UpiTopUp.fromQr(scanned.baseUri, card)
        assertEquals("$qr&am=48.60&cu=INR", reloaded.paymentUri("48.6"))
        assertEquals("$qr&am=0.05&cu=INR", reloaded.paymentUri("0.05"))
    }

    @Test
    fun otherIssuersDoNotInheritAirtelMetadata() {
        val other = UpiTopUp.fromVpa("test@bank", card)
        assertEquals("upi://pay?pa=test@bank&pn=test%40bank&am=50.00&cu=INR", other.paymentUri("50"))
        assertEquals(other.baseUri, UpiTopUp.fromQr(other.baseUri, card).baseUri)
    }

    @Test
    fun rejectWrongCardAndExpiredLinks() {
        val wrong = card.copy(pan = "test 2424")
        assertThrows(IllegalArgumentException::class.java) { UpiTopUp.fromVpa(vpa, wrong) }
        assertThrows(IllegalArgumentException::class.java) { UpiTopUp.fromQr(qr, wrong) }
        assertThrows(IllegalArgumentException::class.java) { UpiTopUp.fromVpa("ncmc.4242P12@mairtel", card) }
        assertThrows(IllegalArgumentException::class.java) { UpiTopUp.fromVpa("ncmc.424P12@mairtel", card) }
        assertThrows(IllegalArgumentException::class.java) { UpiTopUp.fromQr(qr.replace("2099", "2098"), card) }
        assertThrows(IllegalArgumentException::class.java) {
            UpiTopUp.fromQr(qr.replace("2099", "2001"), card.copy(expiryDate = "2001-10-31"))
        }
    }

    @Test
    fun rejectInvalidOrAmbiguousPaymentTargets() {
        for (link in listOf(
            "https://example.org/?pa=$vpa", "upi://mandate?pa=$vpa", "upi://pay?pn=Test",
            "$qr&PA=wrong@bank", "$qr&cu=USD", "$qr&sign=signed", "$qr&tr=one-time",
            "$qr&url=https://example.org", "$qr#fragment", qr.replace("+05:30", "invalid"),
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
}
