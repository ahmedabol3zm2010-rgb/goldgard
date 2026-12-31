package com.example.goldfeed

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * 7. LatestPricesAPI:
 * المصدر الأساسي للأسعار: Gramaty API العام (بدون مفتاح أو حساب أو هيدرز مزيفة).
 * GET https://api.gramaty.app/v1/latest.json
 * مع كاش محلي لمدة دقيقة واحدة (60 ثانية).
 */
class LatestPricesAPI(private val context: Context) {

    data class BackendFeedResponse(
        val isSuccessful: Boolean,
        val ounceBuyUsd: Double = 0.0,
        val ounceSellUsd: Double = 0.0,
        val dollarBuyEgp: Double = 0.0,
        val dollarSellEgp: Double = 0.0,
        val saghaDollarBuyEgp: Double = 0.0,
        val sourceUpdatedAt: Long = 0L,
        val sourceUpdatedIso: String = "",
        val sourceName: String = GoldPriceCalculator.GRAMATY_SOURCE_NAME,
        val serverTime: Long = System.currentTimeMillis(),
        val rawJson: String = "",
        val errorMessage: String? = null,
        val liveBuy21: Double? = null,
        val liveSell21: Double? = null,
        val liveBuy24: Double? = null,
        val liveSell24: Double? = null,
        val liveBuy22: Double? = null,
        val liveSell22: Double? = null,
        val liveBuy18: Double? = null,
        val liveSell18: Double? = null,
        val liveBuy14: Double? = null,
        val liveSell14: Double? = null,
        val livePoundBuy: Double? = null,
        val livePoundSell: Double? = null,
        val isGramatySource: Boolean = false,
        val marketHoursOpen: String = GoldPriceCalculator.DEFAULT_MARKET_OPEN,
        val marketHoursClose: String = GoldPriceCalculator.DEFAULT_MARKET_CLOSE,
        val marketHoursTimezone: String = GoldPriceCalculator.DEFAULT_MARKET_TIMEZONE,
        val isMarketOpen: Boolean? = null,
        val session21kOpen: Double? = null,
        val session21kHigh: Double? = null,
        val session21kLow: Double? = null,
        val sourceAttributionUrl: String = GoldPriceCalculator.GRAMATY_ATTRIBUTION_URL
    ) {
        fun toRawInputs(fetchedAt: Long = System.currentTimeMillis()): GoldPriceCalculator.RawFeedInputs {
            return GoldPriceCalculator.RawFeedInputs(
                ounceBuyUsd = ounceBuyUsd,
                ounceSellUsd = ounceSellUsd,
                dollarBuyEgp = dollarBuyEgp,
                dollarSellEgp = dollarSellEgp,
                saghaDollarBuyEgp = saghaDollarBuyEgp,
                sourceUpdatedAt = sourceUpdatedAt,
                sourceUpdatedIso = sourceUpdatedIso,
                fetchedAt = fetchedAt,
                liveBuy21 = liveBuy21,
                liveSell21 = liveSell21,
                liveBuy24 = liveBuy24,
                liveSell24 = liveSell24,
                liveBuy22 = liveBuy22,
                liveSell22 = liveSell22,
                liveBuy18 = liveBuy18,
                liveSell18 = liveSell18,
                liveBuy14 = liveBuy14,
                liveSell14 = liveSell14,
                livePoundBuy = livePoundBuy,
                livePoundSell = livePoundSell,
                isGramatySource = isGramatySource,
                marketHoursOpen = marketHoursOpen,
                marketHoursClose = marketHoursClose,
                marketHoursTimezone = marketHoursTimezone,
                isMarketOpen = isMarketOpen,
                session21kOpen = session21kOpen,
                session21kHigh = session21kHigh,
                session21kLow = session21kLow,
                sourceAttributionUrl = sourceAttributionUrl
            )
        }
    }

