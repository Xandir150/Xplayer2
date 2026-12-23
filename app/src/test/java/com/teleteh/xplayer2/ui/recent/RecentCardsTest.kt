package com.teleteh.xplayer2.ui.recent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentCardsTest {
    @Test fun aPhoneHasTwoColumnsAndALargeCard() {
        assertEquals(2, RecentCards.columns(360))
        assertTrue(RecentCards.hasHero(360))
    }

    @Test fun aTvHasFourColumnsAndNoLargeCard() {
        assertEquals(4, RecentCards.columns(960))
        assertFalse(RecentCards.hasHero(960))
    }

    @Test fun columnsStayBetweenTwoAndFive() {
        assertEquals(2, RecentCards.columns(200))
        assertEquals(5, RecentCards.columns(2000))
    }

    @Test fun theWatchedPartNeedsALength() {
        assertEquals(250, RecentCards.watched(15_000, 60_000, completed = false))
        assertEquals(1000, RecentCards.watched(0, 0, completed = true))
        assertNull(RecentCards.watched(15_000, 0, completed = false))
        assertNull(RecentCards.watched(0, 60_000, completed = false))
        assertEquals(1000, RecentCards.watched(90_000, 60_000, completed = false))
    }

    @Test fun minutesLeftAreRoundedUp() {
        assertEquals(25L, RecentCards.minutesLeft(35 * 60_000L + 1, 60 * 60_000L))
        assertEquals(1L, RecentCards.minutesLeft(59_000, 60_000))
        assertNull(RecentCards.minutesLeft(0, 60_000))
        assertNull(RecentCards.minutesLeft(60_000, 60_000))
        assertNull(RecentCards.minutesLeft(5_000, 0))
    }
}
