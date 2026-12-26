package com.w0qs1.ncmcreader.topup

import com.w0qs1.ncmcreader.data.NcmcCard
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** A reusable payment address. Never save a transaction amount or launch a scanned URI directly. */
internal class UpiTopUp private constructor(
    val vpa: String,
    val baseUri: String,
    private val expiresAt: Instant?
) {
    fun paymentUri(amount: String): String {
        require(expiresAt == null || Instant.now() < expiresAt) { "This top-up link has expired." }
        val value = amount.trim()
        require(AMOUNT.matches(value) && value.toBigDecimal().signum() > 0) {
            "Enter a positive amount with up to two decimal places."
        }
        return "$baseUri&am=${value.toBigDecimal().setScale(2).toPlainString()}&cu=INR"
    }

    companion object {
        private val AMOUNT = Regex("""[0-9]{1,8}(\.[0-9]{1,2})?""")
        private val VPA = Regex("""[A-Za-z0-9][A-Za-z0-9._-]{1,254}@[A-Za-z0-9][A-Za-z0-9.-]{1,62}""")
        private val AIRTEL = Regex("""ncmc\.([0-9]{4})([a-z])([0-9]+)@mairtel""", RegexOption.IGNORE_CASE)
        private val IST = ZoneOffset.ofHoursMinutes(5, 30)
        private val QR_FIELDS = setOf("ver", "mode", "orgid", "pa", "pn", "mc", "qrmedium", "qrexpire", "am", "cu")

        fun fromVpa(input: String, card: NcmcCard): UpiTopUp = build(input.trim(), card, null)

        fun fromQr(input: String, card: NcmcCard): UpiTopUp {
            val invalid = "Scan the UPI top-up QR on the card."
            require(input.length <= 2048) { invalid }
            val uri = runCatching { URI(input.trim()) }.getOrNull()
            require(uri != null && uri.scheme.equals("upi", true) && uri.rawAuthority.equals("pay", true) &&
                uri.rawPath.isNullOrEmpty() && uri.rawFragment == null && !uri.rawQuery.isNullOrBlank()) { invalid }

            val fields = mutableMapOf<String, String>()
            for (part in uri.rawQuery.split('&')) {
                val key = part.substringBefore('=').lowercase()
                require(key in QR_FIELDS && key !in fields && '=' in part) {
                    "Use a reusable card QR without transaction-specific fields."
                }
                // Preserve the literal + in the printed QR's time zone.
                val raw = part.substringAfter('=')
                fields[key] = URLDecoder.decode(if (key == "qrexpire") raw.replace("+", "%2B") else raw, "UTF-8")
            }
            require((fields["cu"] ?: "INR") == "INR" && (fields["mode"] ?: "01") == "01") { invalid }
            return build(fields["pa"].orEmpty(), card, fields)
        }

        private fun build(vpa: String, card: NcmcCard, qr: Map<String, String>?): UpiTopUp {
            require(VPA.matches(vpa)) { "Enter the complete UPI ID printed on the card." }
            val airtel = AIRTEL.matchEntire(vpa)?.groupValues
            val cardExpiry = runCatching { LocalDate.parse(card.expiryDate) }.getOrNull()
            if (vpa.startsWith("ncmc.", true) && vpa.endsWith("@mairtel", true)) {
                require(airtel != null) { "Check the digits in the Airtel NCMC UPI ID." }
                require(card.pan.trim().endsWith(airtel[1])) { "This UPI ID belongs to a different card." }
            }

            val expiry = qr?.get("qrexpire")?.let {
                requireNotNull(runCatching { OffsetDateTime.parse(it) }.getOrNull()) { "Invalid QR expiry." }
            }
            if (airtel != null && expiry != null && cardExpiry != null) {
                require(expiry.toLocalDate() == cardExpiry) { "The QR expiry does not match this card." }
            }
            val cardEnd = cardExpiry?.plusDays(1)?.atStartOfDay()?.toInstant(IST)
            val expiresAt = listOfNotNull(cardEnd, expiry?.toInstant()).minOrNull()
            require(expiresAt == null || Instant.now() < expiresAt) { "The card or QR code has expired." }

            // Only use the observed Airtel prepaid format for matching manual entries.
            // Always take the full VPA from the user or the printed QR.
            val params = if (qr == null && airtel != null && airtel[2].equals("P", true)) {
                require(airtel[3].length == 19) { "Check the 19 digits after P in the UPI ID." }
                buildMap {
                    put("ver", "01")
                    put("mode", "01")
                    put("orgid", "159753")
                    put("pn", "Airtel NCMC Topup")
                    put("mc", "7412")
                    put("qrmedium", "04")
                    if (cardExpiry != null) put("qrexpire", "${cardExpiry}T23:59:59+05:30")
                }
            } else qr.orEmpty()

            val uri = buildList {
                fun numeric(key: String, digits: Int) {
                    val value = params[key.lowercase()] ?: return
                    require(value.length == digits && value.all { it in '0'..'9' }) { "Invalid QR payment details." }
                    add("$key=$value")
                }
                numeric("ver", 2)
                numeric("mode", 2)
                numeric("orgId", 6)
                add("pa=$vpa")
                val name = params["pn"] ?: vpa
                require(name.isNotBlank() && name.length <= 128 && name.none { it.isISOControl() }) { "Invalid payee name." }
                add("pn=" + URLEncoder.encode(name, "UTF-8").replace("+", "%20"))
                numeric("mc", 4)
                numeric("qrMedium", 2)
                params["qrexpire"]?.let { add("QRexpire=$it") }
            }.joinToString("&", prefix = "upi://pay?")
            return UpiTopUp(vpa, uri, expiresAt)
        }
    }
}
