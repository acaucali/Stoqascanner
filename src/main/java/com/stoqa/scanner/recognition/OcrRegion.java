package com.stoqa.scanner.recognition;

/** Normalized card region; coordinates can be overridden without a code edit. */
public record OcrRegion(String name, double top, double bottom, double left, double right) {
    public OcrRegion {
        if (name == null || name.isBlank() || top < 0 || bottom > 1 || left < 0 || right > 1
                || bottom <= top || right <= left) throw new IllegalArgumentException("Invalid OCR region.");
    }

    public static OcrRegion configured(String key, OcrRegion defaults) {
        String property = "stoqa.ocr.region." + key;
        String env = "STOQA_OCR_REGION_" + key.replaceAll("([a-z])([A-Z])", "$1_$2")
                .replaceAll("[^A-Za-z0-9]", "_").toUpperCase(java.util.Locale.ROOT);
        String value = System.getProperty(property, System.getenv(env));
        if (value == null || value.isBlank()) return defaults;
        try {
            String[] parts = value.split(",");
            if (parts.length != 4) return defaults;
            return new OcrRegion(defaults.name, Double.parseDouble(parts[0].trim()), Double.parseDouble(parts[1].trim()),
                    Double.parseDouble(parts[2].trim()), Double.parseDouble(parts[3].trim()));
        } catch (IllegalArgumentException invalid) { return defaults; }
    }
}
