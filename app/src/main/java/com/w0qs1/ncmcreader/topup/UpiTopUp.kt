package com.w0qs1.ncmcreader.topup

import android.util.Log
import com.w0qs1.ncmcreader.data.NcmcCard
import java.net.URI
import java.net.URLDecoder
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

    fun hasPanMismatch(card: NcmcCard): Boolean {
        val vpaLower = vpa.lowercase()
        when {
            vpaLower.endsWith("@mairtel") -> {
                val airtel = AIRTEL.matchEntire(vpa)?.groupValues
                if (airtel != null) {
                    return !card.pan.trim().endsWith(airtel[1])
                }
            }
            vpaLower.endsWith("@pinelabs") -> {
                val pinelabs = PINELABS.matchEntire(vpa)?.groupValues
                if (pinelabs != null) {
                    return !card.pan.trim().endsWith(pinelabs[1])
                }
            }
        }
        return false
    }

    companion object {
        private const val TAG = "UpiTopUp"
        private fun debugLog(msg: String) {
            runCatching { Log.d(TAG, msg) }
        }
        private fun warnLog(msg: String) {
            runCatching { Log.w(TAG, msg) }
        }

        private val AMOUNT = Regex("""[0-9]{1,8}(\.[0-9]{1,2})?""")
        private val VPA = Regex("""[A-Za-z0-9][A-Za-z0-9._-]{1,254}@[A-Za-z0-9][A-Za-z0-9.-]{1,62}""")
        private val AIRTEL = Regex("""ncmc\.([0-9]{4})([a-z])([0-9]+)@mairtel""", RegexOption.IGNORE_CASE)
        private val PINELABS = Regex("""ncmc\.([0-9]{4})p([0-9]+)@pinelabs""", RegexOption.IGNORE_CASE)
        private val IST = ZoneOffset.ofHoursMinutes(5, 30)

        fun isUpiCode(input: String): Boolean {
            val trimmed = input.trim()
            if (trimmed.startsWith("upi://", ignoreCase = true)) return true
            return VPA.matches(trimmed)
        }

        fun fromVpa(input: String, card: NcmcCard): UpiTopUp = build(input.trim(), card, null)

        fun fromQr(input: String, card: NcmcCard): UpiTopUp {
            debugLog("fromQr input: '$input' for card pan: '${card.pan}', expiry: '${card.expiryDate}'")
            val trimmed = input.trim()
            val invalid = "Scan the UPI top-up QR on the card."
            require(trimmed.length <= 2048) {
                warnLog("QR input length exceeds 2048: ${trimmed.length}")
                invalid
            }
            val sanitized = if ('?' in trimmed) {
                trimmed.substringBefore('?') + "?" + trimmed.substringAfter('?').replace(" ", "%20")
            } else trimmed

            val uri = runCatching { URI(sanitized) }.getOrNull()
            if (uri == null || !uri.scheme.equals("upi", true) || !uri.rawAuthority.equals("pay", true) ||
                !uri.rawPath.isNullOrEmpty() || uri.rawFragment != null) {
                debugLog("Not a valid upi://pay URI, checking VPA match for: '$trimmed'")
                val vpaMatch = VPA.matches(trimmed)
                debugLog("VPA matches '$trimmed': $vpaMatch")
                require(vpaMatch) {
                    warnLog("Scanned text is neither a valid upi://pay URI nor a valid VPA: '$trimmed'")
                    invalid
                }
                return fromVpa(trimmed, card)
            }

            val fields = mutableMapOf<String, String>()
            if (!uri.rawQuery.isNullOrBlank()) {
                for (part in uri.rawQuery.split('&')) {
                    if ('=' in part) {
                        val key = part.substringBefore('=').lowercase()
                        val raw = part.substringAfter('=')
                        fields[key] = URLDecoder.decode(if (key == "qrexpire") raw.replace("+", "%2B") else raw, "UTF-8")
                    }
                }
            }
            val pa = fields["pa"] ?: if (VPA.matches(trimmed)) trimmed else null
            require(!pa.isNullOrBlank()) {
                warnLog("Missing 'pa' query parameter in URI: $trimmed")
                invalid
            }
            return build(pa, card, fields)
        }

        private fun build(vpa: String, card: NcmcCard, qr: Map<String, String>?): UpiTopUp {
            debugLog("build vpa: '$vpa', card pan: '${card.pan}', qr present: ${qr != null}")
            require(VPA.matches(vpa)) {
                warnLog("VPA validation failed for: '$vpa'")
                "Enter the complete UPI ID printed on the card."
            }
            val airtel = AIRTEL.matchEntire(vpa)?.groupValues
            val pinelabs = PINELABS.matchEntire(vpa)?.groupValues
            debugLog("AIRTEL match: $airtel, PINELABS match: $pinelabs")
            val cardExpiry = runCatching { LocalDate.parse(card.expiryDate) }.getOrNull()

            if (vpa.startsWith("ncmc.", true)) {
                when {
                    vpa.endsWith("@mairtel", true) && airtel != null -> {
                        val matchPan = card.pan.trim().endsWith(airtel[1])
                        debugLog("Airtel card pan check: cardPan='${card.pan}', extractedPanSuffix='${airtel[1]}', match=$matchPan")
                        if (!matchPan) {
                            warnLog("Airtel card PAN mismatch warning: cardPan='${card.pan}', suffix='${airtel[1]}'")
                        }
                    }
                    vpa.endsWith("@pinelabs", true) && pinelabs != null -> {
                        val matchPan = card.pan.trim().endsWith(pinelabs[1])
                        debugLog("Pine Labs card pan check: cardPan='${card.pan}', extractedPanSuffix='${pinelabs[1]}', match=$matchPan")
                        if (!matchPan) {
                            warnLog("Pine Labs card PAN mismatch warning: cardPan='${card.pan}', suffix='${pinelabs[1]}'")
                        }
                    }
                }
            }

            val expiry = qr?.get("qrexpire")?.let {
                requireNotNull(runCatching { OffsetDateTime.parse(it) }.getOrNull()) { "Invalid QR expiry." }
            }
            if ((airtel != null || pinelabs != null) && expiry != null && cardExpiry != null) {
                require(expiry.toLocalDate() == cardExpiry) { "The QR expiry does not match this card." }
            }
            val cardEnd = cardExpiry?.plusDays(1)?.atStartOfDay()?.toInstant(IST)
            val expiresAt = listOfNotNull(cardEnd, expiry?.toInstant()).minOrNull()
            require(expiresAt == null || Instant.now() < expiresAt) { "The card or QR code has expired." }

            val uri = "upi://pay?pa=$vpa"
            return UpiTopUp(vpa, uri, expiresAt)
        }
    }
}
