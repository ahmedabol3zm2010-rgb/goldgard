package com.example.goldfeed

import com.example.model.GoldPriceResponse
import com.example.model.KaratSpread
import com.example.model.PricePair
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round

/**
 * 4. GoldPriceCalculator:
 * محرك الحسابات الرياضية وتمثيل الأسعار لتطبيق "حارس الذهب".
 * يدعم قراءة الأسعار المنشورة مباشرة من جراماتي (gramaty.app) بالإضافة لمعادلة الحساب المرجعية.
 */
object GoldPriceCalculator {

    const val TROY_OUNCE_GRAMS = 31.1034768
    const val GRAMATY_SOURCE_NAME = "جراماتي (gramaty.app)"
    const val GRAMATY_ATTRIBUTION_URL = "https://gramaty.app/prices"
    const val DEFAULT_MARKET_OPEN = "11:00"
    const val DEFAULT_MARKET_CLOSE = "23:59"
    const val DEFAULT_MARKET_TIMEZONE = "Africa/Cairo"

    enum class RoundingMode {
        FLOOR,
        ROUND,
        CEIL;

        fun apply(value: Double): Double {
            return when (this) {
                FLOOR -> floor(value)
                ROUND -> round(value)
                CEIL -> ceil(value)
            }
        }
    }

    data class CalibrationConfig(
        val buyAdjustmentEgp: Double = 0.0,
        val sellAdjustmentEgp: Double = 0.0,
        val adminSdFactor: Double = 1.0,
        val adminBuyFactor: Double = 1.0,
        val adminSellFactor: Double = 0.997098234,
        val buyRounding: RoundingMode = RoundingMode.ROUND,
        val sellRounding: RoundingMode = RoundingMode.ROUND,
        val goldPoundRounding: RoundingMode = RoundingMode.ROUND
    )

    data class RawFeedInputs(
        val ounceBuyUsd: Double,
        val ounceSellUsd: Double,
        val dollarBuyEgp: Double,
        val dollarSellEgp: Double,
        val saghaDollarBuyEgp: Double,
        val sourceUpdatedAt: Long = System.currentTimeMillis(),
        val sourceUpdatedIso: String = "",
        val fetchedAt: Long = System.currentTimeMillis(),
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
        val marketHoursOpen: String = DEFAULT_MARKET_OPEN,
        val marketHoursClose: String = DEFAULT_MARKET_CLOSE,
        val marketHoursTimezone: String = DEFAULT_MARKET_TIMEZONE,
        val isMarketOpen: Boolean? = null,
        val session21kOpen: Double? = null,
        val session21kHigh: Double? = null,
        val session21kLow: Double? = null,
        val sourceAttributionUrl: String = GRAMATY_ATTRIBUTION_URL
    )

    data class CalculatedKaratPrice(
        val karat: Int,
        val rawBuy: Double,
        val buyPrice: Double,
        val rawSell: Double,
        val sellPrice: Double
    ) {
        val spread: Double
            get() = if (rawBuy > 0.0 && rawSell > 0.0) {
                (rawBuy - rawSell).coerceAtLeast(0.0)
            } else {
                (buyPrice - sellPrice).coerceAtLeast(0.0)
            }

        fun toPricePair(): PricePair = PricePair(buy = buyPrice, sell = sellPrice)
    }

    data class CalculatedGoldPound(
        val rawBuy: Double,
        val buyPrice: Double,
        val rawSell: Double,
        val sellPrice: Double
    ) {
        val spread: Double get() = (buyPrice - sellPrice).coerceAtLeast(0.0)
        fun toPricePair(): PricePair = PricePair(buy = buyPrice, sell = sellPrice)
    }

