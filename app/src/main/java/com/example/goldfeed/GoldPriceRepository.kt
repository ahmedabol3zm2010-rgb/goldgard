package com.example.goldfeed

import android.content.Context
import android.util.Log
import com.example.data.local.GoldDatabase
import com.example.data.local.PriceSnapshotEntity
import com.example.data.local.SettingsEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 5. GoldPriceRepository:
 * مستودع بيانات أسعار الذهب والوسيط بين قاعدة البيانات والذاكرة والتطبيق.
 * يحفظ ويعيد أسعار جراماتي المنشورة كما هي دون إعادة حساب مشوهة،
 * مع تخزين بيانات الجلسة (session_21k) وساعات العمل في جدول الإعدادات دون الحاجة لتعديل مخطط Room.
 */
class GoldPriceRepository(
    private val context: Context,
    private val database: GoldDatabase = GoldDatabase.getDatabase(context),
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO)
) {

    private val priceSnapshotDao = database.priceSnapshotDao()
    private val settingsDao = database.settingsDao()

    private val _latestSnapshot = MutableStateFlow<GoldPriceCalculator.CalculatedSnapshot?>(null)
    val latestSnapshot: StateFlow<GoldPriceCalculator.CalculatedSnapshot?> = _latestSnapshot.asStateFlow()

    private val _isLatestFromOfflineFallback = MutableStateFlow(true)
    val isLatestFromOfflineFallback: StateFlow<Boolean> = _isLatestFromOfflineFallback.asStateFlow()

    private val _calibrationConfig = MutableStateFlow(GoldPriceCalculator.CalibrationConfig())
    val calibrationConfig: StateFlow<GoldPriceCalculator.CalibrationConfig> = _calibrationConfig.asStateFlow()

    init {
        scope.launch {
            loadInitialSnapshotFromDatabase()
        }
    }

    private suspend fun loadInitialSnapshotFromDatabase() = withContext(Dispatchers.IO) {
        try {
            val entity = priceSnapshotDao.getLatestSnapshotDirect()
            if (entity != null && entity.buy21 > 0.0 && entity.sell21 > 0.0) {
                val openHours = settingsDao.getSettingDirect(KEY_MARKET_OPEN) ?: GoldPriceCalculator.DEFAULT_MARKET_OPEN
                val closeHours = settingsDao.getSettingDirect(KEY_MARKET_CLOSE) ?: GoldPriceCalculator.DEFAULT_MARKET_CLOSE
                val timezone = settingsDao.getSettingDirect(KEY_MARKET_TZ) ?: GoldPriceCalculator.DEFAULT_MARKET_TIMEZONE
                val checkedAtIso = settingsDao.getSettingDirect(KEY_CHECKED_AT_ISO).orEmpty()
                    .ifBlank { entity.sourceUpdatedIso }
                val sOpen = settingsDao.getSettingDirect(KEY_SESSION_21K_OPEN)?.toDoubleOrNull()
                val sHigh = settingsDao.getSettingDirect(KEY_SESSION_21K_HIGH)?.toDoubleOrNull()
                val sLow = settingsDao.getSettingDirect(KEY_SESSION_21K_LOW)?.toDoubleOrNull()

                val inputs = GoldPriceCalculator.RawFeedInputs(
                    ounceBuyUsd = entity.ounceBuyUsd,
                    ounceSellUsd = entity.ounceSellUsd,
                    dollarBuyEgp = entity.dollarBuyEgp,
                    dollarSellEgp = entity.dollarSellEgp,
                    saghaDollarBuyEgp = entity.saghaDollarBuyEgp,
                    sourceUpdatedAt = entity.sourceUpdatedAt,
                    sourceUpdatedIso = checkedAtIso,
                    fetchedAt = entity.timestamp,
                    liveBuy24 = entity.buy24.takeIf { it > 0.0 },
                    liveSell24 = entity.sell24.takeIf { it > 0.0 },
                    liveBuy22 = entity.buy22.takeIf { it > 0.0 },
                    liveSell22 = entity.sell22.takeIf { it > 0.0 },
                    liveBuy21 = entity.buy21,
                    liveSell21 = entity.sell21,
                    liveBuy18 = entity.buy18.takeIf { it > 0.0 },
                    liveSell18 = entity.sell18.takeIf { it > 0.0 },
                    liveBuy14 = entity.buy14.takeIf { it > 0.0 },
                    liveSell14 = entity.sell14.takeIf { it > 0.0 },
                    livePoundBuy = entity.goldPoundBuy.takeIf { it > 0.0 },
                    livePoundSell = entity.goldPoundSell.takeIf { it > 0.0 },
                    isGramatySource = true,
                    marketHoursOpen = openHours,
                    marketHoursClose = closeHours,
                    marketHoursTimezone = timezone,
                    session21kOpen = sOpen,
                    session21kHigh = sHigh,
                    session21kLow = sLow,
                    sourceAttributionUrl = GoldPriceCalculator.GRAMATY_ATTRIBUTION_URL
                )
                val snapshot = GoldPriceCalculator.calculate(inputs, _calibrationConfig.value)
                _latestSnapshot.value = snapshot
                // أي بيانات مسترجعة من القاعدة قبل نجاح اتصال حي تُوسم كـ غير متصل
                _isLatestFromOfflineFallback.value = true
                Log.d(TAG, "Restored cached snapshot from Room DB (offline until live refresh): 21k Buy=${snapshot.gram21.buyPrice}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load snapshot from DB: ${e.message}")
        }
    }

    /**
     * حفظ اللقطة المحسوبة في قاعدة بيانات Room وتحديث الذاكرة وحالة الاتصال
     */
    suspend fun saveAndPublishSnapshot(
        snapshot: GoldPriceCalculator.CalculatedSnapshot,
        latencyMs: Long = 0L,
        isOfflineFallback: Boolean = false
    ) = withContext(Dispatchers.IO) {
        _latestSnapshot.value = snapshot
        _isLatestFromOfflineFallback.value = isOfflineFallback

        try {
            val entity = PriceSnapshotEntity(
                timestamp = System.currentTimeMillis(),
                sourceUpdatedAt = snapshot.inputs.sourceUpdatedAt,
                sourceUpdatedIso = snapshot.inputs.sourceUpdatedIso,
                ounceBuyUsd = snapshot.inputs.ounceBuyUsd,
                ounceSellUsd = snapshot.inputs.ounceSellUsd,
                dollarBuyEgp = snapshot.inputs.dollarBuyEgp,
                dollarSellEgp = snapshot.inputs.dollarSellEgp,
                saghaDollarBuyEgp = snapshot.inputs.saghaDollarBuyEgp,
                buy24 = snapshot.gram24.buyPrice,
                sell24 = snapshot.gram24.sellPrice,
                buy22 = snapshot.gram22.buyPrice,
                sell22 = snapshot.gram22.sellPrice,
                buy21 = snapshot.gram21.buyPrice,
                sell21 = snapshot.gram21.sellPrice,
                buy18 = snapshot.gram18.buyPrice,
                sell18 = snapshot.gram18.sellPrice,
                buy14 = snapshot.gram14.buyPrice,
                sell14 = snapshot.gram14.sellPrice,
                goldPoundBuy = snapshot.goldPound.buyPrice,
                goldPoundSell = snapshot.goldPound.sellPrice,
                status = if (isOfflineFallback) "OFFLINE_CACHE" else "SUCCESS",
                feedLatencyMs = latencyMs
            )
            priceSnapshotDao.insertSnapshot(entity)

            settingsDao.setSetting(SettingsEntity(KEY_MARKET_OPEN, snapshot.inputs.marketHoursOpen))
            settingsDao.setSetting(SettingsEntity(KEY_MARKET_CLOSE, snapshot.inputs.marketHoursClose))
            settingsDao.setSetting(SettingsEntity(KEY_MARKET_TZ, snapshot.inputs.marketHoursTimezone))
            settingsDao.setSetting(SettingsEntity(KEY_CHECKED_AT_ISO, snapshot.inputs.sourceUpdatedIso))
            settingsDao.setSetting(SettingsEntity(KEY_SESSION_21K_OPEN, snapshot.inputs.session21kOpen?.toString() ?: ""))
            settingsDao.setSetting(SettingsEntity(KEY_SESSION_21K_HIGH, snapshot.inputs.session21kHigh?.toString() ?: ""))
            settingsDao.setSetting(SettingsEntity(KEY_SESSION_21K_LOW, snapshot.inputs.session21kLow?.toString() ?: ""))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to insert snapshot into Room: ${e.message}")
        }
    }

    fun markLatestAsOfflineFallback() {
        _isLatestFromOfflineFallback.value = true
    }

    fun updateCalibration(newConfig: GoldPriceCalculator.CalibrationConfig) {
        _calibrationConfig.value = newConfig
        _latestSnapshot.value?.let { current ->
            val recalculated = GoldPriceCalculator.calculate(current.inputs, newConfig)
            _latestSnapshot.value = recalculated
        }
    }

    fun getRecentSnapshots(limit: Int = 30): Flow<List<PriceSnapshotEntity>> {
        return priceSnapshotDao.getRecentSnapshots(limit)
    }

    companion object {
        private const val TAG = "GoldPriceRepository"
        private const val KEY_MARKET_OPEN = "gramaty_market_open"
        private const val KEY_MARKET_CLOSE = "gramaty_market_close"
        private const val KEY_MARKET_TZ = "gramaty_market_tz"
        private const val KEY_CHECKED_AT_ISO = "gramaty_checked_at_iso"
        private const val KEY_SESSION_21K_OPEN = "gramaty_session_21k_open"
        private const val KEY_SESSION_21K_HIGH = "gramaty_session_21k_high"
        private const val KEY_SESSION_21K_LOW = "gramaty_session_21k_low"
    }
}
