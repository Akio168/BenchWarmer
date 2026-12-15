package com.benchwarmer.shots;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.io.StringWriter;

public class DetectionLogGameLinesTest {

    @Test
    public void handsAndStarLinesAreWrittenAsComments() throws IOException {
        StringWriter sw = new StringWriter();
        DetectionLog log = new DetectionLog(sw, 640, 480, "m", "front");
        log.hands(12.5, 0.4, 0.6, Double.NaN, Double.NaN);
        log.star(12.5, "caught", 3, 0.5, 0.42, 10);
        log.close();
        String text = sw.toString();
        assertTrue(text, text.contains("#hands,12.500,0.4000,0.6000,,\n"));
        assertTrue(text, text.contains("#star,12.500,caught,3,0.5000,0.4200,10\n"));
    }
}
