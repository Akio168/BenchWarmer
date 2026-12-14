package com.benchwarmer.dribble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.benchwarmer.ml.Detection;

import org.junit.Test;

import java.util.Random;

/** Synthetic 160x120 pictures: a ball-coloured disc on noisy backgrounds. */
public class ColorBallFinderTest {

    private static final int W = 160, H = 120;
    private static final int ORANGE = rgb(216, 96, 40);          // like the real ball: hue ~6, saturated

    private static int rgb(int r, int g, int b) {
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static int[] background(int base, long seed, int noise) {
        Random rnd = new Random(seed);
        int[] px = new int[W * H];
        int br = (base >> 16) & 255, bg = (base >> 8) & 255, bb = base & 255;
        for (int i = 0; i < px.length; i++) {
            int n = noise == 0 ? 0 : rnd.nextInt(2 * noise + 1) - noise;
            px[i] = rgb(clamp(br + n), clamp(bg + n), clamp(bb + n));
        }
        return px;
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }

    private static void disc(int[] px, double cx, double cy, double rx, double ry, int colour) {
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                double dx = (x - cx) / rx, dy = (y - cy) / ry;
                if (dx * dx + dy * dy <= 1) px[y * W + x] = colour;
            }
        }
    }

    private static void rect(int[] px, int x0, int y0, int x1, int y1, int colour) {
        for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) px[y * W + x] = colour;
    }

    @Test
    public void orangeDisc_isFoundWithItsBox() {
        int[] px = background(rgb(90, 110, 90), 1, 12);          // green-grey scene
        disc(px, 70, 60, 10, 10, ORANGE);
        Detection d = new ColorBallFinder().find(px, W, H);
        assertNotNull(d);
        assertEquals("ballcolor", d.label);
        assertEquals(70, (d.left + d.right) / 2, 2);
        assertEquals(60, (d.top + d.bottom) / 2, 2);
        assertEquals(20, d.width(), 3);
    }

    @Test
    public void motionBlurredBall_stillFound() {
        int[] px = background(rgb(150, 70, 70), 2, 8);            // dark red court
        // a tall smear (ball stretched by motion), paler because of the blur
        disc(px, 80, 70, 9, 16, rgb(215, 120, 80));
        // white seams through it (the ball's lines) should not split it apart
        rect(px, 70, 69, 90, 71, rgb(215, 170, 140));
        Detection d = new ColorBallFinder().find(px, W, H);
        assertNotNull("a blurred ball must still be found", d);
        assertEquals(80, (d.left + d.right) / 2, 3);
        assertEquals(70, (d.top + d.bottom) / 2, 4);
    }

    @Test
    public void darkRedCourt_isNotABall() {
        int[] px = background(rgb(150, 70, 70), 3, 10);           // court only: dark, low hue (red)
        rect(px, 0, 80, W, H, rgb(160, 80, 80));
        assertNull(new ColorBallFinder().find(px, W, H));
    }

    @Test
    public void skinTone_isNotABall() {
        int[] px = background(rgb(90, 110, 90), 4, 10);
        disc(px, 60, 40, 12, 12, rgb(222, 170, 140));             // pale skin: low saturation
        assertNull(new ColorBallFinder().find(px, W, H));
    }

    @Test
    public void thinOrangeStreak_isNotABall() {
        int[] px = background(rgb(90, 110, 90), 5, 8);
        rect(px, 20, 50, 21 + 40, 53, ORANGE);                    // a 3 px tall line: too thin
        assertNull(new ColorBallFinder().find(px, W, H));
    }

    @Test
    public void tinySpeck_isNotABall() {
        int[] px = background(rgb(90, 110, 90), 6, 8);
        disc(px, 50, 50, 2, 2, ORANGE);
        assertNull(new ColorBallFinder().find(px, W, H));
    }

    @Test
    public void noBall_nothing() {
        assertNull(new ColorBallFinder().find(background(rgb(90, 110, 90), 7, 12), W, H));
    }

    @Test
    public void twoBlobs_biggerCompactOneWins() {
        int[] px = background(rgb(90, 110, 90), 8, 8);
        disc(px, 30, 30, 6, 6, ORANGE);
        disc(px, 110, 70, 11, 11, ORANGE);
        Detection d = new ColorBallFinder().find(px, W, H);
        assertNotNull(d);
        assertEquals(110, (d.left + d.right) / 2, 3);
    }

    @Test
    public void learnsAnotherBallColour_fromAConfidentBox() {
        int yellowish = rgb(200, 170, 40);                        // hue ~22: outside the default range 3..18
        int[] px = background(rgb(60, 90, 60), 9, 6);
        disc(px, 70, 60, 10, 10, yellowish);
        ColorBallFinder f = new ColorBallFinder();
        assertNull("the default colour range must not accept this ball", f.find(px, W, H));
        for (int i = 0; i < 10; i++) f.learn(px, W, H, 60, 50, 80, 70);   // a confident detector box around the ball
        assertTrue(f.hasLearned());
        assertNotNull("after learning from a confident box the ball is found by its colour", f.find(px, W, H));
        f.resetColour();
        assertNull(f.find(px, W, H));
    }

    @Test
    public void hue_matchesOpenCvScale() {
        // pure orange (255,128,0): hue 30 degrees -> 15 on the 0..179 scale
        assertEquals(15, ColorBallFinder.hue(255, 128, 0, 255, 0), 1);
        assertEquals(60, ColorBallFinder.hue(0, 255, 0, 255, 0));     // green 120 deg -> 60
    }
}
