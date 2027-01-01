package com.smflix.android

import com.smflix.android.domain.usecase.ContentRatingPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentRatingPolicyTest {
    @Test
    fun allowsRatingsAtOrBelowConfiguredMaximum() {
        assertTrue(ContentRatingPolicy.isAllowed("G", "PG-13"))
        assertTrue(ContentRatingPolicy.isAllowed("PG", "PG"))
        assertTrue(ContentRatingPolicy.isAllowed("PG-13", "18+"))
        assertTrue(ContentRatingPolicy.isAllowed("18+", "18+"))
    }

    @Test
    fun rejectsRatingsAboveConfiguredMaximum() {
        assertFalse(ContentRatingPolicy.isAllowed("16+", "PG-13"))
        assertFalse(ContentRatingPolicy.isAllowed("18+", "16+"))
    }

    @Test
    fun rejectsUnknownOrUnratedValues() {
        assertFalse(ContentRatingPolicy.isAllowed("NR", "18+"))
        assertFalse(ContentRatingPolicy.isAllowed("UNKNOWN", "PG"))
        assertFalse(ContentRatingPolicy.isAllowed("PG", "UNKNOWN"))
        assertFalse(ContentRatingPolicy.isAllowed("", "18+"))
    }
}
