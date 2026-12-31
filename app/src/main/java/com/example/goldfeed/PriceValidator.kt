package com.example.goldfeed

/**
 * 3. PriceValidator:
 * صمام الأمان والتحقق من صحة واكتمال بيانات أسعار الذهب.
 */
object PriceValidator {

    data class ValidationResult(
        val isValid: Boolean,
        val errorCode: String? = null,
        val errorMessage: String? = null,
        val dataAgeSeconds: Long = 0L
    ) {
        companion object {
            fun success(dataAgeSeconds: Long) = ValidationResult(
                isValid = true,
                dataAgeSeconds = dataAgeSeconds
            )

            fun failure(code: String, message: String, age: Long = 0L) = ValidationResult(
                isValid = false,
                errorCode = code,
                errorMessage = message,
                dataAgeSeconds = age
            )
        }
    }

    /**
     * التحقق من سلامة المدخلات الخام القادمة من مصدر الأسعار
     */
    fun validateInputs(
        inputs: GoldPriceCalculator.RawFeedInputs,
        maxAllowedDataAgeSeconds: Long = 90L
    ): ValidationResult {
        val now = System.currentTimeMillis()
        val ageSeconds = if (inputs.sourceUpdatedAt > 0L) {
            ((now - inputs.sourceUpdatedAt) / 1000L).coerceAtLeast(0L)
        } else 0L

        // التحقق المخصص لمصدر جراماتي (يُرجع أسعار العيارات مباشرة بدون أونصة/دولار،
        // ولا نرفض السعر بسبب العمر لأن السوق يُغلق من 00:00 حتى 10:59 بتوقيت القاهرة)
        if (inputs.isGramatySource) {
            val pairs = listOf(
                24 to (inputs.liveBuy24 to inputs.liveSell24),
                22 to (inputs.liveBuy22 to inputs.liveSell22),
                21 to (inputs.liveBuy21 to inputs.liveSell21),
                18 to (inputs.liveBuy18 to inputs.liveSell18),
                14 to (inputs.liveBuy14 to inputs.liveSell14)
            )
            for ((karat, pair) in pairs) {
                val buy = pair.first ?: 0.0
                val sell = pair.second ?: 0.0
                if (buy <= 0.0 || sell <= 0.0) {
                    return ValidationResult.failure("INVALID_KARAT", "سعر عيار $karat غير صحيح أو يساوي صفر", ageSeconds)
                }
                if (buy <= sell) {
                    return ValidationResult.failure("KARAT_INVERTED", "سعر شراء عيار $karat يجب أن يكون أكبر من سعر البيع", ageSeconds)
                }
            }
            val poundBuy = inputs.livePoundBuy ?: 0.0
            val poundSell = inputs.livePoundSell ?: 0.0
            if (poundBuy <= 0.0 || poundSell <= 0.0 || poundBuy <= poundSell) {
                return ValidationResult.failure("INVALID_GOLD_POUND", "سعر جنيه الذهب غير صحيح", ageSeconds)
            }
            return ValidationResult.success(ageSeconds)
        }

        // التحقق التقليدي لمعادلة الأونصة/الدولار
        if (inputs.ounceBuyUsd <= 0.0 || inputs.ounceSellUsd <= 0.0) {
            return ValidationResult.failure("INVALID_OUNCE", "سعر الأونصة غير صحيح أو يساوي صفر")
        }
        if (inputs.dollarBuyEgp <= 0.0 || inputs.dollarSellEgp <= 0.0) {
            return ValidationResult.failure("INVALID_USD", "سعر صرف الدولار غير صحيح أو يساوي صفر")
        }
        if (inputs.saghaDollarBuyEgp <= 0.0) {
            return ValidationResult.failure("INVALID_SAGHA_USD", "سعر دولار الصاغة غير صحيح أو يساوي صفر")
        }

        if (inputs.ounceBuyUsd < 1000.0 || inputs.ounceBuyUsd > 15000.0) {
            return ValidationResult.failure("OUNCE_OUT_OF_RANGE", "سعر الأونصة خارج النطاق المنطقي (${inputs.ounceBuyUsd})")
        }
        if (inputs.dollarBuyEgp < 20.0 || inputs.dollarBuyEgp > 300.0) {
            return ValidationResult.failure("USD_OUT_OF_RANGE", "سعر الدولار خارج النطاق المنطقي (${inputs.dollarBuyEgp})")
        }
        if (inputs.saghaDollarBuyEgp < 20.0 || inputs.saghaDollarBuyEgp > 300.0) {
            return ValidationResult.failure("SAGHA_USD_OUT_OF_RANGE", "دولار الصاغة خارج النطاق المنطقي (${inputs.saghaDollarBuyEgp})")
        }

        if (inputs.ounceBuyUsd < inputs.ounceSellUsd) {
            return ValidationResult.failure("OUNCE_INVERTED", "أونصة الشراء (${inputs.ounceBuyUsd}) أقل من أونصة البيع (${inputs.ounceSellUsd})")
        }
        if (inputs.dollarBuyEgp < inputs.dollarSellEgp) {
            return ValidationResult.failure("USD_INVERTED", "دولار الشراء (${inputs.dollarBuyEgp}) أقل من دولار البيع (${inputs.dollarSellEgp})")
        }

        if (ageSeconds > maxAllowedDataAgeSeconds && maxAllowedDataAgeSeconds > 0) {
            return ValidationResult.failure(
                code = "DATA_TOO_OLD",
                message = "بيانات المصدر متقادمة (عمر البيانات: $ageSeconds ثانية، الحد الأقصى المسموح: $maxAllowedDataAgeSeconds ثانية)",
                age = ageSeconds
            )
        }

        return ValidationResult.success(ageSeconds)
    }

    /**
     * التحقق من النتائج بعد الحساب للتأكد من عدم وجود أعمدة معكوسة أو خلل
     */
    fun validateCalculatedSnapshot(snapshot: GoldPriceCalculator.CalculatedSnapshot): ValidationResult {
        for ((karat, price) in snapshot.karats) {
            if (price.buyPrice <= price.sellPrice) {
                return ValidationResult.failure(
                    "KARAT_SPREAD_INVERTED",
                    "خلل في عيار $karat: سعر الشراء (${price.buyPrice}) يجب أن يكون أكبر من سعر البيع (${price.sellPrice})"
                )
            }
            if (price.buyPrice <= 0.0 || price.sellPrice <= 0.0) {
                return ValidationResult.failure(
                    "ZERO_PRICE",
                    "خلل في عيار $karat: السعر المحسوب يساوي صفر"
                )
            }
        }

        if (snapshot.goldPound.buyPrice <= snapshot.goldPound.sellPrice) {
            return ValidationResult.failure(
                "GOLD_POUND_INVERTED",
                "خلل في جنيه الذهب: سعر الشراء (${snapshot.goldPound.buyPrice}) أقل من أو يساوي سعر البيع (${snapshot.goldPound.sellPrice})"
            )
        }

        return ValidationResult.success(0L)
    }
}
