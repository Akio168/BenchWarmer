package com.benchwarmer.shots;

import java.util.ArrayList;
import java.util.List;

/**
 * The lines of a half basketball court, in metres.
 *
 * COORDINATES: the origin is the centre of the basket (seen from above). x runs across the court,
 * y runs from the baseline towards the middle of the court. On a top-down map with the basket at the bottom,
 * +x is to the RIGHT and +y is UP. The baseline is at y = -basketFromBaseline.
 *
 * Courts differ, so the type is a setting. Values (checked on Wikipedia's "Basketball court" page):
 *  FIBA     (since 2010): rectangular key 4.90 m wide and 5.80 m long, 3-point arc 6.75 m from the basket, the
 *                         straight corner lines 0.90 m from the sidelines, court 15 m wide.
 *  FIBA_OLD (trapezoid key, still on many courts): 6.0 m wide at the baseline, 3.7 m at the free-throw line.
 *  NBA/US   : key 4.88 m wide, free-throw line 5.79 m from the baseline, 3-point arc 7.24 m, corner lines 0.91 m
 *             from the sidelines, court 15.24 m wide. (School courts in the US often have a shorter arc: not modelled.)
 * Plain Java, no Android.
 */
public final class CourtModel {

    public enum Type {
        FIBA("FIBA (rectangular key)"), FIBA_OLD("FIBA old (trapezoid key)"), NBA("NBA / US");

        private final String label;

        Type(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public Type next() {
            return values()[(ordinal() + 1) % values().length];
        }

        public static Type fromName(String name) {
            for (Type t : values()) if (t.name().equals(name)) return t;
            return FIBA;
        }
    }

    /** What part of the court a point is in (the zones of the shot map). */
    public enum Zone {
        PAINT("Paint"), MID_RANGE("Mid-range"), THREE_POINT("3-point"), CORNER_THREE("Corner 3"), OUTSIDE("Off court");

        private final String label;

