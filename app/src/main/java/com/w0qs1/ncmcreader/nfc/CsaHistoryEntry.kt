package com.w0qs1.ncmcreader.nfc

// DTC Delhi (000000) writes one-tap ticket fares and balances in paise.
// Other records, including other bus operators, retain the usual 10-paise unit.
internal fun unitsPerRupee(acquirerId: Int, operatorId: Int, statusCode: Int): Int =
    if (acquirerId == 0 && operatorId == 0 && statusCode == 3) 100 else 10

/** One ticket in the Common Service Area. The low nibble of the balance is the status. */
internal class CsaHistoryEntry private constructor(data: ByteArray, offset: Int) {
    val acquirerId = data[offset].toInt() and 0xFF
    val operatorId = readUInt16(data, offset + 1)
    val terminalId = readUInt24(data, offset + 3)
    val minutes = readUInt24(data, offset + 6)
    val seqNum = readUInt16(data, offset + 9)
    private val fareUnits = readUInt16(data, offset + 11)
    private val balanceAndStatus = readUInt24(data, offset + 13)
    val statusCode = balanceAndStatus and 0x0F
    private val scale = unitsPerRupee(acquirerId, operatorId, statusCode).toDouble()
    val amount = fareUnits / scale
    val balanceAfter = ((balanceAndStatus ushr 4) - fareUnits) / scale
    private val rawBytes = data.copyOfRange(offset, offset + SIZE)
    val rawHex get() = rawBytes.toHexString()

    companion object {
        const val SIZE = 17

        fun decode(data: ByteArray, offset: Int = 0): CsaHistoryEntry? {
            if (offset !in 0..data.size - SIZE) return null
            val entry = CsaHistoryEntry(data, offset)
            return entry.takeIf { it.minutes > 0 || it.seqNum > 0 || it.terminalId > 0 }
        }

        // Only repair amounts that agree with the old 10-paise decoder.
        fun legacyDtcFare(rawHex: String, terminalId: Int, amount: Double): CsaHistoryEntry? =
            savedDtcTicket(rawHex, terminalId)?.takeIf {
                amount == it.fareUnits / 10.0 && amount != it.amount
            }

        // A legacy import can also have zero IDs just because it has no reader data.
        fun savedDtcTicket(rawHex: String, terminalId: Int): CsaHistoryEntry? {
            if (rawHex.length != SIZE * 2 || !rawHex.startsWith("000000")) return null
            if (rawHex.any { it.digitToIntOrNull(16) == null }) return null
            return decode(rawHex.hexToByteArray())?.takeIf {
                it.statusCode == 3 && it.terminalId == terminalId
            }
        }
    }
}
