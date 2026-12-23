package com.stoqa.scanner.recognition;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.*;

class OcrImageProcessorTest {
    @Test void scalesGrayscalesThresholdsAndInvertsOnlyThePreparedCrop() {
        BufferedImage input = new BufferedImage(20, 10, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < input.getHeight(); y++) for (int x = 0; x < input.getWidth(); x++)
            input.setRGB(x, y, x < 10 ? 0xff202020 : 0xffeeeeee);
        OcrImageProcessor processor = new OcrImageProcessor();
        BufferedImage gray = processor.prepare(input, 3, false);
        BufferedImage binary = processor.prepare(input, 3, true);
        BufferedImage inverse = processor.invert(binary);
        assertEquals(60, gray.getWidth());
        assertEquals(30, gray.getHeight());
        assertEquals(BufferedImage.TYPE_BYTE_GRAY, gray.getType());
        assertEquals(BufferedImage.TYPE_BYTE_GRAY, binary.getType());
        assertNotEquals(binary.getRaster().getSample(0, 0, 0), inverse.getRaster().getSample(0, 0, 0));
    }
}
