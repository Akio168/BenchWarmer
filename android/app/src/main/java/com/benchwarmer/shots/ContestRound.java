package com.benchwarmer.shots;

import java.util.ArrayList;
import java.util.List;

/**
 * A 3-point contest: 5 balls from each of 5 spots. The last ball at spots 1-4 and every ball at spot 5 is a money ball (2 points).
 * The spot is known from the number of shots taken, so no court calibration is needed. Plain Java.
 */
public final class ContestRound {

    public static final int SPOTS = 5, BALLS = 5, TOTAL = SPOTS * BALLS;
    public static final String[] SPOT_NAMES = {"Left corner", "Left wing", "Top", "Right wing", "Right corner"};

    private final List<Boolean> shots = new ArrayList<>();
    private int seenAttempts, seenMakes;              // the shot tracker's totals as last reported

    public static boolean moneyBall(int index) {
        return index % BALLS == BALLS - 1 || index / BALLS == SPOTS - 1;
    }

    public static int value(int index) {
        return moneyBall(index) ? 2 : 1;
    }

    /**
     * Follows the shot tracker: give it the running totals after every frame. It works out a new shot, a corrected one or a
     * removed one from what changed.
     *
     * @return what to say about a new shot, or null when there was no new shot
     */
    public String update(int attempts, int makes) {
        String say = null;
        if (attempts > seenAttempts) {
            if (!full()) {
                shots.add(makes > seenMakes);
                say = call();
            }
        } else if (attempts < seenAttempts) {
            // a shot beyond the 25th was never stored, so there is nothing to take back for it
            if (seenAttempts <= TOTAL && !shots.isEmpty()) shots.remove(shots.size() - 1);
        } else if (makes != seenMakes && seenAttempts <= TOTAL && !shots.isEmpty()) {
            shots.set(shots.size() - 1, makes > seenMakes);
        }
        seenAttempts = attempts;
        seenMakes = makes;
        return say;
    }

    private String call() {
        int n = shots.size(), ball = (n - 1) % BALLS + 1;
        String say = (shots.get(n - 1) ? "Make" : "Miss") + ". Ball " + ball;
        if (n == TOTAL) return say + ". Contest over, " + points() + " points";
        if (ball == BALLS) {
            int next = n / BALLS;
            say += ". Spot " + (next + 1) + ", " + SPOT_NAMES[next].toLowerCase(java.util.Locale.US);
            if (next == SPOTS - 1) say += ", all money balls";
        } else if (moneyBall(n) && n / BALLS < SPOTS - 1) {
            say += ". Money ball next";
        }
        return say;
    }

    /** The two lines shown on the screen while the round runs. */
    public String status() {
        int n = shots.size();
        String next = full() ? "All " + TOTAL + " shot"
                : SPOT_NAMES[n / BALLS] + " · " + (moneyBall(n) ? "MONEY BALL" : "ball " + (n % BALLS + 1) + " of " + BALLS);
        return next + "\n" + points() + " points";
    }

    public int count() {
        return shots.size();
    }

    public boolean full() {
        return shots.size() >= TOTAL;
    }

    public boolean made(int index) {
        return shots.get(index);
    }

    public int points() {
        int sum = 0;
        for (int i = 0; i < shots.size(); i++) if (shots.get(i)) sum += value(i);
        return sum;
    }

    public int spotPoints(int spot) {
        int sum = 0;
        for (int i = spot * BALLS; i < Math.min(shots.size(), (spot + 1) * BALLS); i++) if (shots.get(i)) sum += value(i);
        return sum;
    }

    /** The balls as text, "1" make and "0" miss, to keep the last round on the phone. */
    public String code() {
        StringBuilder s = new StringBuilder();
        for (boolean made : shots) s.append(made ? '1' : '0');
        return s.toString();
    }

    public static ContestRound fromCode(String code) {
        ContestRound round = new ContestRound();
        for (int i = 0; i < Math.min(code.length(), TOTAL); i++) round.shots.add(code.charAt(i) == '1');
        return round;
    }

    // Corrections made by hand on the result sheet.

    public void flip(int index) {
        shots.set(index, !shots.get(index));
    }

    /** Adds a shot the app did not see; the later ones move along, and a 26th falls off. */
    public void insert(int index, boolean made) {
        shots.add(Math.min(index, shots.size()), made);
        if (shots.size() > TOTAL) shots.remove(TOTAL);
    }

    public void remove(int index) {
        shots.remove(index);
    }
}
