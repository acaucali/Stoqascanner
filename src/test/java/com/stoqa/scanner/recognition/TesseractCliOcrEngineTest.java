package com.stoqa.scanner.recognition;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TesseractCliOcrEngineTest {
    @Test void retainsLineBreaksAndWordConfidenceFromTsv() {
        String header = "level\tpage_num\tblock_num\tpar_num\tline_num\tword_num\tleft\ttop\twidth\theight\tconf\ttext\n";
        String tsv = header
                + "5\t1\t1\t1\t1\t1\t0\t0\t30\t10\t90.0\tAzurill\n"
                + "5\t1\t1\t1\t2\t1\t0\t12\t20\t10\t80.0\tDLR\n";
        OcrEngine.OcrResult result = TesseractCliOcrEngine.parseTsv(tsv);
        assertEquals("Azurill\nDLR", result.rawText());
        assertEquals("Azurill DLR", result.normalizedText());
        assertEquals(85, result.confidence(), .001);
    }

    @Test void reportsEmptyTsvAsRegionFailure() {
        OcrEngine.OcrResult result = TesseractCliOcrEngine.parseTsv("");
        assertFalse(result.hasText());
        assertFalse(result.error().isBlank());
    }
}
