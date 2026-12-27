package com.w0qs1.ncmcreader.nfc

import com.w0qs1.ncmcreader.data.OperatorFareUnits

/** One ticket in the Common Service Area. The low nibble of the balance is the status. */
internal class CsaHistoryEntry private constructor(data: ByteArray, offset: Int, units: OperatorFareUnits) {
    val acquirerId = data[offset].toInt() and 0xFF
    val operatorId = readUInt16(data, offset + 1)
    val terminalId = readUInt24(data, offset + 3)
    val minutes = readUInt24(data, offset + 6)
    val seqNum = readUInt16(data, offset + 9)
    private val fareUnits = readUInt16(data, offset + 11)
    private val balanceAndStatus = readUInt24(data, offset + 13)
    val statusCode = balanceAndStatus and 0x0F
    private val balanceUnits = (balanceAndStatus ushr 4) - fareUnits
    private val scale = units[acquirerId, operatorId].toDouble()
    val amount = fareUnits / scale
    val balanceAfter = balanceUnits / scale
    private val rawBytes = data.copyOfRange(offset, offset + SIZE)
    val rawHex get() = rawBytes.toHexString()

    companion object {
        const val SIZE = 17

        fun decode(data: ByteArray, offset: Int = 0, units: OperatorFareUnits = OperatorFareUnits()): CsaHistoryEntry? {
            if (offset !in 0..data.size - SIZE) return null
            val entry = CsaHistoryEntry(data, offset, units)
            return entry.takeIf { it.minutes > 0 || it.seqNum > 0 || it.terminalId > 0 }
        }

        fun fromSaved(
            rawHex: String, acquirerId: Int, operatorId: Int, terminalId: Int,
            units: OperatorFareUnits = OperatorFareUnits()
        ): CsaHistoryEntry? {
            if (rawHex.length != SIZE * 2 || rawHex.any { it.digitToIntOrNull(16) == null }) return null
            return decode(rawHex.hexToByteArray(), units = units)?.takeIf {
                it.acquirerId == acquirerId && it.operatorId == operatorId && it.terminalId == terminalId
            }
        }

        // Never reprice an import without a known unit and matching raw evidence.
        // For zero-fare entries the balance is the only evidence of the previous scale.
        fun correctedFare(
            rawHex: String, acquirerId: Int, operatorId: Int, terminalId: Int,
            amount: Double, balance: Double, units: OperatorFareUnits
        ): CsaHistoryEntry? {
            val unit = units.configured(acquirerId, operatorId) ?: return null
            val entry = fromSaved(rawHex, acquirerId, operatorId, terminalId, units) ?: return null
            if (entry.amount == amount && entry.balanceAfter == balance) return null
            return entry.takeIf {
                OperatorFareUnits.supported.any { old ->
                    old != unit && amount == entry.fareUnits.toDouble() / old &&
                        (amount != 0.0 || balance == entry.balanceUnits.toDouble() / old)
                }
            }
        }
    }
}
