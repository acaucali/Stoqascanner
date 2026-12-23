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
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Pokemon catalog and TCGplayer prices from the public Pokemon TCG API. */
public final class PokemonCatalogProvider implements CardCatalogProvider {
    private static final String API = "https://api.pokemontcg.io/v2/cards";
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper json = new ObjectMapper();
    private final ConcurrentHashMap<String, Optional<CardMatch>> cache = new ConcurrentHashMap<>();

    @Override public Optional<CardMatch> find(String game, String cardName, String passcode, String collectorCode,
                                               String referenceRarity) throws IOException, InterruptedException {
        if (game == null || !game.toLowerCase(Locale.ROOT).contains("pok")) return Optional.empty();
        String name = clean(cardName);
        String code = clean(collectorCode).toUpperCase(Locale.ROOT);
        if (name.isBlank()) return Optional.empty();
        String key = name.toLowerCase(Locale.ROOT) + "|" + code;
        Optional<CardMatch> cached = cache.get(key);
        if (cached != null) return cached;

        String query = "name:\"" + name.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        URI uri = URI.create(API + "?q=" + enc(query) + "&pageSize=250");
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(12))
                .header("Accept", "application/json").header("User-Agent", "StoqaCardScanner/0.1").GET().build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 404 || response.statusCode() == 400) return Optional.empty();
        if (response.statusCode() != 200) throw new IOException("El catalogo Pokemon respondio HTTP " + response.statusCode());
        JsonNode cards = json.readTree(response.body()).path("data");
        JsonNode chosen = null;
        for (JsonNode card : cards) {
            if (!similar(name, card.path("name").asText())) continue;
            if (chosen == null) chosen = card;
            if (codeMatches(code, card)) { chosen = card; break; }
        }
        Optional<CardMatch> result = chosen == null ? Optional.empty() : Optional.of(toMatch(chosen, code));
        cache.putIfAbsent(key, result);
        return result;
    }

    private static CardMatch toMatch(JsonNode card, String fallbackCode) {
        JsonNode set = card.path("set");
        String number = card.path("number").asText("");
        String setId = set.path("id").asText("");
        String code = fallbackCode.isBlank() ? setId + " " + number : fallbackCode;
        String rarity = card.path("rarity").asText("");
        String image = card.path("images").path("small").asText("");
        String url = card.path("tcgplayer").path("url").asText("");
        String language = fallbackCode.matches("(?i).*\\b(EN|ES|JP|FR|DE|IT|PT)\\b.*")
                ? fallbackCode.replaceAll("(?i).*\\b(EN|ES|JP|FR|DE|IT|PT)\\b.*", "$1").toUpperCase(Locale.ROOT) : "";
        return new CardMatch(card.path("name").asText(""), card.path("id").asText(""), code,
                set.path("name").asText(""), language, rarity, image, url, codeMatches(fallbackCode, card), highestTcgplayerMarket(card));
    }

    private static Double highestTcgplayerMarket(JsonNode card) {
        JsonNode prices = card.path("tcgplayer").path("prices");
        Double highest = null;
        var fields = prices.fields();
        while (fields.hasNext()) {
            // TCGplayer's high field is the top listed outlier. Use the highest
            // market value across variants to avoid isolated, extreme asks.
            JsonNode market = fields.next().getValue().path("market");
            if (!market.isNumber()) continue;
            double value = market.asDouble();
            if (Double.isFinite(value) && value > 0 && (highest == null || value > highest)) highest = value;
        }
        return highest;
    }

    private static boolean codeMatches(String code, JsonNode card) {
        if (code.isBlank()) return false;
        java.util.regex.Matcher printed = java.util.regex.Pattern.compile(
                "(?i)^\\s*[A-Z0-9]{2,5}\\s+[A-Z]{2}\\s*([0-9]{1,3})\\s*/\\s*([0-9]{1,3})\\s*$").matcher(code);
        if (!printed.find()) return false;
        String printedNumber = printed.group(1).replaceFirst("^0+(?!$)", "");
        String printedTotal = printed.group(2).replaceFirst("^0+(?!$)", "");
        String catalogNumber = card.path("number").asText("").replaceFirst("^0+(?!$)", "");
        String catalogTotal = card.path("set").path("printedTotal").asText("").replaceFirst("^0+(?!$)", "");
        java.util.regex.Matcher setCode = java.util.regex.Pattern.compile("(?i)^\\s*([A-Z0-9]{2,5})\\s+([A-Z]{2})").matcher(code);
        String printedSet = setCode.find() ? normalize(setCode.group(1)) : "";
        String catalogSet = normalize(card.path("set").path("ptcgoCode").asText(""));
        return printedNumber.equals(catalogNumber) && printedTotal.equals(catalogTotal)
                && !printedSet.isBlank() && printedSet.equals(catalogSet);
    }

    private static boolean similar(String first, String second) {
        String left = normalize(first), right = normalize(second);
        if (left.equals(right)) return true;
        int longest = Math.max(left.length(), right.length());
        return longest >= 5 && 1.0 - (double) distance(left, right) / longest >= 0.78;
    }
    private static int distance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        for (int i = 0; i <= b.length(); i++) prev[i] = i;
        for (int i = 1; i <= a.length(); i++) {
            int[] next = new int[b.length() + 1]; next[0] = i;
            for (int j = 1; j <= b.length(); j++) next[j] = Math.min(Math.min(next[j - 1] + 1, prev[j] + 1), prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            prev = next;
        }
        return prev[b.length()];
    }
    private static String normalize(String value) { return clean(value).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", ""); }
    private static String clean(String value) { return value == null ? "" : value.trim(); }
    private static String enc(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
}
