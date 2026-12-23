package com.stoqa.scanner.recognition;

import java.awt.image.BufferedImage;
import java.io.IOException;

/** OCR boundary: implementations can be swapped without changing card recognition. */
public interface OcrEngine {
    OcrResult recognize(BufferedImage image, String pageSegmentationMode, String whitelist)
            throws IOException, InterruptedException;

    record OcrResult(String rawText, String normalizedText, double confidence, String error) {
        public boolean hasText() { return normalizedText != null && !normalizedText.isBlank(); }
    }
}
