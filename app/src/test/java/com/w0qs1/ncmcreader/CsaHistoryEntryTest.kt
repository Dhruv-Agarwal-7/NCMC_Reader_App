package com.w0qs1.ncmcreader

import com.w0qs1.ncmcreader.data.TicketHistoryItem
import com.w0qs1.ncmcreader.data.correctLegacyFare
import com.w0qs1.ncmcreader.data.hasReaderIds
import com.w0qs1.ncmcreader.nfc.CsaHistoryEntry
import com.w0qs1.ncmcreader.nfc.hexToByteArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CsaHistoryEntryTest {
    // Synthetic ticket: operator, terminal, minutes, sequence, fare, balance/status, reserved.
    private val dtc = "000000 000000 000001 0000 12FC 03A983 00".replace(" ", "")
    private val legacy = TicketHistoryItem(
        cardPan = "test",
        ticketType = "Ticket",
        stationOrLocation = "Unknown 0x000000",
        timestamp = "2000-01-01 00:01",
        amount = 486.0,
        balance = 1014.0,
        rawHex = dtc
    )

    @Test
    fun repeatedDtcTicketUsesPaiseEvenInsideAnotherOperatorsLog() {
        val offset = 21 + 2 * CsaHistoryEntry.SIZE
        val data = ByteArray(offset) + dtc.hexToByteArray()
        val entry = requireNotNull(CsaHistoryEntry.decode(data, offset))
        assertEquals(3, entry.statusCode)
        assertEquals(48.60, entry.amount, 0.0001)
        assertEquals(101.40, entry.balanceAfter, 0.0001)
        assertTrue(legacy.hasReaderIds())
    }

    @Test
    fun otherOperatorsAndNonTicketEventsKeepTheirScale() {
        for (record in listOf(
            "041783 123456 000002 0001 0200 003E80 00", // Metro exit
            "010001 123456 000002 0001 0200 003E83 00", // Other bus
            "000000 000000 000002 0001 0200 003E82 00"  // Penalty
        )) {
            val entry = requireNotNull(CsaHistoryEntry.decode(record.hexToByteArray()))
            assertEquals(51.20, entry.amount, 0.0001)
            assertEquals(48.80, entry.balanceAfter, 0.0001)
        }
    }

    @Test
    fun oldPriceIsRepairedOnlyOnceAndOnlyWhenItMatchesTheRawFare() {
        val repaired = legacy.correctLegacyFare()
        assertEquals(legacy.copy(amount = 48.60, balance = 101.40), repaired)
        assertSame(repaired, repaired.correctLegacyFare())
        val differentPrice = legacy.copy(amount = 27.0)
        assertSame(differentPrice, differentPrice.correctLegacyFare())
        val otherOperator = legacy.copy(acquirerId = 4, operatorId = 0x1783)
        assertSame(otherOperator, otherOperator.correctLegacyFare())
    }

    @Test
    fun missingOrMalformedReaderDataDoesNotTurnLegacyTripsIntoDtcTickets() {
        for (raw in listOf("", "00".repeat(17), dtc.dropLast(2), dtc.replace("FC", "ZZ"))) {
            val item = legacy.copy(rawHex = raw, stationOrLocation = "Test Station")
            assertFalse(item.hasReaderIds())
            assertSame(item, item.correctLegacyFare())
        }
        assertNull(CsaHistoryEntry.decode(ByteArray(17)))
        assertNull(CsaHistoryEntry.decode(ByteArray(16)))
    }
}
