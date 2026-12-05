package com.benchwarmer.ml;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class PoseConvertTest {

    // Crop 300 x 400 at (100, 50) of a 640 x 480 picture, letterboxed into 256:
    // scale = 0.64, padX = (256 - 192) / 2 = 32, padY = 0.

    private static PoseYoloParser.Person personWithNoseAt(float mx, float my) {
        PoseYoloParser.Person p = new PoseYoloParser.Person(0.9f, 40, 10, 220, 250);
        p.kx[0] = mx;
        p.ky[0] = my;
        p.kc[0] = 0.8f;
        return p;
    }

    @Test
    public void mapsAPointFromTheModelInputBackToThePicture() {
        // model (128, 128) = crop (150, 200) = picture (250, 250)
        PoseResult r = PoseConvert.toPoseResult(personWithNoseAt(128, 128), 256, 100, 50, 300, 400, 640, 480);
        assertEquals(250f / 640f, r.x[0], 1e-4);
        assertEquals(250f / 480f, r.y[0], 1e-4);
        assertEquals(0.8f, r.visibility[0], 1e-5);
    }

    @Test
    public void cocoPointsLandInTheMediaPipeSlots() {
        PoseYoloParser.Person p = new PoseYoloParser.Person(0.9f, 0, 0, 10, 10);
        p.kx[9] = 128;                    // COCO left wrist
        p.ky[9] = 128;
        p.kc[9] = 0.7f;
        PoseResult r = PoseConvert.toPoseResult(p, 256, 100, 50, 300, 400, 640, 480);
        assertEquals(0.7f, r.visibility[PoseResult.LEFT_WRIST], 1e-5);
        assertEquals(0f, r.visibility[PoseResult.RIGHT_WRIST], 1e-5);        // never set
        assertEquals(0f, r.visibility[1], 1e-5);                             // MediaPipe slots the 17-point model doesn't have
    }

    @Test
    public void pointsOutsideThePictureAreClamped() {
        PoseResult r = PoseConvert.toPoseResult(personWithNoseAt(-500, 900), 256, 100, 50, 300, 400, 640, 480);
        assertEquals(0f, r.x[0], 1e-6);
        assertEquals(1f, r.y[0], 1e-6);
    }

    @Test
    public void boxIsMappedToo() {
        double[] b = PoseConvert.boxInPicture(personWithNoseAt(0, 0), 256, 100, 50, 300, 400);
        assertEquals(100 + (40 - 32) / 0.64, b[0], 1e-3);
        assertEquals(50 + 10 / 0.64, b[1], 1e-3);
    }
}
