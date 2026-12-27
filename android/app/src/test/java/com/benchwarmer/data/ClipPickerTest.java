package com.benchwarmer.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

public class ClipPickerTest {

    @Test
    public void takesTheLongestRunAndThinsIt() {
        List<String> names = new ArrayList<>();
        for (int f = 100; f < 130; f += 2) names.add("f000" + f + "_clip.jpg");       // 15 pictures
        for (int f = 500; f < 560; f += 2) names.add("f000" + f + "_clip.jpg");       // 30 pictures
        names.add("f000300_bg.jpg");
        List<String> run = ClipPicker.shotRun(names.toArray(new String[0]), 0, 1000, 10);
        assertEquals(10, run.size());
        assertEquals("f000500_clip.jpg", run.get(0));
        assertEquals("f000558_clip.jpg", run.get(9));
    }

    @Test
    public void nothingWithoutAWholeShot() {
        assertTrue(ClipPicker.shotRun(new String[]{"f000002_clip.jpg", "f000004_clip.jpg", "f000006_bg.jpg"}, 0, 1000, 10).isEmpty());
    }

    @Test
    public void findsTheMadeShotsAndLetsTheCorrectionWin() throws IOException {
        StringBuilder csv = new StringBuilder("#source=phone\nframe,t,cls,score\n");
        for (int f = 0; f < 200; f++) csv.append(f).append(',').append(10 + f * 0.1).append(",-1,0\n");
        csv.append("105,20.5,1,0.9,300.0,100.0,340.0,130.0,0\n");   // the rim, middle at 320 of 640
        csv.append("#shot,15.0,16.0,MAKE,in\n");               // corrected to a miss below
        csv.append("#shot,20.0,21.0,MISS,short\n");            // corrected to a make below
        csv.append("#shot,25.0,26.0,MISS,short\n");
        csv.append("#label,15.0,MISS\n#label,20.0,MAKE\n");
        List<int[]> made = ClipPicker.madeShots(new StringReader(csv.toString()));
        assertEquals(1, made.size());
        assertEquals(90, made.get(0)[0], 1);                    // one second before the attempt at 20.0 s
        assertEquals(114, made.get(0)[1], 1);                   // 0.4 s after the verdict at 21.0 s
        assertEquals(500, made.get(0)[2]);                      // the hoop is half way across
    }

    @Test
    public void findsTheColumnThatMoves() {
        int[] still = new int[8 * 2], moved = new int[8 * 2];
        moved[6] = 200;
        moved[8 + 6] = 200;
        assertEquals(6, ClipPicker.motionColumn(new int[][]{still, moved}, 8));
        assertEquals(4, ClipPicker.motionColumn(new int[][]{still, still}, 8));
    }
}
