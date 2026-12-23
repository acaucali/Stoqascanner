package com.stoqa.scanner.recognition;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Contextual card-code parsing; numeric OCR corrections are limited to numeric fields. */
public final class CardCodeExtractor {
    private static final Pattern POKEMON_WITH_LANGUAGE = Pattern.compile(
            "(?i)(?<![A-Z0-9])([A-Z0-9]{2,5})\\s+([A-Z]{2})\\s*([0-9OISB]{1,3})\\s*[/|lI]\\s*([0-9OISB]{1,3})(?![0-9OISB])");
    private static final Pattern POKEMON_WITHOUT_LANGUAGE = Pattern.compile(
            "(?i)(?<![A-Z0-9])([A-Z0-9]{2,5})\\s+([0-9OISB]{1,3})\\s*[/|lI]\\s*([0-9OISB]{1,3})(?![0-9OISB])");
    private static final Pattern NUMBER_ONLY = Pattern.compile("(?i)(?<![0-9OISB])([0-9OISB]{1,3})\\s*[/|lI]\\s*([0-9OISB]{1,3})(?![0-9OISB])");
    private static final Pattern YUGIOH_SET = Pattern.compile("(?i)\\b([A-Z0-9]{3,8})\\s*[-–—]?\\s*([A-Z]{2,3})\\s*[-–—]?\\s*([0-9][0-9A-Z]{1,3})\\b");
    private static final Pattern PASSCODE = Pattern.compile("(?<!\\d)(\\d{8})(?!\\d)");

    public Extraction extract(String game, String raw) {
        String text = raw == null ? "" : raw.replace('／', '/').replace('⁄', '/').replace('|', '/');
        boolean pokemon = game != null && game.toLowerCase(Locale.ROOT).contains("pok");
        if (pokemon) {
            Matcher full = POKEMON_WITH_LANGUAGE.matcher(text);
            if (full.find()) {
                String set = full.group(1).toUpperCase(Locale.ROOT);
                String language = full.group(2).toUpperCase(Locale.ROOT);
                String number = digits(full.group(3)), total = digits(full.group(4));
                return new Extraction(set + " " + language + " " + number + "/" + total,
                        set, language, number, total, "", 1.0, "Set, idioma y número detectados.");
            }
            Matcher noLanguage = POKEMON_WITHOUT_LANGUAGE.matcher(text);
            if (noLanguage.find()) {
                String set = noLanguage.group(1).toUpperCase(Locale.ROOT);
                String number = digits(noLanguage.group(2)), total = digits(noLanguage.group(3));
                return new Extraction(set + " " + number + "/" + total,
                        set, "", number, total, "", 0.72, "Código y numeración detectados; falta validar el idioma.");
            }
            Matcher number = NUMBER_ONLY.matcher(text);
            while (number.find()) {
                String n = digits(number.group(1)), total = digits(number.group(2));
                if (n.replaceFirst("^0+", "").isBlank()) continue;
                return new Extraction(n + "/" + total, "", "", n, total, "", 0.35,
                        "Se leyó la numeración, pero no el código de expansión ni el idioma.");
            }
        } else {
            Matcher set = YUGIOH_SET.matcher(text);
            if (set.find()) {
                String expansion = set.group(1).toUpperCase(Locale.ROOT);
                String language = set.group(2).toUpperCase(Locale.ROOT);
                String collector = set.group(3).toUpperCase(Locale.ROOT);
                return new Extraction(expansion + "-" + language + collector, expansion, language,
                        collector, "", passcode(text), 1.0, "Código de set y número detectados.");
            }
        }
        return new Extraction("", "", "", "", "", passcode(text), 0,
                pokemon ? "No se reconoció el código completo de colección." : "No se reconoció el código de set.");
    }

    private static String digits(String text) {
        return text.toUpperCase(Locale.ROOT).replace('O', '0').replace('I', '1').replace('S', '5').replace('B', '8');
    }
    private static String passcode(String text) { Matcher m = PASSCODE.matcher(text); return m.find() ? m.group(1) : ""; }

    public record Extraction(String normalizedCode, String expansionCode, String language,
                             String collectorNumber, String setTotal, String passcode,
                             double confidence, String reason) { }
}
