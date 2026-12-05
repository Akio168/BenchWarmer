package com.benchwarmer.shots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.io.StringWriter;

public class DetectionLogBounceTest {

    @Test
    public void bounceIsWrittenAsACommentLine_andTheHeaderSaysFront() throws IOException {
        StringWriter sw = new StringWriter();
        DetectionLog log = new DetectionLog(sw, 640, 480, "m.tflite", "front");
        log.bounce(12.3456);
        log.bounce(13.0);
        log.close();
        String[] lines = sw.toString().split("\n");
        assertEquals("#source=phone,width=640,height=480,model=m.tflite,camera=front", lines[0]);
        assertTrue(sw.toString().contains("#bounce,12.346\n"));
        assertTrue(sw.toString().contains("#bounce,13.000\n"));
    }
}