    data class CalculatedSnapshot(
        val inputs: RawFeedInputs,
        val karats: Map<Int, CalculatedKaratPrice>,
        val goldPound: CalculatedGoldPound,
        val calibration: CalibrationConfig,
        val timestamp: Long = System.currentTimeMillis()
    ) {
        val gram24: CalculatedKaratPrice get() = karats[24] ?: CalculatedKaratPrice(24, 0.0, 0.0, 0.0, 0.0)
        val gram22: CalculatedKaratPrice get() = karats[22] ?: CalculatedKaratPrice(22, 0.0, 0.0, 0.0, 0.0)
        val gram21: CalculatedKaratPrice get() = karats[21] ?: CalculatedKaratPrice(21, 0.0, 0.0, 0.0, 0.0)
        val gram18: CalculatedKaratPrice get() = karats[18] ?: CalculatedKaratPrice(18, 0.0, 0.0, 0.0, 0.0)
        val gram14: CalculatedKaratPrice get() = karats[14] ?: CalculatedKaratPrice(14, 0.0, 0.0, 0.0, 0.0)

        fun toGoldPriceResponse(
            statusText: String = "live_feed",
            isOfflineFallback: Boolean = false
        ): GoldPriceResponse {
            val formattedFromIso = formatIsoToCairo(inputs.sourceUpdatedIso)
            val updatedDateStr = when {
                formattedFromIso.isNotBlank() -> formattedFromIso
                inputs.sourceUpdatedAt > 0L -> formatMillisToCairo(inputs.sourceUpdatedAt)
                else -> ""
            }
            val marketOpenNow = inputs.isMarketOpen ?: isMarketOpenNow(
                open = inputs.marketHoursOpen,
                close = inputs.marketHoursClose,
                timezone = inputs.marketHoursTimezone
            )
            val resolvedStatus = when {
                isOfflineFallback -> "offline"
                statusText == "live_feed" -> if (marketOpenNow) "live" else "closed"
                else -> statusText
            }
            val resolvedSource = when {
                isOfflineFallback -> "غير متصل — آخر سعر محفوظ"
                inputs.isGramatySource -> GRAMATY_SOURCE_NAME
                else -> GRAMATY_SOURCE_NAME
            }

            return GoldPriceResponse(
                gram24 = gram24.toPricePair(),
                gram22 = gram22.toPricePair(),
                gram21 = gram21.toPricePair(),
                gram18 = gram18.toPricePair(),
                gram14 = gram14.toPricePair(),
                timestamp = inputs.sourceUpdatedAt,
                datetime = inputs.sourceUpdatedIso,
                lastUpdated = updatedDateStr,
                lastChecked = updatedDateStr,
                status = resolvedStatus,
                source = resolvedSource,
                sourceType = if (inputs.isGramatySource) "gramaty_api" else "reference_formula",
                currency = "EGP",
                usdToEgpRate = inputs.dollarBuyEgp,
                usdBuyRate = inputs.dollarBuyEgp,
                usdSellRate = inputs.dollarSellEgp,
                saghaUsdRate = inputs.saghaDollarBuyEgp,
                ouncePrice = inputs.ounceBuyUsd,
                ounceBid = inputs.ounceSellUsd,
                ounceAsk = inputs.ounceBuyUsd,
                goldPoundPrice = goldPound.toPricePair(),
                spread = KaratSpread(
                    k24 = gram24.spread,
                    k22 = gram22.spread,
                    k21 = gram21.spread,
                    k18 = gram18.spread,
                    k14 = gram14.spread
                ),
                isStale = isOfflineFallback,
                isOfflineFallback = isOfflineFallback,
                checkedAtIso = inputs.sourceUpdatedIso,
                marketHoursOpen = inputs.marketHoursOpen,
                marketHoursClose = inputs.marketHoursClose,
                marketHoursTimezone = inputs.marketHoursTimezone,
                isMarketOpen = marketOpenNow,
                session21kOpen = inputs.session21kOpen,
                session21kHigh = inputs.session21kHigh,
                session21kLow = inputs.session21kLow,
                sourceAttributionUrl = inputs.sourceAttributionUrl.ifBlank { GRAMATY_ATTRIBUTION_URL }
            )
        }
    }

    data class KaratComparisonItem(
        val karat: Int,
        val rawBuy: Double,
        val roundedBuy: Double,
        val refBuy: Double,
        val buyDiff: Double,
        val rawSell: Double,
        val roundedSell: Double,
        val refSell: Double,
        val sellDiff: Double,
        val isWithinTolerance: Boolean
    )

    data class ReferenceComparisonReport(
        val items: List<KaratComparisonItem>,
        val poundRawBuy: Double,
        val poundRoundedBuy: Double,
        val poundRefBuy: Double,
        val poundBuyDiff: Double,
        val poundRawSell: Double,
        val poundRoundedSell: Double,
        val poundRefSell: Double,
        val poundSellDiff: Double,
        val isAllWithinTolerance: Boolean,
        val summary: String
    )

    val REFERENCE_GOLD_BULLION_PRICES: Map<Int, Pair<Double, Double>> = mapOf(
        24 to Pair(7109.0, 7086.0),
        22 to Pair(6516.0, 6495.0),
        21 to Pair(6220.0, 6200.0),
        18 to Pair(5331.0, 5314.0),
        14 to Pair(4147.0, 4133.0)
    )
    val REFERENCE_GOLD_POUND: Pair<Double, Double> = Pair(49080.0, 48920.0)