        Zone(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public final Type type;
    public final double halfWidth;           // sideline at x = +/- halfWidth
    public final double basketFromBaseline;  // baseline at y = -basketFromBaseline
    public final double halfCourtLength;     // from the baseline to the centre line
    public final double keyHalfWidthBaseline, keyHalfWidthFreeThrow;
    public final double freeThrowY;          // y of the free-throw line
    public final double arcRadius;           // 3-point arc, from the basket centre
    public final double cornerX;             // x of the straight corner lines (+/-)
    public final double restrictedRadius;    // no-charge semicircle

    public CourtModel(Type type) {
        this.type = type;
        switch (type) {
            case NBA:
                halfWidth = 7.62;
                basketFromBaseline = 1.60;
                halfCourtLength = 14.02;
                keyHalfWidthBaseline = keyHalfWidthFreeThrow = 2.44;
                freeThrowY = 5.79 - 1.60;
                arcRadius = 7.24;
                cornerX = 7.62 - 0.91;
                restrictedRadius = 1.22;
                break;
            case FIBA_OLD:
                halfWidth = 7.5;
                basketFromBaseline = 1.575;
                halfCourtLength = 14.0;
                keyHalfWidthBaseline = 3.0;
                keyHalfWidthFreeThrow = 1.85;
                freeThrowY = 5.80 - 1.575;
                arcRadius = 6.75;
                cornerX = 7.5 - 0.90;
                restrictedRadius = 1.25;
                break;
            default:
                halfWidth = 7.5;
                basketFromBaseline = 1.575;
                halfCourtLength = 14.0;
                keyHalfWidthBaseline = keyHalfWidthFreeThrow = 2.45;
                freeThrowY = 5.80 - 1.575;
                arcRadius = 6.75;
                cornerX = 7.5 - 0.90;
                restrictedRadius = 1.25;
        }
    }

    public double baselineY() {
        return -basketFromBaseline;
    }

    /** y of the centre line (the far end of the half court). */
    public double centreLineY() {
        return halfCourtLength - basketFromBaseline;
    }

    /** Where the straight corner line meets the arc: y of that point. */
    public double cornerJoinY() {
        return Math.sqrt(Math.max(0, arcRadius * arcRadius - cornerX * cornerX));
    }

    /**
     * The four corners of the key, in the order the user is asked to tap them (physically): the two corners on the
     * baseline first (A then B), then the free-throw-line corner above B, then the one above A. Returned in the
     * counter-clockwise order when seen from above: A = (-x, baseline), B = (+x, baseline), C = (+x, free-throw), D = (-x, free-throw).
     */
    public double[][] keyCorners() {
        return new double[][]{
                {-keyHalfWidthBaseline, baselineY()}, {keyHalfWidthBaseline, baselineY()},
                {keyHalfWidthFreeThrow, freeThrowY}, {-keyHalfWidthFreeThrow, freeThrowY}};
    }

    /** Names of the landmarks of {@link #landmarks()}; "left"/"right" = as seen by a player at the free-throw line facing the basket. */
    public static final String[] LANDMARK_NAMES = {
            "key corner on the baseline, LEFT", "key corner on the baseline, RIGHT",
            "key corner on the free-throw line, LEFT", "key corner on the free-throw line, RIGHT",
            "MIDDLE of the free-throw line", "MIDDLE of the baseline (right under the basket)",
            "where the 3-point corner line meets the baseline, LEFT", "where the 3-point corner line meets the baseline, RIGHT",
            "court corner (sideline meets baseline), LEFT", "court corner (sideline meets baseline), RIGHT"};

    /**
     * Floor points a person can find in the picture, as {x, y} metres, in the order of {@link #LANDMARK_NAMES}. Seen from a
     * player at the free-throw line facing the basket, LEFT is +x (the same landmark pairs as {@link #keyCorners()}, which
     * is listed in the other direction).
     */
    public double[][] landmarks() {
        double kb = keyHalfWidthBaseline, kf = keyHalfWidthFreeThrow, b = baselineY();
        return new double[][]{
                {kb, b}, {-kb, b}, {kf, freeThrowY}, {-kf, freeThrowY}, {0, freeThrowY}, {0, b},
                {cornerX, b}, {-cornerX, b}, {halfWidth, b}, {-halfWidth, b}};
    }

    public boolean isOnCourt(double x, double y) {
        return Math.abs(x) <= halfWidth && y >= baselineY() && y <= centreLineY();
    }

    public boolean isInKey(double x, double y) {
        if (y < baselineY() || y > freeThrowY) return false;
        double f = (y - baselineY()) / (freeThrowY - baselineY());
        double half = keyHalfWidthBaseline + f * (keyHalfWidthFreeThrow - keyHalfWidthBaseline);
        return Math.abs(x) <= half;
    }

    /** True if a shot from here is worth three points. */
    public boolean isThreePoint(double x, double y) {
        if (Math.abs(x) >= cornerX) return true;
        return Math.hypot(x, y) >= arcRadius;
    }

    public Zone zone(double x, double y) {
        if (Double.isNaN(x) || Double.isNaN(y) || !isOnCourt(x, y)) return Zone.OUTSIDE;
        if (isInKey(x, y)) return Zone.PAINT;
        if (isThreePoint(x, y)) return Math.abs(x) >= cornerX && y <= cornerJoinY() ? Zone.CORNER_THREE : Zone.THREE_POINT;
        return Zone.MID_RANGE;
    }

    /**
     * The court's lines as polylines (each a list of {x, y} points in metres), for drawing: boundary of the half court,
     * the key, the free-throw line, the 3-point line (corner lines + arc), the no-charge arc, and the basket.
     */
    public List<List<double[]>> lines() {
        List<List<double[]>> out = new ArrayList<>();
        double by = baselineY(), cy = centreLineY();
        out.add(poly(-halfWidth, by, halfWidth, by, halfWidth, cy, -halfWidth, cy, -halfWidth, by));
        out.add(poly(-keyHalfWidthBaseline, by, -keyHalfWidthFreeThrow, freeThrowY, keyHalfWidthFreeThrow, freeThrowY,
                keyHalfWidthBaseline, by));
        // 3-point line: left corner line, arc, right corner line.
        double jy = cornerJoinY();
        List<double[]> three = new ArrayList<>();
        three.add(new double[]{-cornerX, by});
        three.add(new double[]{-cornerX, jy});
        double a0 = Math.atan2(jy, -cornerX), a1 = Math.atan2(jy, cornerX);       // from the left join to the right join over the top
        int steps = 48;
        for (int i = 1; i < steps; i++) {
            double a = a0 + (a1 - a0) * i / steps;
            three.add(new double[]{arcRadius * Math.cos(a), arcRadius * Math.sin(a)});
        }
        three.add(new double[]{cornerX, jy});
        three.add(new double[]{cornerX, by});
        out.add(three);
        // No-charge semicircle in front of the basket.
        List<double[]> restricted = new ArrayList<>();
        for (int i = 0; i <= 24; i++) {
            double a = Math.PI * i / 24;
            restricted.add(new double[]{restrictedRadius * Math.cos(a), restrictedRadius * Math.sin(a)});
        }
        out.add(restricted);
        // Basket (a small circle) and backboard.
        List<double[]> basket = new ArrayList<>();
        for (int i = 0; i <= 16; i++) {
            double a = 2 * Math.PI * i / 16;
            basket.add(new double[]{0.2286 * Math.cos(a), 0.2286 * Math.sin(a)});
        }
        out.add(basket);
        out.add(poly(-0.9, -0.38, 0.9, -0.38));
        return out;
    }

    private static List<double[]> poly(double... xy) {
        List<double[]> p = new ArrayList<>();
        for (int i = 0; i < xy.length; i += 2) p.add(new double[]{xy[i], xy[i + 1]});
        return p;
    }
}
