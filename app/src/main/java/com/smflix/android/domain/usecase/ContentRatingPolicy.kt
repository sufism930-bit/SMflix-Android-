package com.smflix.android.domain.usecase

/**
 * Pure content-rating policy used to filter catalogue titles.
 * Unknown ratings and unknown limits remain disallowed, matching the previous UI rule.
 */
internal object ContentRatingPolicy {
    private val levels = listOf("G", "PG", "PG-13", "16+", "18+")

    fun isAllowed(rating: String, maximum: String): Boolean {
        val ratingIndex = levels.indexOf(rating)
        val maximumIndex = levels.indexOf(maximum)
        return ratingIndex >= 0 && maximumIndex >= 0 && ratingIndex <= maximumIndex
    }
}
