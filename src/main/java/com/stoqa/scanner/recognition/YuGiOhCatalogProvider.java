package com.stoqa.scanner.recognition;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Yu-Gi-Oh! catalog lookup backed by YGOPRODeck's public API. */
public final class YuGiOhCatalogProvider implements CardCatalogProvider {
    private static final String API = "https://db.ygoprodeck.com/api/v7/cardinfo.php";
    private static final String CARD_BASE = "https://ygoprodeck.com/card/";
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper json = new ObjectMapper();
    private final ConcurrentHashMap<String, Optional<CardMatch>> cache = new ConcurrentHashMap<>();

    @Override public Optional<CardMatch> find(String game, String cardName, String passcode, String collectorCode,
                                               String referenceRarity) throws IOException, InterruptedException {
        if (game == null || !game.toLowerCase(Locale.ROOT).contains("yu")) return Optional.empty();
        String exactCode = clean(collectorCode).toUpperCase(Locale.ROOT);
        String id = clean(passcode).replaceAll("\\D", "");
        String name = clean(cardName);
        if (id.isBlank() && name.isBlank()) return Optional.empty();

        String key = String.join("|", id, name.toLowerCase(Locale.ROOT), exactCode, normalize(referenceRarity));
        Optional<CardMatch> cached = cache.get(key);
        if (cached != null) return cached;

        Optional<CardMatch> result = Optional.empty();
        // Try the numeric passcode first; if it is absent from the catalog, retry by the OCR title.
        if (!id.isBlank()) result = query("id=" + enc(id), name, id, exactCode, referenceRarity, false);
        if (!name.isBlank() && result.isEmpty()) {
            Optional<CardMatch> byName = query("fname=" + enc(name), name, id, exactCode, referenceRarity, true);
            if (byName.isPresent()) result = byName;
        }
        cache.putIfAbsent(key, result);
        return result;
    }