    companion object {
        private const val TAG = "LatestPricesAPI"
        private const val TIMEOUT_MS = 10_000
        const val CACHE_DURATION_MS = 60_000L // كاش دقيقة واحدة

        const val URL_GRAMATY_LATEST = "https://api.gramaty.app/v1/latest.json"
        const val URL_USD_RATE = "https://open.er-api.com/v6/latest/USD"

        @Volatile
        private var cachedGramatyResponse: BackendFeedResponse? = null
        @Volatile
        private var lastGramatyFetchTime: Long = 0L

        @Volatile
        private var cachedUsdRate: Double = 0.0
        @Volatile
        private var lastUsdFetchTime: Long = 0L

        /**
         * تحليل استجابة Gramaty API بصيغة JSON (متاح للاختبار المباشر).
         */
        fun parseGramatyJson(
            body: String,
            nowMillis: Long = System.currentTimeMillis(),
            usdRate: Double = 0.0
        ): BackendFeedResponse {
            val json = JSONObject(body)
            val prices = json.getJSONObject("prices")

            fun readPair(key: String): Pair<Double, Double> {
                val obj = prices.getJSONObject(key)
                return Pair(obj.getDouble("buy"), obj.getDouble("sell"))
            }

            val p24 = readPair("24")
            val p22 = readPair("22")
            val p21 = readPair("21")
            val p18 = readPair("18")
            val p14 = readPair("14")
            val pound = readPair("gold_pound")

            val checkedAtIso = json.optString("checked_at", "").ifBlank {
                json.optString("price_changed_at", "")
            }
            val parsedMillis = GoldPriceCalculator.parseIsoToMillis(checkedAtIso)
            val sourceUpdatedAt = if (parsedMillis > 0L) parsedMillis else nowMillis

            val marketHoursObj = json.optJSONObject("market_hours")
            val openStr = marketHoursObj?.optString("open", GoldPriceCalculator.DEFAULT_MARKET_OPEN)
                ?.ifBlank { GoldPriceCalculator.DEFAULT_MARKET_OPEN }
                ?: GoldPriceCalculator.DEFAULT_MARKET_OPEN
            val closeStr = marketHoursObj?.optString("close", GoldPriceCalculator.DEFAULT_MARKET_CLOSE)
                ?.ifBlank { GoldPriceCalculator.DEFAULT_MARKET_CLOSE }
                ?: GoldPriceCalculator.DEFAULT_MARKET_CLOSE
            val timezoneStr = marketHoursObj?.optString("timezone", GoldPriceCalculator.DEFAULT_MARKET_TIMEZONE)
                ?.ifBlank { GoldPriceCalculator.DEFAULT_MARKET_TIMEZONE }
                ?: GoldPriceCalculator.DEFAULT_MARKET_TIMEZONE

            val marketOpen = GoldPriceCalculator.isMarketOpenNow(
                open = openStr,
                close = closeStr,
                timezone = timezoneStr,
                nowMillis = nowMillis
            )

            // session_21k يكون null قبل بداية الجلسة
            val sessionObj = json.optJSONObject("session_21k")
            val sessionOpen = sessionObj?.let { if (it.isNull("open")) null else it.optDouble("open").takeIf { v -> !v.isNaN() } }
            val sessionHigh = sessionObj?.let { if (it.isNull("high")) null else it.optDouble("high").takeIf { v -> !v.isNaN() } }
            val sessionLow = sessionObj?.let { if (it.isNull("low")) null else it.optDouble("low").takeIf { v -> !v.isNaN() } }

            return BackendFeedResponse(
                isSuccessful = true,
                ounceBuyUsd = 0.0,
                ounceSellUsd = 0.0,
                dollarBuyEgp = usdRate,
                dollarSellEgp = if (usdRate > 0.0) (usdRate - 0.10).coerceAtLeast(0.0) else 0.0,
                saghaDollarBuyEgp = 0.0,
                sourceUpdatedAt = sourceUpdatedAt,
                sourceUpdatedIso = checkedAtIso,
                sourceName = GoldPriceCalculator.GRAMATY_SOURCE_NAME,
                serverTime = nowMillis,
                rawJson = body,
                liveBuy24 = p24.first,
                liveSell24 = p24.second,
                liveBuy22 = p22.first,
                liveSell22 = p22.second,
                liveBuy21 = p21.first,
                liveSell21 = p21.second,
                liveBuy18 = p18.first,
                liveSell18 = p18.second,
                liveBuy14 = p14.first,
                liveSell14 = p14.second,
                livePoundBuy = pound.first,
                livePoundSell = pound.second,
                isGramatySource = true,
                marketHoursOpen = openStr,
                marketHoursClose = closeStr,
                marketHoursTimezone = timezoneStr,
                isMarketOpen = marketOpen,
                session21kOpen = sessionOpen,
                session21kHigh = sessionHigh,
                session21kLow = sessionLow,
                sourceAttributionUrl = GoldPriceCalculator.GRAMATY_ATTRIBUTION_URL
            )
        }
    }

