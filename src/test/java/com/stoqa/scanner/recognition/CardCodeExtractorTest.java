package com.stoqa.scanner.recognition;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CardCodeExtractorTest {
    private final CardCodeExtractor extractor = new CardCodeExtractor();

    @Test void extractsPokemonExpansionLanguageNumberAndTotal() {
        var result = extractor.extract("Pokemon", "DLR EN 080/103");
        assertEquals("DLR EN 080/103", result.normalizedCode());
        assertEquals("DLR", result.expansionCode());
        assertEquals("EN", result.language());
        assertEquals("080", result.collectorNumber());
        assertEquals("103", result.setTotal());
    }

    @Test void correctsOcrConfusionsOnlyInsidePokemonNumericFields() {
        var result = extractor.extract("Pokemon", "DLR EN 0B0/1O3");
        assertEquals("DLR EN 080/103", result.normalizedCode());
        assertEquals("DLR", result.expansionCode());
    }

    @Test void preservesPartialPokemonCodeForManualReview() {
        var result = extractor.extract("Pokemon", "DRI 019/182");
        assertEquals("DRI 019/182", result.normalizedCode());
        assertTrue(result.language().isBlank());
        assertTrue(result.confidence() < .85);
    }

    @Test void rejectsOverlongOcrNumberInsteadOfTruncatingIt() {
        var result = extractor.extract("Pokemon", "|080/7103");
        assertTrue(result.normalizedCode().isBlank());
        assertTrue(result.collectorNumber().isBlank());
    }

    @Test void separatesYuGiOhSetNumberAndPasscode() {
        var result = extractor.extract("Yu-Gi-Oh!", "BLCH-EN116 12345678");
        assertEquals("BLCH-EN116", result.normalizedCode());
        assertEquals("BLCH", result.expansionCode());
        assertEquals("EN", result.language());
        assertEquals("116", result.collectorNumber());
        assertEquals("12345678", result.passcode());
    }

    @Test void supportsThreeLetterYuGiOhLanguageCode() {
        assertEquals("DUAD-ESP01", extractor.extract("Yu-Gi-Oh!", "DUAD-ESP01").normalizedCode());
    }
}
