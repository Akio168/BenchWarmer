package com.benchwarmer.ml;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;

public class ImageTensorTest {

    // Two pixels: pure red and pure blue (format 0xAARRGGBB).
    private static final int[] PIXELS = {0xFFFF0000, 0xFF0000FF};

    @Test
    public void channelsFirst_isPlanar() {
        float[] out = new float[6];
        ImageTensor.pack(PIXELS, out, true);
        //                         R plane   G plane   B plane
        assertArrayEquals(new float[]{1, 0,    0, 0,     0, 1}, out, 1e-6f);
    }

    @Test
    public void channelsLast_isInterleaved() {
        float[] out = new float[6];
        ImageTensor.pack(PIXELS, out, false);
        //                         pixel 0    pixel 1
        assertArrayEquals(new float[]{1, 0, 0,  0, 0, 1}, out, 1e-6f);
    }

    @Test(expected = IllegalArgumentException.class)
    public void wrongOutputSizeThrows() {
        ImageTensor.pack(PIXELS, new float[5], true);
    }
}