    /**
     * جلب أحدث أسعار من Gramaty API مع احترام كاش الدقيقة الواحدة.
     * عند الفشل يعيد isSuccessful = false ولا يعيد أبداً أسعاراً ثابتة مزيفة.
     */
    suspend fun fetchLatestPricesFromBackend(
        backendUrl: String? = null,
        forceRefresh: Boolean = false
    ): BackendFeedResponse = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val cached = cachedGramatyResponse
        if (!forceRefresh && cached != null && (now - lastGramatyFetchTime) < CACHE_DURATION_MS) {
            return@withContext cached
        }

        val usdRate = fetchUsdRateCached()
        try {
            val response = fetchFromGramaty(now, usdRate)
            cachedGramatyResponse = response
            lastGramatyFetchTime = now
            response
        } catch (e: Exception) {
            Log.w(TAG, "Failed to fetch Gramaty prices: ${e.message}")
            BackendFeedResponse(
                isSuccessful = false,
                sourceName = "غير متصل — آخر سعر محفوظ",
                serverTime = now,
                errorMessage = e.message ?: "تعذر الاتصال بمصدر الأسعار (جراماتي)"
            )
        }
    }

    private fun fetchFromGramaty(nowMillis: Long, usdRate: Double): BackendFeedResponse {
        val url = URL(URL_GRAMATY_LATEST)
        val conn = url.openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "GET"
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.setRequestProperty("Accept", "application/json")

            val responseCode = conn.responseCode
            if (responseCode !in 200..299) {
                throw IllegalStateException("Gramaty HTTP $responseCode")
            }

            val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
            return parseGramatyJson(body = body, nowMillis = nowMillis, usdRate = usdRate)
        } finally {
            conn.disconnect()
        }
    }

    /**
     * جلب سعر صرف الدولار الرسمي اختيارياً من open.er-api.com للعرض فقط (بدون هيدرز مزيفة).
     * عند الفشل يعيد 0.0 دون أي رقم ثابت مزيف.
     */
    private fun fetchUsdRateCached(): Double {
        val now = System.currentTimeMillis()
        if (cachedUsdRate > 0.0 && (now - lastUsdFetchTime) < 24 * 3600_000L) {
            return cachedUsdRate
        }

        return try {
            val url = URL(URL_USD_RATE)
            val conn = url.openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "GET"
                conn.connectTimeout = TIMEOUT_MS
                conn.readTimeout = TIMEOUT_MS
                conn.setRequestProperty("Accept", "application/json")

                val responseCode = conn.responseCode
                if (responseCode in 200..299) {
                    val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                    val json = JSONObject(body)
                    val egp = json.optJSONObject("rates")?.optDouble("EGP", 0.0) ?: 0.0
                    if (egp > 0.0) {
                        cachedUsdRate = egp
                        lastUsdFetchTime = now
                        return egp
                    }
                }
            } finally {
                conn.disconnect()
            }
            cachedUsdRate
        } catch (e: Exception) {
            Log.w(TAG, "Failed to refresh USD rate: ${e.message}")
            cachedUsdRate
        }
    }
}
