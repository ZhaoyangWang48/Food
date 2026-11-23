package com.yanxu.android.ui.meal

import java.math.BigDecimal
import java.math.RoundingMode

internal fun yuan(value: BigDecimal): String =
    "¥" + value.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

internal fun purchaseAmount(quantity: String?, unitPrice: String?): BigDecimal? {
    val amount = quantity?.toBigDecimalOrNull()?.takeIf { it.signum() >= 0 } ?: return null
    val price = unitPrice?.toBigDecimalOrNull()?.takeIf { it.signum() >= 0 } ?: return null
    return amount.multiply(price)
}

internal fun purchaseSummary(total: BigDecimal?, priced: Int, missing: Int, completeLabel: String, partialLabel: String, missingLabel: String = " 项暂无参考价"): String? {
    if (missing > 0) {
        return if (priced > 0 && total != null) "$partialLabel " + yuan(total) + " · 另有 $missing" + missingLabel
        else "$missing" + missingLabel
    }
    return total?.let { "$completeLabel " + yuan(it) }
}