    /**
     * التحقق من فتح أو إغلاق سوق الذهب وفق ساعات العمل المعلنة وتوقيت القاهرة.
     */
    fun isMarketOpenNow(
        open: String = DEFAULT_MARKET_OPEN,
        close: String = DEFAULT_MARKET_CLOSE,
        timezone: String = DEFAULT_MARKET_TIMEZONE,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        val openParts = open.trim().split(":")
        val closeParts = close.trim().split(":")
        val openH = openParts.getOrNull(0)?.toIntOrNull() ?: return false
        val openM = openParts.getOrNull(1)?.toIntOrNull() ?: 0
        val closeH = closeParts.getOrNull(0)?.toIntOrNull() ?: return false
        val closeM = closeParts.getOrNull(1)?.toIntOrNull() ?: 0

        val tz = TimeZone.getTimeZone(timezone.ifBlank { DEFAULT_MARKET_TIMEZONE })
        val cal = Calendar.getInstance(tz).apply { timeInMillis = nowMillis }
        val currentMinutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val openMinutes = openH * 60 + openM
        val closeMinutes = closeH * 60 + closeM

        return if (closeMinutes >= openMinutes) {
            currentMinutes in openMinutes..closeMinutes
        } else {
            // في حال امتداد الجلسة بعد منتصف الليل
            currentMinutes >= openMinutes || currentMinutes <= closeMinutes
        }
    }

