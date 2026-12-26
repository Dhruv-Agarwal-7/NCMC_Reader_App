package com.w0qs1.ncmcreader

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.w0qs1.ncmcreader.data.NcmcCard
import com.w0qs1.ncmcreader.data.NcmcDatabaseHelper
import com.w0qs1.ncmcreader.topup.CardTopUps
import com.w0qs1.ncmcreader.topup.UpiTopUp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CardTopUpsTest {
    @Test
    fun linksSurviveRescansAndAreRemovedWithTheirCard() = runBlocking {
        val first = NcmcCard("test A 4242", "2099-01-01", "2025-01-01", "3.1", "English", 1, 50.0)
        val second = first.copy(pan = "test B 4242")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        NcmcDatabaseHelper(context).use { db ->
            val links = CardTopUps(db)
            try {
                db.saveOrUpdateCard(first)
                db.saveOrUpdateCard(second)
                val payee = UpiTopUp.fromVpa("test@bank", first)
                links.save(first.pan, payee)
                db.close()
                db.saveOrUpdateCard(first.copy(atc = 2))
                assertEquals(payee.baseUri, links.load(first.pan))
                assertNull(links.load(second.pan))
                links.save(first.pan, null)
                assertNull(links.load(first.pan))
                links.save(first.pan, payee)
                db.deleteCard(first.pan)
                assertNull(links.load(first.pan))
            } finally {
                db.deleteCard(first.pan)
                db.deleteCard(second.pan)
            }
        }
    }
}
