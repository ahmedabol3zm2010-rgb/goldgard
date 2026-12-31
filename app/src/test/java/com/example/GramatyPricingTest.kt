package com.example

import com.example.goldfeed.GoldPriceCalculator
import com.example.goldfeed.LatestPricesAPI
import com.example.goldfeed.PriceValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GramatyPricingTest {

    private val sampleJsonWithSession = """
        {
          "api_version": "1",
          "type": "latest",
          "date_cairo": "2026-12-31",
          "checked_at": "2026-12-31T19:16:03Z",
          "price_changed_at": "2026-12-31T18:26:03Z",
          "currency": "EGP",
          "unit": "gram",
          "gold_pound_unit": "piece (8 g of 21k)",
          "market_hours": {"open": "11:00", "close": "23:59", "timezone": "Africa/Cairo"},
          "prices": {
            "24": {"buy": 6394, "sell": 6371},
            "22": {"buy": 5861, "sell": 5840},
            "21": {"buy": 5595, "sell": 5575},
            "18": {"buy": 4796, "sell": 4779},
            "14": {"buy": 3730, "sell": 3716},
            "gold_pound": {"buy": 44760, "sell": 44600, "grams_21k": 8}
          },
          "session_21k": {"open": 5570, "high": 5600, "low": 5560}
        }
    """.trimIndent()

    private val sampleJsonNullSession = """
        {
          "api_version": "1",
          "checked_at": "2026-12-31T08:00:00Z",
          "market_hours": {"open": "11:00", "close": "23:59", "timezone": "Africa/Cairo"},
          "prices": {
            "24": {"buy": 6394, "sell": 6371},
            "22": {"buy": 5861, "sell": 5840},
            "21": {"buy": 5595, "sell": 5575},
            "18": {"buy": 4796, "sell": 4779},
            "14": {"buy": 3730, "sell": 3716},
            "gold_pound": {"buy": 44760, "sell": 44600, "grams_21k": 8}
          },
          "session_21k": null
        }
    """.trimIndent()

    @Test
    fun parseGramatyJsonReadsAllKaratsAndSession() {
        val resp = LatestPricesAPI.parseGramatyJson(sampleJsonWithSession)
        assertTrue(resp.isSuccessful)
        assertTrue(resp.isGramatySource)
        assertEquals(6394.0, resp.liveBuy24 ?: 0.0, 0.0)
        assertEquals(6371.0, resp.liveSell24 ?: 0.0, 0.0)
        assertEquals(5861.0, resp.liveBuy22 ?: 0.0, 0.0)
        assertEquals(5595.0, resp.liveBuy21 ?: 0.0, 0.0)
        assertEquals(5575.0, resp.liveSell21 ?: 0.0, 0.0)
        assertEquals(4796.0, resp.liveBuy18 ?: 0.0, 0.0)
        assertEquals(3730.0, resp.liveBuy14 ?: 0.0, 0.0)
        assertEquals(44760.0, resp.livePoundBuy ?: 0.0, 0.0)
        assertEquals(44600.0, resp.livePoundSell ?: 0.0, 0.0)
        assertEquals("2026-12-31T19:16:03Z", resp.sourceUpdatedIso)
        assertEquals("11:00", resp.marketHoursOpen)
        assertEquals("23:59", resp.marketHoursClose)
        assertEquals("Africa/Cairo", resp.marketHoursTimezone)
        assertEquals(5570.0, resp.session21kOpen ?: 0.0, 0.0)
        assertEquals(5600.0, resp.session21kHigh ?: 0.0, 0.0)
        assertEquals(5560.0, resp.session21kLow ?: 0.0, 0.0)
    }

    @Test
    fun parseGramatyJsonHandlesNullSession() {
        val resp = LatestPricesAPI.parseGramatyJson(sampleJsonNullSession)
        assertTrue(resp.isSuccessful)
        assertNull(resp.session21kOpen)
        assertNull(resp.session21kHigh)
        assertNull(resp.session21kLow)
    }

    @Test
    fun marketHoursCheckUsesCairoTimezone() {
        val cairoTz = TimeZone.getTimeZone("Africa/Cairo")
        val openCal = Calendar.getInstance(cairoTz).apply {
            set(2026, Calendar.DECEMBER, 31, 15, 30, 0)
        }
        val closedCal = Calendar.getInstance(cairoTz).apply {
            set(2026, Calendar.DECEMBER, 31, 9, 15, 0)
        }
        assertTrue(GoldPriceCalculator.isMarketOpenNow("11:00", "23:59", "Africa/Cairo", openCal.timeInMillis))
        assertFalse(GoldPriceCalculator.isMarketOpenNow("11:00", "23:59", "Africa/Cairo", closedCal.timeInMillis))
    }

    @Test
    fun validatorAcceptsGramatyInputsWithoutOunceOrFreshnessRequirement() {
        val inputs = LatestPricesAPI.parseGramatyJson(sampleJsonNullSession).toRawInputs()
        val result = PriceValidator.validateInputs(inputs, maxAllowedDataAgeSeconds = 90L)
        assertTrue(result.isValid)
    }

    @Test
    fun offlineFallbackMarksResponseHonestly() {
        val inputs = LatestPricesAPI.parseGramatyJson(sampleJsonWithSession).toRawInputs()
        val snapshot = GoldPriceCalculator.calculate(inputs)
        val offline = snapshot.toGoldPriceResponse(statusText = "offline", isOfflineFallback = true)
        assertTrue(offline.isOfflineFallback)
        assertEquals("offline", offline.status)
        assertEquals("غير متصل — آخر سعر محفوظ", offline.source)
        assertEquals("https://gramaty.app/prices", offline.sourceAttributionUrl)
    }
}
