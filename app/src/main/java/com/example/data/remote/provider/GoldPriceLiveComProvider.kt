package com.example.data.remote.provider

import com.example.goldfeed.GoldPriceCalculator
import com.example.model.GoldPriceResponse
import com.example.model.KaratSpread
import com.example.model.MarketAdminSettings
import com.example.model.PricePair
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Legacy provider stub retained for compatibility.
 * Scraping from gold-price-live.com has been completely removed;
 * live pricing now comes exclusively from Gramaty API (https://api.gramaty.app/v1/latest.json).
 */
class GoldPriceLiveComProvider(
    private val settingsProvider: () -> MarketAdminSettings,
    private val cacheWriter: suspend (GoldPriceResponse) -> Unit = {},
    private val cacheReader: suspend () -> GoldPriceResponse? = { null }
) : GoldPriceProvider {

    override val providerName: String = GoldPriceCalculator.GRAMATY_SOURCE_NAME
    override val providerType: String = "gramaty_api"

    private var lastSuccessfulResponse: GoldPriceResponse? = null

    fun isLastFetchOnline(): Boolean = false

    fun getCurrentPrices21(): Pair<Double, Double> {
        val last = lastSuccessfulResponse
        return if (last != null) Pair(last.gram21.buy, last.gram21.sell) else Pair(0.0, 0.0)
    }

    suspend fun setExplicitPrices(buy21: Double, sell21: Double, customTime: String? = null) {
        if (buy21 <= 0.0 || sell21 <= 0.0) return
        val now = System.currentTimeMillis()
        val timeStr = customTime ?: formatTimestamp(now)
        val p24 = PricePair(buy21 * 24.0 / 21.0, sell21 * 24.0 / 21.0)
        val p22 = PricePair(buy21 * 22.0 / 21.0, sell21 * 22.0 / 21.0)
        val p21 = PricePair(buy21, sell21)
        val p18 = PricePair(buy21 * 18.0 / 21.0, sell21 * 18.0 / 21.0)
        val p14 = PricePair(buy21 * 14.0 / 21.0, sell21 * 14.0 / 21.0)
        val pPound = PricePair(buy21 * 8.0, sell21 * 8.0)
        val resp = GoldPriceResponse(
            status = "offline",
            source = "غير متصل — آخر سعر محفوظ",
            sourceType = "manual_saved",
            currency = "EGP",
            gram24 = p24,
            gram22 = p22,
            gram21 = p21,
            gram18 = p18,
            gram14 = p14,
            spread = KaratSpread(
                k24 = (p24.buy - p24.sell).coerceAtLeast(0.0),
                k22 = (p22.buy - p22.sell).coerceAtLeast(0.0),
                k21 = (p21.buy - p21.sell).coerceAtLeast(0.0),
                k18 = (p18.buy - p18.sell).coerceAtLeast(0.0),
                k14 = (p14.buy - p14.sell).coerceAtLeast(0.0)
            ),
            goldPoundPrice = pPound,
            timestamp = now,
            lastUpdated = timeStr,
            datetime = timeStr,
            isStale = true,
            isOfflineFallback = true,
            lastChecked = timeStr,
            sourceAttributionUrl = GoldPriceCalculator.GRAMATY_ATTRIBUTION_URL
        )
        lastSuccessfulResponse = resp
        cacheWriter(resp)
    }

    override suspend fun getLivePrice(forceRefresh: Boolean): GoldPriceResponse {
        val cached = getCachedPrice()
        return cached?.copy(
            status = "offline",
            source = "غير متصل — آخر سعر محفوظ",
            isStale = true,
            isOfflineFallback = true
        ) ?: GoldPriceResponse(
            status = "offline",
            source = "غير متصل — لا يوجد سعر محفوظ",
            sourceType = "gramaty_api",
            currency = "EGP",
            lastUpdated = "",
            isStale = true,
            isOfflineFallback = true,
            sourceAttributionUrl = GoldPriceCalculator.GRAMATY_ATTRIBUTION_URL
        )
    }

    override suspend fun getCachedPrice(): GoldPriceResponse? {
        return lastSuccessfulResponse ?: cacheReader()
    }

    private fun formatTimestamp(timestamp: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        return sdf.format(Date(timestamp))
    }
}
