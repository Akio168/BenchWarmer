package com.benchwarmer.tracking;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.benchwarmer.ml.Detection;

import org.junit.Test;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

public class CropPlannerTest {
    private static Detection box(double l, double t, double r, double b) {
        return new Detection(2, "person", 1f, (float) l, (float) t, (float) r, (float) b);
    }

    @Test
    public void cropContainsThePersonAndStaysInsideTheFrame() {
        CropPlanner cp = new CropPlanner();
        Random rnd = new Random(1);
        for (int i = 0; i < 200; i++) {
            double w = 30 + 80 * rnd.nextDouble(), h = w * (2.2 + 0.5 * rnd.nextDouble());
            double l = rnd.nextDouble() * (640 - w), t = rnd.nextDouble() * (480 - h);
            Detection b = box(l, t, l + w, t + h);
            CropPlanner.Crop c = cp.plan(b, 640, 480);
            cp.reset();
            assertTrue(c.toString(), c.x >= 0 && c.y >= 0 && c.x + c.w <= 640 && c.y + c.h <= 480);
            assertTrue("crop " + c + " must contain " + b, b.left >= c.x - 1 && b.right <= c.x + c.w + 1
                    && b.top >= c.y - 1 && b.bottom <= c.y + c.h + 1);
        }
    }

    @Test
    public void aStillPersonWithJitteryBoxesGetsAnAlmostConstantCrop() {
        CropPlanner cp = new CropPlanner();
        Random rnd = new Random(2);
        Set<String> crops = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            double j = 3 * rnd.nextGaussian();
            crops.add(cp.plan(box(300 + j, 150 + j, 360 + j, 310 + j), 640, 480).toString());
        }
        assertTrue("distinct crops: " + crops, crops.size() <= 3);
    }

    @Test
    public void thePersonWalkingOutOfTheCropMakesItFollow_andGrowingMakesItResize() {
        CropPlanner cp = new CropPlanner();
        CropPlanner.Crop first = cp.plan(box(100, 150, 160, 310), 640, 480);
        CropPlanner.Crop moved = cp.plan(box(400, 150, 460, 310), 640, 480);
        assertTrue(moved.x > first.x + 100);
        CropPlanner.Crop big = cp.plan(box(380, 60, 520, 440), 640, 480);        // the person came much closer
        assertTrue("grew: " + moved + " -> " + big, big.h > moved.h * 1.5);
    }

    @Test
    public void aSmallPersonGetsAtLeastTheMinimumCrop_andTheShapeIsThreeByFour() {
        CropPlanner cp = new CropPlanner();
        CropPlanner.Crop c = cp.plan(box(300, 200, 312, 228), 1280, 960);        // a 12 x 28 px person
        assertTrue(c.h >= 96);
        assertEquals(0.75, c.w / (double) c.h, 0.02);
    }
}
