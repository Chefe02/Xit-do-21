package com.exemplo.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BasicStrategyEngineTest {

    private fun d(cards: List<Int>, dealer: Int) = BasicStrategyEngine.decide(cards, dealer)

    @Test fun hard16VsTenHits() = assertEquals(Advice.HIT, d(listOf(10, 6), 10))
    @Test fun hard16VsSixStands() = assertEquals(Advice.STAND, d(listOf(10, 6), 6))
    @Test fun hard12VsThreeHits() = assertEquals(Advice.HIT, d(listOf(10, 2), 3))
    @Test fun hard12VsFourStands() = assertEquals(Advice.STAND, d(listOf(10, 2), 4))
    @Test fun hard17AlwaysStands() = assertEquals(Advice.STAND, d(listOf(10, 7), BasicStrategyEngine.ACE))
    @Test fun hard11VsSixDoubles() = assertEquals(Advice.DOUBLE, d(listOf(5, 6), 6))
    @Test fun hard11VsAceHitsOnS17() = assertEquals(Advice.HIT, d(listOf(5, 6), BasicStrategyEngine.ACE))
    @Test fun hard10VsTenHits() = assertEquals(Advice.HIT, d(listOf(4, 6), 10))
    @Test fun hard11ThreeCardsCannotDouble() = assertEquals(Advice.HIT, d(listOf(2, 3, 6), 6))

    @Test fun soft18VsNineHits() = assertEquals(Advice.HIT, d(listOf(1, 7), 9))
    @Test fun soft18VsSixDoubles() = assertEquals(Advice.DOUBLE, d(listOf(1, 7), 6))
    @Test fun soft18VsSevenStands() = assertEquals(Advice.STAND, d(listOf(1, 7), 7))
    @Test fun soft18ThreeCardsVsFiveStands() = assertEquals(Advice.STAND, d(listOf(1, 2, 5), 5))
    @Test fun soft17ThreeCardsVsSixHits() = assertEquals(Advice.HIT, d(listOf(1, 3, 3), 6))
    @Test fun soft19Stands() = assertEquals(Advice.STAND, d(listOf(1, 8), 6))
    @Test fun softAceAceHits() = assertEquals(Advice.HIT, d(listOf(1, 1), 10))

    @Test fun bustWaits() = assertEquals(Advice.WAIT, d(listOf(10, 6, 9), 5))
    @Test fun invalidCardNoReading() = assertEquals(Advice.NO_READING, d(listOf(10, 0), 5))
    @Test fun invalidDealerNoReading() = assertEquals(Advice.NO_READING, d(listOf(10, 6), 11))
    @Test fun singleCardNoReading() = assertEquals(Advice.NO_READING, d(listOf(10), 5))

    @Test fun evaluateSoftAndHard() {
        assertEquals(HandValue(18, true), BasicStrategyEngine.evaluate(listOf(1, 7)))
        assertEquals(HandValue(18, false), BasicStrategyEngine.evaluate(listOf(1, 7, 10)))
        assertEquals(HandValue(17, false), BasicStrategyEngine.evaluate(listOf(1, 6, 10)))
        assertNull(BasicStrategyEngine.evaluate(emptyList()))
    }
}