    private Optional<CardMatch> query(String query, String fallbackName, String fallbackId, String exactCode,
                                      String referenceRarity, boolean requireNameMatch) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(API + "?" + query))
                .timeout(Duration.ofSeconds(8)).header("Accept", "application/json")
                .header("User-Agent", "StoqaCardScanner/0.1").GET().build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 404 || response.statusCode() == 400) return Optional.empty();
        if (response.statusCode() != 200) throw new IOException("El catálogo Yu-Gi-Oh! respondió HTTP " + response.statusCode());
        JsonNode cards = json.readTree(response.body()).path("data");
        if (!cards.isArray() || cards.isEmpty()) return Optional.empty();
        JsonNode card = cards.get(0);
        String officialName = card.path("name").asText(fallbackName);
        String officialId = card.path("id").asText(fallbackId);
        if (requireNameMatch && !namesAreSimilar(fallbackName, officialName)) return Optional.empty();
        if (!requireNameMatch && !fallbackId.equals(officialId)) return Optional.empty();
        String image = card.path("card_images").path(0).path("image_url_small").asText("");
        JsonNode sets = card.path("card_sets");

        List<JsonNode> matchingSets = new ArrayList<>();
        Set<String> matchingRarities = new HashSet<>();
        if (sets.isArray() && !exactCode.isBlank()) {
            for (JsonNode set : sets) {
                if (exactCode.equalsIgnoreCase(set.path("set_code").asText())) {
                    matchingSets.add(set);
                    matchingRarities.add(set.path("set_rarity").asText(""));
                }
            }
        } else if (sets.isArray() && !clean(referenceRarity).isBlank()) {
            for (JsonNode set : sets) {
                if (sameRarity(set.path("set_rarity").asText(""), referenceRarity)) matchingSets.add(set);
            }
        }

        JsonNode chosen = null;
        Set<String> candidateSetCodes = new HashSet<>();
        matchingSets.forEach(set -> candidateSetCodes.add(set.path("set_code").asText("")));
        if (matchingSets.size() == 1 || (matchingSets.size() > 1
                && (!exactCode.isBlank() ? matchingRarities.size() == 1 : candidateSetCodes.size() == 1))) {
            chosen = matchingSets.getFirst();
        } else if (!matchingSets.isEmpty() && !clean(referenceRarity).isBlank()) {
            List<JsonNode> rarityMatches = matchingSets.stream()
                    .filter(set -> sameRarity(set.path("set_rarity").asText(""), referenceRarity)).toList();
            Set<String> selectedRarities = new HashSet<>();
            rarityMatches.forEach(set -> selectedRarities.add(set.path("set_rarity").asText("")));
            if (!rarityMatches.isEmpty() && selectedRarities.size() == 1) chosen = rarityMatches.getFirst();
        }

        boolean exactPrinting = chosen != null && !exactCode.isBlank()
                && exactCode.equalsIgnoreCase(chosen.path("set_code").asText());
        String code = chosen == null ? exactCode : chosen.path("set_code").asText(exactCode);
        String setName = chosen == null ? "" : chosen.path("set_name").asText("");
        String rarity = chosen == null ? "" : chosen.path("set_rarity").asText("");
        String language = code.matches(".*-[A-Z]{2}\\d{2,4}$") ? code.replaceAll(".*-([A-Z]{2})\\d{2,4}$", "$1") : "";
        Double highestRarityPrice = exactPrinting ? highestSetPrice(sets, referenceRarity) : null;
        return Optional.of(new CardMatch(officialName, officialId, code, setName, language, rarity,
                image, CARD_BASE + officialId, exactPrinting, highestRarityPrice));
    }

    private static Double highestSetPrice(JsonNode sets, String referenceRarity) {
        if (sets == null || !sets.isArray() || clean(referenceRarity).isBlank()) return null;
        Double highest = null;
        for (JsonNode set : sets) {
            if (!sameRarity(set.path("set_rarity").asText(""), referenceRarity)) continue;
            Double price = decimal(set.path("set_price"));
            if (price != null && (highest == null || price > highest)) highest = price;
        }
        return highest;
    }

    private static boolean sameRarity(String catalogRarity, String selectedRarity) {
        String catalog = normalize(catalogRarity);
        String selected = normalize(selectedRarity);
        catalog = canonicalRarity(catalog);
        selected = canonicalRarity(selected);
        return !catalog.isBlank() && !selected.isBlank() && (catalog.equals(selected)
                || catalog.startsWith(selected) || selected.startsWith(catalog));
    }

    private static String canonicalRarity(String rarity) {
        return switch (rarity) {
            case "comun" -> "common";
            case "infrecuente" -> "uncommon";
            case "rara" -> "rare";
            case "superrara" -> "superrare";
            case "ultrarara" -> "ultrarare";
            case "rarasecreta", "secreta" -> "secretrare";
            case "raraholografica", "holo" -> "holo";
            default -> rarity;
        };
    }

    private static String normalize(String value) {
        return clean(value).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static boolean namesAreSimilar(String ocrName, String catalogName) {
        String left = normalize(ocrName);
        String right = normalize(catalogName);
        if (left.length() < 6 || right.length() < 6) return false;
        int longest = Math.max(left.length(), right.length());
        return 1.0 - (double) editDistance(left, right) / longest >= 0.72;
    }

    private static int editDistance(String left, String right) {
        int[] previous = new int[right.length() + 1];
        for (int column = 0; column <= right.length(); column++) previous[column] = column;
        for (int row = 1; row <= left.length(); row++) {
            int[] current = new int[right.length() + 1];
            current[0] = row;
            for (int column = 1; column <= right.length(); column++) {
                int substitution = previous[column - 1] + (left.charAt(row - 1) == right.charAt(column - 1) ? 0 : 1);
                current[column] = Math.min(substitution, Math.min(previous[column] + 1, current[column - 1] + 1));
            }
            previous = current;
        }
        return previous[right.length()];
    }

    private static String clean(String value) { return value == null ? "" : value.trim(); }
    private static Double decimal(JsonNode value) {
        if (value == null || value.isMissingNode() || value.isNull()) return null;
        try {
            double parsed = Double.parseDouble(value.asText().trim());
            return Double.isFinite(parsed) && parsed > 0 ? parsed : null;
        } catch (NumberFormatException ignored) { return null; }
    }
    private static String enc(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
}
