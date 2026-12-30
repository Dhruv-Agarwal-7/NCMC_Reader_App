package com.w0qs1.ncmcreader.data

import com.w0qs1.ncmcreader.nfc.CsaHistoryEntry

/**
 * Represents ticket or transaction history extracted from NCMC card logs.
 */
data class TicketHistoryItem(
    val id: Long = 0,
    val cardPan: String,
    val ticketType: String, // e.g., "ENTRY", "EXIT", "ONE_TAP", "RECHARGE", "TRANSACTION"
    val stationOrLocation: String,
    val timestamp: String,
    val amount: Double,
    val balance: Double,
    val rawHex: String = "",
    val acquirerId: Int = 0,
    val operatorId: Int = 0,
    val terminalId: Int = 0,
    val isSorted: Boolean = false,
)

// A scanned record can have three valid zero IDs. Older name-only imports
// also default to zero, so require a matching history entry for that case.
internal fun TicketHistoryItem.hasReaderIds(): Boolean =
    acquirerId != 0 || operatorId != 0 || terminalId != 0 ||
        CsaHistoryEntry.fromSaved(rawHex, acquirerId, operatorId, terminalId) != null

internal fun TicketHistoryItem.correctLegacyFare(units: OperatorFareUnits): TicketHistoryItem {
    val ticket = CsaHistoryEntry.correctedFare(
        rawHex, acquirerId, operatorId, terminalId, amount, balance, units
    ) ?: return this
    return copy(amount = ticket.amount, balance = ticket.balanceAfter)
}

/**
 * Represents a raw SFI record read from the card file system.
 */
data class RawRecordItem(
    val id: Long = 0,
    val cardPan: String = "",
    val sfi: Int,
    val recordNum: Int,
    val rawHex: String,
)

/**
 * Represents full NCMC card information read via NFC.
 */
data class NcmcCard(
    val pan: String,
    val expiryDate: String,
    val effectiveDate: String,
    val ncmcVersion: String,
    val cardLanguage: String,
    val atc: Int,
    val currentBalance: Double, // in Rupees (e.g., 150.50)
    val lastScannedAt: Long = System.currentTimeMillis(),
    val ticketHistory: List<TicketHistoryItem> = emptyList(),
    val rawRecords: List<RawRecordItem> = emptyList(),
    val cardTitle: String = "RuPay NCMC Card",
    val rawScanLogs: List<String> = emptyList(),
)
