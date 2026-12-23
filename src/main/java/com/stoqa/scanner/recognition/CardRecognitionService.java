package com.stoqa.scanner.recognition;

import com.stoqa.scanner.inventory.InventoryRepository;
import com.stoqa.scanner.pricing.CardPriceProvider;
import javafx.scene.image.Image;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Locale;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** OCR and catalog enrichment run off the JavaFX thread. */
public final class CardRecognitionService {
    private static final Pattern PASSCODE = Pattern.compile("(?<!\\d)(\\d{8})(?!\\d)");
    // Set codes are printed in the lower-right box. Prefixes may contain digits
    // (for example RA02-EN022), so both sides allow letters and numbers.
    private static final Pattern COLLECTOR_CODE = Pattern.compile("(?i)\\b([A-Z0-9]{2,8}-[A-Z0-9]{2,8})\\b");
    private static final Pattern TITLE_LINE = Pattern.compile("^[\\p{Lu}0-9][\\p{L}0-9'’&:,!.?() -]{3,70}$");
    private final CardCatalogProvider yuGiOhCatalog;
    private final CardCatalogProvider pokemonCatalog;
    private final OcrEngine ocrEngine;
    private final OcrImageProcessor imageProcessor = new OcrImageProcessor();
    private final CardCodeExtractor codeExtractor = new CardCodeExtractor();

    public CardRecognitionService() {
        this(new YuGiOhCatalogProvider(), new PokemonCatalogProvider(), new TesseractCliOcrEngine());
    }

    public CardRecognitionService(CardCatalogProvider yuGiOhCatalog, CardCatalogProvider pokemonCatalog, OcrEngine ocrEngine) {
        this.yuGiOhCatalog = yuGiOhCatalog;
        this.pokemonCatalog = pokemonCatalog;
        this.ocrEngine = ocrEngine;
    }

    /** Render the selected PDF page directly, without waiting for OCR or catalog requests. */
    public Image renderPreview(InventoryRepository.PendingCard card) throws IOException {
        Path pdf = Path.of(card.pdfPath());
        if (!Files.isRegularFile(pdf) || !Files.isReadable(pdf)) throw new IOException("No se pudo leer el PDF original.");
        try (PDDocument document = Loader.loadPDF(pdf.toFile())) {
            if (card.pageNumber() > document.getNumberOfPages()) throw new IOException("La pagina ya no existe en el PDF.");
            BufferedImage page = new PDFRenderer(document).renderImageWithDPI(card.pageNumber() - 1, 180);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageIO.write(page, "png", bytes);
            return new Image(new ByteArrayInputStream(bytes.toByteArray()));
        }
    }

