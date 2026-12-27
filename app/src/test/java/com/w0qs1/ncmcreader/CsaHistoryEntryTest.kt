package com.w0qs1.ncmcreader

import com.w0qs1.ncmcreader.data.OperatorFareUnits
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
    private val units = OperatorFareUnits(mapOf(0x000000 to 100, 0x041783 to 10))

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
        val entry = requireNotNull(CsaHistoryEntry.decode(data, offset, units))
        assertEquals(3, entry.statusCode)
        assertEquals(48.60, entry.amount, 0.0001)
        assertEquals(101.40, entry.balanceAfter, 0.0001)
        assertTrue(legacy.hasReaderIds())
    }

    @Test
    fun eachEntryUsesItsOwnOperatorRegardlessOfTicketStatus() {
        val values = OperatorFareUnits(mapOf(0x041783 to 10, 0x011783 to 100))
        val metro = "041783 123456 000002 0001 0200 003E80 00".hexToByteArray()
        val other = "011783 123456 000002 0001 0200 003E82 00".hexToByteArray()
        val history = metro + other
        val first = requireNotNull(CsaHistoryEntry.decode(history, 0, values))
        val second = requireNotNull(CsaHistoryEntry.decode(history, CsaHistoryEntry.SIZE, values))
        assertEquals(51.20, first.amount, 0.0001)
        assertEquals(48.80, first.balanceAfter, 0.0001)
        assertEquals(5.12, second.amount, 0.0001)
        assertEquals(4.88, second.balanceAfter, 0.0001)
    }

    @Test
    fun missingOrInvalidUnitsDefaultToTenWithoutRepricingSavedRows() {
        val saved = legacy.copy(amount = 48.60, balance = 101.40)
        for (table in listOf(emptyMap(), mapOf(0 to 0), mapOf(0 to -1), mapOf(0 to 5))) {
            val fallback = OperatorFareUnits(table)
            val entry = requireNotNull(CsaHistoryEntry.decode(dtc.hexToByteArray(), units = fallback))
            assertEquals(486.00, entry.amount, 0.0001)
            assertSame(saved, saved.correctLegacyFare(fallback))
        }
    }

    @Test
    fun changingOnlyTheMappingRepairsAnotherOperatorAndItsZeroFareBalance() {
        val old = legacy.copy(rawHex = "041783" + dtc.drop(6), acquirerId = 4, operatorId = 0x1783)
        assertSame(old, old.correctLegacyFare(units))
        val changed = OperatorFareUnits(mapOf(0x041783 to 100))
        val repaired = old.correctLegacyFare(changed)
        assertEquals(48.60, repaired.amount, 0.0001)
        assertEquals(old, repaired.correctLegacyFare(units))
        val free = old.copy(rawHex = old.rawHex.replace("12FC", "0000"), amount = 0.0, balance = 1500.0)
        assertEquals(150.0, free.correctLegacyFare(changed).balance, 0.0001)
        val mismatched = free.copy(balance = 123.0)
        assertSame(mismatched, mismatched.correctLegacyFare(changed))
    }

    @Test
    fun oldPriceIsRepairedOnlyOnceAndOnlyWhenItMatchesTheRawFare() {
        val repaired = legacy.correctLegacyFare(units)
        assertEquals(legacy.copy(amount = 48.60, balance = 101.40), repaired)
        assertSame(repaired, repaired.correctLegacyFare(units))
        val differentPrice = legacy.copy(amount = 27.0)
        assertSame(differentPrice, differentPrice.correctLegacyFare(units))
        val otherOperator = legacy.copy(acquirerId = 4, operatorId = 0x1783)
        assertSame(otherOperator, otherOperator.correctLegacyFare(units))
    }

    @Test
    fun missingOrMalformedReaderDataDoesNotTurnLegacyTripsIntoDtcTickets() {
        for (raw in listOf("", "00".repeat(17), dtc.dropLast(2), dtc.replace("FC", "ZZ"))) {
            val item = legacy.copy(rawHex = raw, stationOrLocation = "Test Station")
            assertFalse(item.hasReaderIds())
            assertSame(item, item.correctLegacyFare(units))
        }
        assertNull(CsaHistoryEntry.decode(ByteArray(17)))
        assertNull(CsaHistoryEntry.decode(ByteArray(16)))
    }
}