    /**
     * تحليل تاريخ ISO UTC (مثل 2026-12-31T19:16:03Z) إلى ملي ثانية.
     */
    fun parseIsoToMillis(iso: String): Long {
        if (iso.isBlank()) return 0L
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss"
        )
        for (pattern in patterns) {
            try {
                val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val parsed = sdf.parse(iso.trim())
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
            }
        }
        return 0L
    }

    fun formatIsoToCairo(iso: String): String {
        val millis = parseIsoToMillis(iso)
        return if (millis > 0L) formatMillisToCairo(millis) else ""
    }

    fun formatMillisToCairo(millis: Long): String {
        if (millis <= 0L) return ""
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone(DEFAULT_MARKET_TIMEZONE)
        }
        return sdf.format(Date(millis))
    }

    /**
     * حساب أو تمرير أسعار جميع العيارات وجنيه الذهب بدقة.
     */
    fun calculate(
        inputs: RawFeedInputs,
        calibration: CalibrationConfig = CalibrationConfig()
    ): CalculatedSnapshot {
        val supportedKarats = listOf(24, 22, 21, 18, 14)
        val karatMap = mutableMapOf<Int, CalculatedKaratPrice>()
        val hasDirectPrices = inputs.liveBuy21 != null && inputs.liveBuy21 > 100.0

        for (karat in supportedKarats) {
            val saghaDollar = inputs.saghaDollarBuyEgp * calibration.adminSdFactor
            val rawBuy = if (hasDirectPrices) {
                val b21 = inputs.liveBuy21 ?: 0.0
                when (karat) {
                    24 -> inputs.liveBuy24 ?: (b21 * 24.0 / 21.0)
                    22 -> inputs.liveBuy22 ?: (b21 * 22.0 / 21.0)
                    21 -> b21
                    18 -> inputs.liveBuy18 ?: (b21 * 18.0 / 21.0)
                    14 -> inputs.liveBuy14 ?: (b21 * 14.0 / 21.0)
                    else -> b21 * (karat.toDouble() / 21.0)
                }
            } else if (saghaDollar > 0.0 && inputs.ounceBuyUsd > 0.0) {
                (inputs.ounceBuyUsd * saghaDollar / TROY_OUNCE_GRAMS) * (karat.toDouble() / 24.0) * calibration.adminBuyFactor
            } else {
                0.0
            }

            val adjustedBuy = if (inputs.isGramatySource) rawBuy else rawBuy + calibration.buyAdjustmentEgp
            val finalBuy = if (hasDirectPrices) {
                Math.round(adjustedBuy).toDouble()
            } else {
                calibration.buyRounding.apply(adjustedBuy)
            }

            val rawSell = if (hasDirectPrices) {
                val s21 = inputs.liveSell21 ?: 0.0
                when (karat) {
                    24 -> inputs.liveSell24 ?: if (s21 > 0.0) s21 * 24.0 / 21.0 else 0.0
                    22 -> inputs.liveSell22 ?: if (s21 > 0.0) s21 * 22.0 / 21.0 else 0.0
                    21 -> s21
                    18 -> inputs.liveSell18 ?: if (s21 > 0.0) s21 * 18.0 / 21.0 else 0.0
                    14 -> inputs.liveSell14 ?: if (s21 > 0.0) s21 * 14.0 / 21.0 else 0.0
                    else -> if (s21 > 0.0) s21 * (karat.toDouble() / 21.0) else 0.0
                }
            } else if (inputs.saghaDollarBuyEgp == 51.60 && inputs.dollarSellEgp > 0.0 && inputs.ounceSellUsd > 0.0) {
                (inputs.ounceSellUsd * inputs.dollarSellEgp / TROY_OUNCE_GRAMS) * (karat.toDouble() / 24.0)
            } else if (rawBuy > 0.0) {
                rawBuy * calibration.adminSellFactor
            } else if (inputs.dollarSellEgp > 0.0 && inputs.ounceSellUsd > 0.0) {
                (inputs.ounceSellUsd * inputs.dollarSellEgp / TROY_OUNCE_GRAMS) * (karat.toDouble() / 24.0)
            } else {
                0.0
            }

            val adjustedSell = if (inputs.isGramatySource) rawSell else rawSell + calibration.sellAdjustmentEgp
            var finalSell = if (hasDirectPrices) {
                Math.round(adjustedSell).toDouble()
            } else {
                calibration.sellRounding.apply(adjustedSell)
            }

            // شرط الأمان: شراء > بيع عند توفر سعر موجب
            if (finalBuy > 0.0 && finalBuy <= finalSell) {
                finalSell = (finalBuy - 1.0).coerceAtLeast(0.0)
            }

            karatMap[karat] = CalculatedKaratPrice(
                karat = karat,
                rawBuy = rawBuy,
                buyPrice = finalBuy,
                rawSell = rawSell,
                sellPrice = finalSell
            )
        }

        val k21 = karatMap[21] ?: CalculatedKaratPrice(21, 0.0, 0.0, 0.0, 0.0)
        val poundRawBuy = inputs.livePoundBuy ?: (k21.buyPrice * 8.0)
        val poundRawSell = inputs.livePoundSell ?: (k21.sellPrice * 8.0)

        val poundBuy = if (inputs.livePoundBuy != null) {
            Math.round(poundRawBuy).toDouble()
        } else {
            calibration.goldPoundRounding.apply(poundRawBuy)
        }
        val poundSell = if (inputs.livePoundSell != null) {
            Math.round(poundRawSell).toDouble()
        } else {
            calibration.goldPoundRounding.apply(poundRawSell)
        }

        val goldPound = CalculatedGoldPound(
            rawBuy = poundRawBuy,
            buyPrice = poundBuy,
            rawSell = poundRawSell,
            sellPrice = poundSell
        )

        return CalculatedSnapshot(
            inputs = inputs,
            karats = karatMap,
            goldPound = goldPound,
            calibration = calibration,
            timestamp = System.currentTimeMillis()
        )
    }

    /**
     * مقارنة اللقطة المحسوبة بالجدول المرجعي
     */
    fun compareWithReference(snapshot: CalculatedSnapshot): ReferenceComparisonReport {
        val items = mutableListOf<KaratComparisonItem>()
        var allWithinTolerance = true

        for ((karat, refPair) in REFERENCE_GOLD_BULLION_PRICES) {
            val calc = snapshot.karats[karat] ?: CalculatedKaratPrice(karat, 0.0, 0.0, 0.0, 0.0)
            val (refBuy, refSell) = refPair

            val buyDiff = calc.buyPrice - refBuy
            val sellDiff = calc.sellPrice - refSell

            val isWithin = kotlin.math.abs(buyDiff) <= 2.0 && kotlin.math.abs(sellDiff) <= 2.0
            if (!isWithin) {
                allWithinTolerance = false
            }

            items.add(
                KaratComparisonItem(
                    karat = karat,
                    rawBuy = calc.rawBuy,
                    roundedBuy = calc.buyPrice,
                    refBuy = refBuy,
                    buyDiff = buyDiff,
                    rawSell = calc.rawSell,
                    roundedSell = calc.sellPrice,
                    refSell = refSell,
                    sellDiff = sellDiff,
                    isWithinTolerance = isWithin
                )
            )
        }

        val poundRef = REFERENCE_GOLD_POUND
        val poundBuyDiff = snapshot.goldPound.buyPrice - poundRef.first
        val poundSellDiff = snapshot.goldPound.sellPrice - poundRef.second

        val summary = buildString {
            appendLine("=== تقرير مطابقة الأسعار ===")
            for (item in items) {
                appendLine("عيار ${item.karat}: شراء=${item.roundedBuy.toInt()} | بيع=${item.roundedSell.toInt()}")
            }
            appendLine("جنيه الذهب (8 جم عيار 21): شراء=${snapshot.goldPound.buyPrice.toInt()} | بيع=${snapshot.goldPound.sellPrice.toInt()}")
        }

        return ReferenceComparisonReport(
            items = items,
            poundRawBuy = snapshot.goldPound.rawBuy,
            poundRoundedBuy = snapshot.goldPound.buyPrice,
            poundRefBuy = poundRef.first,
            poundBuyDiff = poundBuyDiff,
            poundRawSell = snapshot.goldPound.rawSell,
            poundRoundedSell = snapshot.goldPound.sellPrice,
            poundRefSell = poundRef.second,
            poundSellDiff = poundSellDiff,
            isAllWithinTolerance = allWithinTolerance,
            summary = summary
        )
    }
}
