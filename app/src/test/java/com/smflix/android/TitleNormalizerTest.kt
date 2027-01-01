package com.smflix.android

import com.smflix.android.core.common.TitleNormalizer
import org.junit.Assert.assertEquals
import org.junit.Test

class TitleNormalizerTest {
    @Test
    fun normalizedKeyIgnoresCaseAndSeparators() {
        assertEquals("thebatman2022", TitleNormalizer.normalizedKey("The Batman (2022)"))
        assertEquals("onepiece", TitleNormalizer.normalizedKey("ONE PIECE"))
    }

    @Test
    fun normalizedKeyPreservesExistingAsciiMatchingRule() {
        assertEquals("spiderman", TitleNormalizer.normalizedKey("Spider-Man"))
        assertEquals("", TitleNormalizer.normalizedKey(" — • "))
    }
}
