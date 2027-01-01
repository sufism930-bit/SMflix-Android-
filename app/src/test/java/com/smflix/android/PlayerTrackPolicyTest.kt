package com.smflix.android

import com.smflix.android.presentation.player.PlayerTrackPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerTrackPolicyTest {
    @Test
    fun matchesLanguageTagsIncludingRegionalVariants() {
        assertTrue(PlayerTrackPolicy.matchesPreferredLanguage("en-US", "English (US)", "English"))
        assertTrue(PlayerTrackPolicy.matchesPreferredLanguage("hi-IN", "Hindi", "Hindi"))
    }

    @Test
    fun languageTagTakesPrecedenceOverUnrelatedDisplayLabel() {
        assertFalse(PlayerTrackPolicy.matchesPreferredLanguage("ja-JP", "English commentary", "English"))
    }

    @Test
    fun fallsBackToWholeWordLabelWhenLanguageIsMissingOrUndetermined() {
        assertTrue(PlayerTrackPolicy.matchesPreferredLanguage(null, "English Commentary", "English"))
        assertTrue(PlayerTrackPolicy.matchesPreferredLanguage("und", "Hindi", "Hindi"))
        assertFalse(PlayerTrackPolicy.matchesPreferredLanguage(null, "English commentary", "Hindi"))
    }

    @Test
    fun doesNotMatchPartialLanguageWords() {
        assertFalse(PlayerTrackPolicy.matchesPreferredLanguage(null, "NotEnglish", "English"))
    }
}
