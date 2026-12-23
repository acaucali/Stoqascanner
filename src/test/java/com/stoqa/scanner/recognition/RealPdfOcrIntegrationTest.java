package com.stoqa.scanner.recognition;

import com.stoqa.scanner.inventory.InventoryRepository.PendingCard;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Processes user supplied PDFs; set the STOQA_TEST_*_PDF environment variable to run. */
class RealPdfOcrIntegrationTest {
    @Test void processesEveryRealPokemonPageIntoIndependentOcrRegions() throws Exception {
        Path pdf = configured("STOQA_TEST_POKEMON_PDF");
        assumeTrue(pdf != null && Files.isRegularFile(pdf), "Set STOQA_TEST_POKEMON_PDF to Pok0006.pdf");
        runPages(pdf, "Pokemon");
    }

    @Test void processesRealYuGiOhPagesWhenTheSampleIsAvailable() throws Exception {
        Path pdf = configured("STOQA_TEST_YUGIOH_PDF");
        assumeTrue(pdf != null && Files.isRegularFile(pdf), "Set STOQA_TEST_YUGIOH_PDF to Doc0001.pdf");
        runPages(pdf, "Yu-Gi-Oh!");
    }

    private static void runPages(Path pdf, String game) throws Exception {
        CardCatalogProvider noNetwork = (g, name, passcode, code, rarity) -> Optional.empty();
        CardRecognitionService service = new CardRecognitionService(noNetwork, noNetwork, new TesseractCliOcrEngine());
        int pagesWithName = 0;
        int pagesWithCollectionNumber = 0;
        try (PDDocument document = Loader.loadPDF(pdf.toFile())) {
            assertTrue(document.getNumberOfPages() > 0);
            for (int page = 1; page <= document.getNumberOfPages(); page++) {
                var result = service.analyze(new PendingCard(page, "OCR-TEST", pdf.getFileName().toString(), game,
                        "Common", page, pdf.toString(), ""));
                assertNotNull(result.preview(), "PDF page " + page + " should render from the source PDF");
                assertTrue(result.regions().size() >= 2, "PDF page " + page + " should have separate OCR regions");
                assertTrue(result.regions().stream().anyMatch(region -> region.name().equals("name")));
                assertTrue(result.regions().stream().anyMatch(region -> region.name().equals("set-code")));
                assertFalse(result.rawText().isBlank(), "PDF page " + page + " should retain raw OCR text");
                assertTrue(result.confidence() >= 0 && result.confidence() <= 1);
                assertTrue(!result.title().isBlank() || !result.collectorNumber().isBlank() || !result.passcode().isBlank(),
                        "PDF page " + page + " did not yield usable name/code OCR. Raw text: " + result.rawText());
                if (!result.title().isBlank()) pagesWithName++;
                if (!result.collectorNumber().isBlank()) pagesWithCollectionNumber++;
            }
            assertTrue(pagesWithName >= Math.max(1, document.getNumberOfPages() - 2),
                    "OCR did not recover names on enough real pages: " + pagesWithName + "/" + document.getNumberOfPages());
            if (game.toLowerCase(java.util.Locale.ROOT).contains("pok"))
                assertTrue(pagesWithCollectionNumber >= Math.max(1, document.getNumberOfPages() - 2),
                        "OCR did not recover collector numbers on enough real Pokemon pages: " + pagesWithCollectionNumber);
        }
    }

    private static Path configured(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) value = System.getProperty(key.toLowerCase(java.util.Locale.ROOT));
        return value == null || value.isBlank() ? null : Path.of(value);
    }
}
