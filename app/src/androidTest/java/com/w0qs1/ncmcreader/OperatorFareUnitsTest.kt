package com.w0qs1.ncmcreader

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.w0qs1.ncmcreader.data.NcmcOperatorDatabaseHelper
import com.w0qs1.ncmcreader.nfc.CsaHistoryEntry
import com.w0qs1.ncmcreader.nfc.hexToByteArray
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OperatorFareUnitsTest {
    @Test
    fun operatorDatabaseDecodesMixedTransitHistory() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        NcmcOperatorDatabaseHelper(context).use { operators ->
            val units = operators.readFareUnits()
            val bus = "000000 000000 000001 0000 12FC 03A983 00".hexToByteArray()
            val metro = "041783 123456 000002 0001 0200 003E80 00".hexToByteArray()
            val history = bus + metro
            val first = requireNotNull(CsaHistoryEntry.decode(history, 0, units))
            val second = requireNotNull(CsaHistoryEntry.decode(history, CsaHistoryEntry.SIZE, units))
            assertEquals(48.60, first.amount, 0.0001)
            assertEquals(51.20, second.amount, 0.0001)
            assertEquals("UTC", operators.getOperatorTimezone(1, 1))
            assertEquals("UTC", operators.getOperatorTimezone(5, 0))
        }
    }
}
