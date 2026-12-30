package com.example.core.finance

/**
 * Shared validation rules for locally stored finance values.
 *
 * Amounts are represented as Double in Room, while the monthly preference is
 * persisted as Float. Reject non-finite values before they reach either store.
 */
object FinanceInputRules {

    fun isValidTransaction(title: String, amountPkr: Double): Boolean =
        title.isNotBlank() && amountPkr.isFinite() && amountPkr > 0.0

    fun isValidMonthlyBudget(limitPkr: Double): Boolean =
        limitPkr.isFinite() && limitPkr > 0.0 && limitPkr <= Float.MAX_VALUE.toDouble()

    fun isValidCategoryBudget(category: String, limitPkr: Double): Boolean =
        category.isNotBlank() && limitPkr.isFinite() && limitPkr > 0.0

    fun isValidSavingsGoal(
        title: String,
        targetAmountPkr: Double,
        initialSavedPkr: Double
    ): Boolean =
        title.isNotBlank() &&
            targetAmountPkr.isFinite() && targetAmountPkr > 0.0 &&
            initialSavedPkr.isFinite() && initialSavedPkr >= 0.0 &&
            initialSavedPkr <= targetAmountPkr

    fun isValidContribution(amountPkr: Double): Boolean =
        amountPkr.isFinite() && amountPkr > 0.0
}
