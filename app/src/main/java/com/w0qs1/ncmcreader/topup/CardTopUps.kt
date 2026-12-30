package com.w0qs1.ncmcreader.topup

import com.w0qs1.ncmcreader.data.NcmcDatabaseHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Separate from scan data and JSON backups. Deleting the card also deletes its link. */
internal class CardTopUps(private val cards: NcmcDatabaseHelper) {
    private val db get() = cards.writableDatabase.also {
        it.execSQL(
            """CREATE TABLE IF NOT EXISTS card_topups (
                card_pan TEXT PRIMARY KEY REFERENCES cards(pan) ON DELETE CASCADE,
                payment_uri TEXT NOT NULL
            )"""
        )
    }

    suspend fun load(pan: String): String? = withContext(Dispatchers.IO) {
        db.rawQuery("SELECT payment_uri FROM card_topups WHERE card_pan = ?", arrayOf(pan)).use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }

    suspend fun save(pan: String, payee: UpiTopUp?) = withContext(Dispatchers.IO) {
        if (payee == null) {
            db.delete("card_topups", "card_pan = ?", arrayOf(pan))
        } else {
            db.execSQL(
                "INSERT OR REPLACE INTO card_topups (card_pan, payment_uri) VALUES (?, ?)",
                arrayOf(pan, payee.baseUri)
            )
        }
        Unit
    }

    suspend fun isDisclaimerAccepted(pan: String): Boolean = withContext(Dispatchers.IO) {
        cards.isDisclaimerAccepted(pan)
    }

    suspend fun setDisclaimerAccepted(pan: String, accepted: Boolean) = withContext(Dispatchers.IO) {
        cards.setDisclaimerAccepted(pan, accepted)
    }
}
