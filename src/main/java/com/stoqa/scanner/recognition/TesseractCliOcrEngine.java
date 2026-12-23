package com.stoqa.scanner.recognition;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Uses the locally installed Tesseract CLI, with no machine-specific required path. */
public final class TesseractCliOcrEngine implements OcrEngine {
    private final String executable;
    private final String language;
    private final Path tessdata;
    private final Duration timeout;

    public TesseractCliOcrEngine() {
        this.executable = configuredExecutable();
        this.language = setting("stoqa.ocr.language", "STOQA_OCR_LANGUAGE", "eng");
        String data = setting("stoqa.ocr.tessdata", "STOQA_TESSDATA", "");
        this.tessdata = data.isBlank() ? null : Path.of(data);
        this.timeout = Duration.ofSeconds(longSetting("stoqa.ocr.timeoutSeconds", "STOQA_OCR_TIMEOUT_SECONDS", 20));
    }

    @Override public OcrResult recognize(BufferedImage image, String psm, String whitelist)
            throws IOException, InterruptedException {
        if (executable == null) return new OcrResult("", "", 0, "Tesseract no está instalado o no se encontró en PATH.");
        Path input = Files.createTempFile("stoqa-ocr-region-", ".png");
        Path output = Files.createTempFile("stoqa-ocr-result-", ".tsv");
        Path errors = Files.createTempFile("stoqa-ocr-error-", ".txt");
        try {
            javax.imageio.ImageIO.write(image, "png", input.toFile());
            List<String> command = new ArrayList<>(List.of(executable, input.toString(), "stdout", "-l", language,
                    "--psm", psm, "tsv"));
            if (tessdata != null) { command.add("--tessdata-dir"); command.add(tessdata.toString()); }
            if (whitelist != null && !whitelist.isBlank()) {
                command.add("-c"); command.add("tessedit_char_whitelist=" + whitelist);
            }
            Process process = new ProcessBuilder(command).redirectOutput(output.toFile()).redirectError(errors.toFile()).start();
            if (!process.waitFor(timeout.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                return new OcrResult("", "", 0, "Tesseract superó el tiempo límite de " + timeout.toSeconds() + " s.");
            }
            if (process.exitValue() != 0) {
                String detail = Files.readString(errors, StandardCharsets.UTF_8).trim();
                return new OcrResult("", "", 0, detail.isBlank() ? "Tesseract terminó con código " + process.exitValue() : detail);
            }
            return parseTsv(Files.readString(output, StandardCharsets.UTF_8));
        } finally {
            Files.deleteIfExists(input); Files.deleteIfExists(output); Files.deleteIfExists(errors);
        }
    }

    static OcrResult parseTsv(String tsv) {
        StringBuilder text = new StringBuilder();
        double confidence = 0; int count = 0;
        String priorLine = "";
        for (String line : tsv.split("\\R")) {
            String[] columns = line.split("\\t", 12);
            if (columns.length < 12 || "level".equals(columns[0])) continue;
            String word = columns[11].trim();
            if (word.isBlank()) continue;
            String lineKey = String.join(":", columns[1], columns[2], columns[3], columns[4]);
            if (!text.isEmpty()) text.append(lineKey.equals(priorLine) ? ' ' : '\n');
            text.append(word);
            priorLine = lineKey;
            try {
                double score = Double.parseDouble(columns[10]);
                if (score >= 0) { confidence += score; count++; }
            } catch (NumberFormatException ignored) { }
        }
        String raw = text.toString().trim();
        return new OcrResult(raw, raw.replaceAll("\\s+", " ").trim(), count == 0 ? 0 : confidence / count,
                raw.isBlank() ? "Tesseract no detectó texto en el recorte." : "");
    }

    private static String configuredExecutable() {
        String configured = setting("stoqa.tesseract.path", "STOQA_TESSERACT", "");
        if (!configured.isBlank() && Files.isRegularFile(Path.of(configured))) return configured;
        String path = System.getenv("PATH");
        if (path != null) for (String directory : path.split(java.util.regex.Pattern.quote(java.io.File.pathSeparator))) {
            for (String name : List.of("tesseract", "tesseract.exe")) {
                Path candidate = Path.of(directory, name);
                if (Files.isRegularFile(candidate)) return candidate.toString();
            }
        }
        for (String root : new String[]{System.getenv("ProgramFiles"), System.getenv("ProgramFiles(x86)"), "/usr/bin", "/usr/local/bin"}) {
            if (root == null) continue;
            Path candidate = Path.of(root, "Tesseract-OCR", "tesseract.exe");
            if (Files.isRegularFile(candidate)) return candidate.toString();
        }
        return null;
    }
    private static String setting(String property, String env, String fallback) {
        String value = System.getProperty(property);
        if (value == null || value.isBlank()) value = System.getenv(env);
        return value == null || value.isBlank() ? fallback : value.trim();
    }
    private static long longSetting(String property, String env, long fallback) {
        try { return Math.max(1, Long.parseLong(setting(property, env, Long.toString(fallback)))); }
        catch (NumberFormatException ignored) { return fallback; }
    }
}
