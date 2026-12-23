package com.stoqa.scanner.pricing;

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
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** TCGplayer API 1.39 adapter. Configure existing credentials in environment variables. */
public final class TcgplayerApiPriceProvider implements CardPriceProvider {
    private static final String API = "https://api.tcgplayer.com/v1.39.0";
    private final String publicKey = System.getenv("TCGPLAYER_PUBLIC_KEY");
    private final String privateKey = System.getenv("TCGPLAYER_PRIVATE_KEY");
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final ObjectMapper json = new ObjectMapper();
    private String bearerToken;
    private Instant tokenExpiresAt = Instant.EPOCH;

    public boolean isConfigured() {
        return publicKey != null && !publicKey.isBlank() && privateKey != null && !privateKey.isBlank();
    }

    @Override public Optional<PriceQuote> find(String cardName, String collectorCode, String setName, String rarity)
            throws IOException, InterruptedException {
        if (!isConfigured() || blank(cardName)) return Optional.empty();
        String name = cardName.trim();
        String code = blank(collectorCode) ? "" : collectorCode.trim().toUpperCase(Locale.ROOT);
        JsonNode products = get(API + "/catalog/products?categoryId=2&productTypes=Cards&limit=100&getExtendedFields=true&productName=" + enc(name)).path("results");
        LinkedHashSet<String> productIds = new LinkedHashSet<>();
        for (JsonNode product : products) {
            String productName = product.path("name").asText("");
            if (!normalize(productName).contains(normalize(name))) continue;
            JsonNode fields = product.path("extendedData");
            List<String> values = new ArrayList<>();
            values.add(productName);
            if (fields.isArray()) values.addAll(fields.findValuesAsText("value"));
            boolean codeMatches = blank(code) || values.stream().anyMatch(value -> normalize(value).contains(normalize(code)));
            if (!codeMatches) continue;
            boolean setMatches = blank(setName)
                    || values.stream().anyMatch(value -> normalize(value).contains(normalize(setName)));
            if (!setMatches) continue;
            boolean rarityMatches = blank(rarity)
                    || values.stream().anyMatch(value -> normalize(value).contains(normalize(rarity)));
            if (!rarityMatches) continue;
            String id = product.path("productId").asText("");
            if (!id.isBlank()) productIds.add(id);
        }
        if (productIds.size() != 1) return Optional.empty(); // Never select a random variant when data is ambiguous.
        String productId = productIds.iterator().next();
        JsonNode prices = get(API + "/pricing/product/" + productId).path("results");
        for (JsonNode price : prices) {
            Double low = decimal(price.path("lowPrice"));
            Double market = decimal(price.path("marketPrice"));
            String listingQuery = String.join(" ", java.util.Arrays.stream(new String[]{name, code, setName, rarity})
                    .filter(value -> !blank(value)).toList());
            String listing = "https://www.tcgplayer.com/search/yugioh/product?q=" + enc(listingQuery);
            return Optional.of(new PriceQuote(low, market, "TCGplayer API", listing, Instant.now()));
        }
        return Optional.empty();
    }

    private JsonNode get(String url) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json").header("Authorization", "bearer " + token()).GET().build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 401) {
            bearerToken = null;
            request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
                    .header("Accept", "application/json").header("Authorization", "bearer " + token()).GET().build();
            response = client.send(request, HttpResponse.BodyHandlers.ofString());
        }
        if (response.statusCode() != 200) throw new IOException("TCGplayer API respondió HTTP " + response.statusCode() + ". Verifica acceso y credenciales.");
        return json.readTree(response.body());
    }

    private synchronized String token() throws IOException, InterruptedException {
        if (bearerToken != null && Instant.now().isBefore(tokenExpiresAt.minusSeconds(30))) return bearerToken;
        String body = "grant_type=client_credentials&client_id=" + enc(publicKey) + "&client_secret=" + enc(privateKey);
        HttpRequest request = HttpRequest.newBuilder(URI.create("https://api.tcgplayer.com/token"))
                .timeout(Duration.ofSeconds(15)).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) throw new IOException("No fue posible autenticar con TCGplayer API (HTTP " + response.statusCode() + ").");
        JsonNode token = json.readTree(response.body());
        bearerToken = token.path("access_token").asText("");
        if (bearerToken.isBlank()) throw new IOException("TCGplayer API no devolvió un token de acceso.");
        tokenExpiresAt = Instant.now().plusSeconds(Math.max(60, token.path("expires_in").asLong(3600)));
        return bearerToken;
    }

    private static Double decimal(JsonNode value) { return value.isNumber() ? value.asDouble() : null; }
    private static String normalize(String value) {
        return value == null ? "" : value.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }
    private static boolean blank(String value) { return value == null || value.isBlank(); }
    private static String enc(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
}
