package com.example.goldfeed

import android.content.Context
import com.example.model.GoldPriceResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * 1. GoldPriceFeed:
 * المغذي الموحد والواجهة الرئيسية (Facade) لنظام أسعار الذهب من جراماتي (gramaty.app).
 */
class GoldPriceFeed(
    private val context: Context,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Main)
) {

    val api = LatestPricesAPI(context)
    val collector = PriceCollector(context, api)
    val statusService = PriceStatusService()
    val repository = GoldPriceRepository(context)
    val scheduledJob = ScheduledPriceJob(
        context = context,
        collector = collector,
        repository = repository,
        statusService = statusService
    )

    private fun emptyOfflineResponse(): GoldPriceResponse = GoldPriceResponse(
        status = "offline",
        source = "غير متصل — لا يوجد سعر محفوظ",
        sourceType = "gramaty_api",
        currency = "EGP",
        lastUpdated = "",
        isStale = true,
        isOfflineFallback = true,
        isMarketOpen = GoldPriceCalculator.isMarketOpenNow(),
        sourceAttributionUrl = GoldPriceCalculator.GRAMATY_ATTRIBUTION_URL
    )

    // تحويل اللقطة المحسوبة + حالة الاتصال مباشرة إلى GoldPriceResponse دون أي أسعار ثابتة مزيفة
    val liveResponse: StateFlow<GoldPriceResponse> = combine(
        repository.latestSnapshot,
        repository.isLatestFromOfflineFallback
    ) { snapshot, isOffline ->
        if (snapshot != null && snapshot.gram21.buyPrice > 0.0) {
            snapshot.toGoldPriceResponse(
                statusText = if (isOffline) "offline" else "live_feed",
                isOfflineFallback = isOffline
            )
        } else {
            emptyOfflineResponse()
        }
    }.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = emptyOfflineResponse()
    )

    val latestSnapshot: StateFlow<GoldPriceCalculator.CalculatedSnapshot?> = repository.latestSnapshot
    val isOfflineFallback: StateFlow<Boolean> = repository.isLatestFromOfflineFallback
    val statusInfo: StateFlow<PriceStatusService.FeedStatusInfo> = statusService.statusInfo
    val calibrationConfig: StateFlow<GoldPriceCalculator.CalibrationConfig> = repository.calibrationConfig

    companion object {
        @Volatile
        private var INSTANCE: GoldPriceFeed? = null

        fun getInstance(context: Context): GoldPriceFeed {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: GoldPriceFeed(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    fun startAutoRefresh() {
        scheduledJob.start()
    }

    fun stopAutoRefresh() {
        scheduledJob.stop()
    }

    suspend fun refreshNow(forceRefresh: Boolean = true): Boolean {
        return scheduledJob.executeCycleNow(forceRefresh = forceRefresh)
    }

    fun updateCalibration(newConfig: GoldPriceCalculator.CalibrationConfig) {
        repository.updateCalibration(newConfig)
    }

    fun getReferenceComparison(): GoldPriceCalculator.ReferenceComparisonReport {
        val current = repository.latestSnapshot.value
        return if (current != null) {
            GoldPriceCalculator.compareWithReference(current)
        } else {
            val emptyInputs = GoldPriceCalculator.RawFeedInputs(
                ounceBuyUsd = 0.0,
                ounceSellUsd = 0.0,
                dollarBuyEgp = 0.0,
                dollarSellEgp = 0.0,
                saghaDollarBuyEgp = 0.0,
                sourceUpdatedAt = 0L,
                isGramatySource = true
            )
            GoldPriceCalculator.compareWithReference(GoldPriceCalculator.calculate(emptyInputs))
        }
    }
}