    public PageAnalysis analyze(InventoryRepository.PendingCard card) throws IOException, SQLException, InterruptedException {
        Path pdf = Path.of(card.pdfPath());
        if (!Files.isRegularFile(pdf) || !Files.isReadable(pdf)) throw new IOException("No se encontró el PDF original.");
        try (PDDocument document = Loader.loadPDF(pdf.toFile())) {
            if (card.pageNumber() > document.getNumberOfPages()) throw new IOException("La página ya no existe en el PDF.");
            int dpi = (int) longSetting("stoqa.ocr.dpi", "STOQA_OCR_DPI", 360);
            BufferedImage page = new PDFRenderer(document).renderImageWithDPI(card.pageNumber() - 1, dpi);
            boolean pokemon = card.game() != null && card.game().toLowerCase(Locale.ROOT).contains("pok");
            RegionRead typeRead = null;
            RegionRead idRead = null;
            RegionRead numberRead = null;
            RegionRead codeContextRead = null;
            RegionRead titleRead;
            RegionRead identifierRead;
            if (pokemon) {
                typeRead = readRegion(page, OcrRegion.configured("pokemon.type", new OcrRegion("trainer-type", .02, .085, .43, .92)), "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz ", card.game());
                boolean trainer = typeRead.rawText().toLowerCase(Locale.ROOT).matches("(?s).*(trainer|entrenador).*\\s*");
                titleRead = trainer
                        ? readRegion(page, OcrRegion.configured("pokemon.trainerName", new OcrRegion("name", .055, .145, .035, .88)), "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789 '&-.", card.game())
                        : readRegion(page, OcrRegion.configured("pokemon.name", new OcrRegion("name", .02, .105, .16, .69)), "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789 '&-.", card.game());
                identifierRead = readRegion(page, OcrRegion.configured("pokemon.code", new OcrRegion("set-code", .945, .98, .07, .17)), "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789/-", card.game());
                numberRead = readRegion(page, OcrRegion.configured("pokemon.number", new OcrRegion("collector-number", .945, .98, .15, .32)), "0123456789/|", card.game());
                codeContextRead = readRegion(page, OcrRegion.configured("pokemon.codeContext", new OcrRegion("set-code-context", .948, .985, .045, .35)), "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789/- ", card.game());
            } else {
                titleRead = readRegion(page, OcrRegion.configured("yugioh.name", new OcrRegion("name", .045, .125, .075, .82)), "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789 '&-.", card.game());
                identifierRead = readRegion(page, OcrRegion.configured("yugioh.code", new OcrRegion("set-code", .70, .765, .68, .92)), "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789/-", card.game());
                idRead = readRegion(page, OcrRegion.configured("yugioh.passcode", new OcrRegion("passcode", .955, .995, .045, .29)), "0123456789", card.game());
            }
            String title = findTitle(titleRead.rawText());
            if (pokemon && title.length() < 16) {
                RegionRead wideTitleRead = readRegion(page,
                        OcrRegion.configured("pokemon.nameWide", new OcrRegion("name", .02, .085, .055, .84)),
                        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789 '&-.", card.game());
                String wideTitle = findTitle(wideTitleRead.rawText());
                if (wideTitle.length() > title.length() && hasPlausibleTitleShape(wideTitle)) {
                    titleRead = wideTitleRead;
                    title = wideTitle;
                }
            }
            if (title.isBlank()) {
                RegionRead retry = pokemon
                        ? readRegion(page, OcrRegion.configured("pokemon.name", new OcrRegion("name-retry", .02, .105, .16, .69)), "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789 '&-.", card.game())
                        : readRegion(page, OcrRegion.configured("yugioh.name", new OcrRegion("name-retry", .045, .125, .075, .82)), "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789 '&-.", card.game());
                if (retry.rawText().length() > titleRead.rawText().length()) titleRead = retry;
                title = findTitle(titleRead.rawText());
            }
            String backupName = card.backupName() == null ? "" : card.backupName().trim();
            List<RegionRead> regions = new ArrayList<>();
            if (typeRead != null) regions.add(typeRead);
            regions.add(titleRead); regions.add(identifierRead);
            if (numberRead != null) regions.add(numberRead);
            if (codeContextRead != null) regions.add(codeContextRead);
            if (idRead != null) regions.add(idRead);
            String typeText = typeRead == null ? "" : typeRead.rawText();
            String identifierText = numberRead == null ? identifierRead.rawText()
                    : String.join("\n", identifierRead.rawText(), numberRead.rawText(), codeContextRead.rawText());
            String rawText = String.join("\n", typeText, titleRead.rawText(), identifierText, idRead == null ? "" : idRead.rawText());
            CardCodeExtractor.Extraction code = codeExtractor.extract(card.game(), identifierText);
            String passcode = code.passcode().isBlank() ? find(PASSCODE, rawText) : code.passcode();
            String collectorCode = code.normalizedCode();
            CardCatalogProvider catalog = pokemon ? pokemonCatalog : yuGiOhCatalog;
            Optional<CardCatalogProvider.CardMatch> match = Optional.empty();
            try {
                if (!backupName.isBlank()) {
                    // The backup row is the supplied page-level name, so do not let OCR override it.
                    match = catalog.find(card.game(), backupName, "", collectorCode, card.referenceRarity());
                    title = backupName;
                    rawText = String.join("\n", rawText, "Nombre de respaldo: " + backupName);
                } else {
                    match = catalog.find(card.game(), title, passcode, collectorCode, card.referenceRarity());
                }
            } catch (IOException catalogUnavailable) {
                // Keep OCR fields and preview usable while the remote catalog is unavailable.
            }
            // Keep unverified OCR noise out of inventory names; plausible unmatched titles stay reviewable.
            if (match.isEmpty() && backupName.isBlank() && !hasPlausibleTitleShape(title)) title = "";
            Double highestRarityPrice = match.isPresent() && match.get().exactPrinting()
                    ? match.get().referencePriceUsd() : null;
            CardPriceProvider.PriceQuote price = highestRarityPrice != null && highestRarityPrice > 0
                    ? new CardPriceProvider.PriceQuote(highestRarityPrice, highestRarityPrice,
                    pokemon ? "Mayor precio market TCGplayer entre variantes Pokemon" : "Precio maximo de impresion para la rareza en YGOPRODeck",
                    match.get().catalogUrl().isBlank()
                            ? "https://www.tcgplayer.com/search/" + (pokemon ? "pokemon" : "yugioh") + "/product?q="
                                + java.net.URLEncoder.encode(title, java.nio.charset.StandardCharsets.UTF_8)
                            : match.get().catalogUrl(), java.time.Instant.now())
                    : null;

            double codeOcrConfidence = Math.max(identifierRead.confidence(),
                    Math.max(numberRead == null ? 0 : numberRead.confidence(), codeContextRead == null ? 0 : codeContextRead.confidence()));
            double codeScore = code.confidence() * codeOcrConfidence;
            double confidence = Math.min(1, (titleRead.confidence() + codeScore) / 200.0);
            boolean validated = match.isPresent() && match.get().exactPrinting() && code.confidence() >= .85
                    && titleRead.confidence() >= 45 && !title.isBlank();
            boolean hasOcrData = !title.isBlank() || !collectorCode.isBlank() || !passcode.isBlank();
            String state = validated ? "IDENTIFIED"
                    : (match.isPresent() || (!title.isBlank() && !collectorCode.isBlank())) ? "REVIEW_REQUIRED"
                    : hasOcrData ? "UNIDENTIFIED" : "OCR_FAILED";
            String reason = validated ? "Nombre y código confirmados en catálogo."
                    : code.reason() + (title.isBlank() ? " Nombre no reconocido." : " Nombre OCR: " + title + ".");
            String ocrErrors = regions.stream().map(RegionRead::result).map(OcrEngine.OcrResult::error)
                    .filter(error -> error != null && !error.isBlank() && !error.startsWith("Tesseract no detectó texto"))
                    .distinct().reduce((a, b) -> a + " | " + b).orElse("");
            if (!ocrErrors.isBlank()) reason += " OCR: " + ocrErrors;
            saveDebug(card, page, regions, state, confidence, reason, code);
            ByteArrayOutputStream imageBytes = new ByteArrayOutputStream();
            ImageIO.write(page, "png", imageBytes);
            return new PageAnalysis(new Image(new ByteArrayInputStream(imageBytes.toByteArray())), rawText,
                    title, passcode, collectorCode, match.orElse(null), price, regions, state, confidence, reason,
                    code.expansionCode(), code.collectorNumber(), code.setTotal());
        }
    }

    private RegionRead readRegion(BufferedImage page, OcrRegion region, String whitelist, String game) throws IOException, InterruptedException {
        int x = Math.max(0, (int) (page.getWidth() * region.left()));
        int y = Math.max(0, (int) (page.getHeight() * region.top()));
        int width = Math.max(1, Math.min(page.getWidth() - x, (int) (page.getWidth() * (region.right() - region.left()))));
        int height = Math.max(1, Math.min(page.getHeight() - y, (int) (page.getHeight() * (region.bottom() - region.top()))));
        BufferedImage crop = page.getSubimage(x, y, width, height);
        OcrEngine.OcrResult best = new OcrEngine.OcrResult("", "", 0, "No text detected in region " + region.name() + ".");
        OcrEngine.OcrResult direct = ocrEngine.recognize(crop, "6", whitelist);
        if (quality(direct) > quality(best)) best = direct;
        if (!direct.error().isBlank() && !direct.error().startsWith("Tesseract no detectó texto"))
            return new RegionRead(region.name(), crop, direct);
        for (boolean threshold : new boolean[]{false, true}) {
            BufferedImage prepared = imageProcessor.prepare(crop, 3, threshold);
            for (boolean inverted : new boolean[]{false, true}) {
                BufferedImage candidateImage = inverted ? imageProcessor.invert(prepared) : prepared;
                List<String> modes = region.name().equals("collector-number") ? List.of("7", "8", "6", "11")
                        : region.name().startsWith("name") ? List.of("7", "8", "6", "11", "13")
                        : (region.name().startsWith("set-code") || region.name().equals("passcode"))
                            ? List.of("6", "7", "8", "11", "13") : List.of("6", "11", "13");
                for (String mode : modes) {
                    OcrEngine.OcrResult candidate = ocrEngine.recognize(candidateImage, mode, whitelist);
                    if (quality(candidate) > quality(best)) best = candidate;
                    if (!candidate.error().isBlank() && !candidate.error().startsWith("Tesseract no detectó texto"))
                        return new RegionRead(region.name(), crop, candidate);
                    if (("set-code".equals(region.name()) || "set-code-context".equals(region.name()))
                            && codeExtractor.extract(game, candidate.rawText()).confidence() >= .72)
                        return new RegionRead(region.name(), crop, candidate);
                    if (best.hasText() && best.confidence() >= 88) break;
                }
                if (best.hasText() && best.confidence() >= 88) break;
            }
            if (best.hasText() && best.confidence() >= 88) break;
        }
        return new RegionRead(region.name(), crop, best);
    }

    private static double quality(OcrEngine.OcrResult result) {
        return !result.hasText() ? -1 : result.confidence() + Math.min(24, result.normalizedText().length() * .35);
    }

    private static long longSetting(String property, String environment, long fallback) {
        String value = System.getProperty(property, System.getenv(environment));
        try { return value == null || value.isBlank() ? fallback : Math.max(150, Long.parseLong(value)); }
        catch (NumberFormatException ignored) { return fallback; }
    }

    private static void saveDebug(InventoryRepository.PendingCard card, BufferedImage page, List<RegionRead> regions,
                                  String state, double confidence, String reason,
                                  CardCodeExtractor.Extraction code) throws IOException {
        String configured = System.getProperty("stoqa.ocr.debugDir", System.getenv("STOQA_OCR_DEBUG_DIR"));
        if (configured == null || configured.isBlank()) return;
        String base = Path.of(card.fileName()).getFileName().toString().replaceAll("[^A-Za-z0-9._-]", "_");
        Path directory = Path.of(configured).resolve(card.game().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", ""))
                .resolve(base).resolve(String.format(Locale.ROOT, "page-%03d", card.pageNumber()));
        Files.createDirectories(directory);
        ImageIO.write(page, "png", directory.resolve("original.png").toFile());
        StringBuilder json = new StringBuilder("{\n  \"page\": ").append(card.pageNumber())
                .append(",\n  \"resolution\": \"").append(page.getWidth()).append("x").append(page.getHeight())
                .append("\",\n  \"state\": \"").append(jsonEscape(state)).append("\",\n  \"confidence\": ")
                .append(String.format(Locale.ROOT, "%.3f", confidence)).append(",\n  \"reason\": \"").append(jsonEscape(reason))
                .append("\",\n  \"normalizedCode\": \"").append(jsonEscape(code.normalizedCode()))
                .append("\",\n  \"expansionCode\": \"").append(jsonEscape(code.expansionCode()))
                .append("\",\n  \"collectorNumber\": \"").append(jsonEscape(code.collectorNumber()))
                .append("\",\n  \"setTotal\": \"").append(jsonEscape(code.setTotal())).append("\",\n  \"regions\": {");
        for (int i = 0; i < regions.size(); i++) {
            RegionRead region = regions.get(i);
            ImageIO.write(region.crop(), "png", directory.resolve(region.name() + "-region.png").toFile());
            if (i > 0) json.append(',');
            json.append("\n    \"").append(jsonEscape(region.name())).append("\": {\"raw\": \"")
                    .append(jsonEscape(region.result().rawText())).append("\", \"normalized\": \"")
                    .append(jsonEscape(region.result().normalizedText())).append("\", \"confidence\": ")
                    .append(String.format(Locale.ROOT, "%.2f", region.result().confidence())).append(", \"error\": \"")
                    .append(jsonEscape(region.result().error())).append("\"}");
        }
        json.append("\n  }\n}\n");
        Files.writeString(directory.resolve("ocr-result.json"), json.toString(), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static String jsonEscape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\r", "\\r").replace("\n", "\\n").replace("\t", "\\t");
    }

    public record RegionRead(String name, BufferedImage crop, OcrEngine.OcrResult result) {
        String rawText() { return result.rawText(); }
        double confidence() { return result.confidence(); }
    }

    private static String find(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text == null ? "" : text);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static String findTitle(String rawText) {
        if (rawText == null) return "";
        String normalizedText = rawText.replace("�", "'").replace("ï¿½", "'").replace("â€™", "'");
        for (String line : normalizedText.lines().map(String::trim).filter(s -> !s.isBlank()).limit(60).toList()) {
            String candidate = line.replaceAll("^[^\\p{L}0-9]+", "").replaceAll("[(（].*$", "")
                    .replaceAll("\\s+[£$#|]?\\d{1,3}\\.?\\s*$", "")
                    .replaceAll("[^\\p{L}0-9'’&:,!.? -]+$", "")
                    .replaceAll("(?<=\\p{L})\\.(?=\\s+\\p{L})", "")
                    .replaceAll("[\\s&|_-]+$", "").trim();
            if (TITLE_LINE.matcher(candidate.toUpperCase(Locale.ROOT)).matches()
                    && candidate.replaceAll("[^\\p{L}]", "").length() >= 6
                    && !candidate.toLowerCase(Locale.ROOT).contains("edition")) return candidate;
        }
        return "";
    }

    private static boolean hasPlausibleTitleShape(String title) {
        if (title == null || title.isBlank()) return false;
        String[] words = title.trim().split("\\s+");
        if (words.length > 7) return false;
        boolean hasSubstantialWord = false;
        int strayShortWords = 0;
        for (String word : words) {
            String letters = word.replaceAll("[^\\p{L}]", "");
            if (letters.length() >= 4) hasSubstantialWord = true;
            if (letters.length() <= 2 && !letters.isBlank()
                    && !Set.of("of", "to", "in", "a", "an").contains(letters.toLowerCase(Locale.ROOT))) {
                strayShortWords++;
            }
        }
        return hasSubstantialWord && strayShortWords <= 2;
    }

    public record PageAnalysis(Image preview, String rawText, String title, String passcode,
                               String collectorCode, CardCatalogProvider.CardMatch match,
                               CardPriceProvider.PriceQuote price, List<RegionRead> regions,
                               String recognitionState, double confidence, String reason,
                               String expansionCode, String collectorNumber, String setTotal) { }
}
