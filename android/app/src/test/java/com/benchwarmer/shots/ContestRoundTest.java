package com.benchwarmer.shots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ContestRoundTest {

    /** Feeds shots the way the screen does: the running totals after each one. */
    private static ContestRound play(String results) {
        ContestRound round = new ContestRound();
        int makes = 0;
        for (int i = 0; i < results.length(); i++) {
            if (results.charAt(i) == 'x') makes++;
            round.update(i + 1, makes);
        }
        return round;
    }

    private static String repeat(char c, int n) {
        return new String(new char[n]).replace('\0', c);
    }

    @Test
    public void aPerfectRoundIs34() {
        ContestRound round = play(repeat('x', 25));
        assertEquals(34, round.points());
        assertEquals(6, round.spotPoints(0));
        assertEquals(10, round.spotPoints(4));
        assertTrue(round.full());
    }

    @Test
    public void lastBallOfASpotAndTheWholeLastSpotAreWorthTwo() {
        assertEquals(1, ContestRound.value(0));
        assertEquals(2, ContestRound.value(4));
        assertEquals(2, ContestRound.value(19));
        assertEquals(2, ContestRound.value(20));
        assertEquals(2, ContestRound.value(24));
    }

    @Test
    public void followsFixLastAndNotAShot() {
        ContestRound round = play("----x");
        assertEquals(2, round.points());
        round.update(5, 0);                       // "Fix last": make became miss
        assertEquals(0, round.points());
        round.update(5, 1);
        assertEquals(2, round.points());
        round.update(4, 0);                       // "not a shot"
        assertEquals(4, round.count());
        assertEquals(0, round.points());
    }

    @Test
    public void shotsAfterTheLastBallAreIgnored() {
        ContestRound round = play(repeat('x', 27));
        assertEquals(25, round.count());
        assertEquals(34, round.points());
    }

    @Test
    public void aMissedShotCanBeAddedAndTheRestMoveAlong() {
        ContestRound round = play("-----x");      // the 6th is at spot 2
        round.insert(0, true);
        assertEquals(7, round.count());
        assertEquals(1, round.spotPoints(0));
        assertEquals(1, round.spotPoints(1));
        round.remove(0);
        assertEquals(6, round.count());
        round.flip(5);
        assertEquals(0, round.points());
    }

    @Test
    public void insertingIntoAFullRoundDropsTheLastShot() {
        ContestRound round = play(repeat('x', 25));
        round.insert(0, false);
        assertEquals(25, round.count());
        assertEquals(33, round.points());           // the first ball (1 point) is now the miss
    }

    @Test
    public void saysTheBallNumberAndWhatComesNext() {
        ContestRound round = new ContestRound();
        assertEquals("Make. Ball 1", round.update(1, 1));
        assertNull(round.update(1, 1));
        round.update(2, 1);
        round.update(3, 1);
        assertEquals("Miss. Ball 4. Money ball next", round.update(4, 1));
        assertEquals("Make. Ball 5. Spot 2, left wing", round.update(5, 2));
        for (int i = 6; i < 20; i++) round.update(i, 2);
        assertEquals("Miss. Ball 5. Spot 5, right corner, all money balls", round.update(20, 2));
        for (int i = 21; i < 25; i++) round.update(i, 2);
        assertEquals("Make. Ball 5. Contest over, 5 points", round.update(25, 3));
    }

    @Test
    public void statusNamesTheNextBall() {
        assertEquals("Left corner · ball 1 of 5\n0 points", new ContestRound().status());
        assertEquals("Left corner · MONEY BALL\n4 points", play("xxxx").status());
        assertEquals("All 25 shot\n34 points", play(repeat('x', 25)).status());
    }

    @Test
    public void aRoundSurvivesBeingKeptAsText() {
        ContestRound round = ContestRound.fromCode("10011");
        assertEquals("10011", round.code());
        assertEquals(4, round.points());                     // make, make, money ball make
        assertEquals(0, ContestRound.fromCode("").count());
    }
}
