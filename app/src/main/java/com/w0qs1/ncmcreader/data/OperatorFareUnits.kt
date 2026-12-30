package com.w0qs1.ncmcreader.data

/** Snapshot of NCMC_IDs operators.fare_unit for a single scan or history update. */
internal class OperatorFareUnits(private val byId: Map<Int, Int> = emptyMap()) {
    companion object {
        const val DEFAULT = 10
        val supported = setOf(DEFAULT, 100)
    }

    // The six-digit operator key is one acquirer byte followed by two operator bytes.
    fun configured(acquirerId: Int, operatorId: Int): Int? =
        byId[(acquirerId shl 16) or operatorId]?.takeIf { it in supported }

    operator fun get(acquirerId: Int, operatorId: Int): Int =
        configured(acquirerId, operatorId) ?: DEFAULT
}
