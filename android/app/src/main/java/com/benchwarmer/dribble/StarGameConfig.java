package com.benchwarmer.dribble;

/**
 * Every number of the star game in one place, so it is easy to tune. Lengths are in PICTURE-HEIGHT units (the full height of the camera picture is 1.0).
 * Plain Java, no Android.
 */
public final class StarGameConfig {
    public double roundSeconds = 60.0;
    public double levelSeconds = 15.0;       // every 15 s the next level starts
    public int maxLevel = 3;                 // levels 0..3 in a 60 s round
    public double starRadius = 0.075;        // level 0
    public double minStarRadius = 0.05;
    public double radiusShrink = 0.95;       // x per level
    public double handRadius = 0.09;         // used by HandTracker
    public double baseSpeed = 0.30;          // picture heights per second, level 0
    public double speedGrowth = 1.20;        // x per level
    public double spawnInterval = 1.2;       // seconds between stars, level 0
    public double spawnShrink = 0.85;        // x per level
    public double minSpawnInterval = 0.45;
    public double firstSpawnDelay = 0.5;
    public int pointsPerStar = 10;
    public int maxStars = 4;
    public double bandMin = 0.15, bandMax = 0.85;   // stars spawn between these fractions of the picture width
    public long seed = 1L;                   // fixed seed = repeatable rounds in tests
}
