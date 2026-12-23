package com.stoqa.scanner.pricing;

import java.io.IOException;
import java.time.Instant;
import java.util.Optional;

/** Price source extension point; providers must use a source's authorized interface. */
public interface CardPriceProvider {
    default Optional<PriceQuote> find(String cardName, String collectorCode, String rarity)
            throws IOException, InterruptedException {
        return find(cardName, collectorCode, "", rarity);
    }

    Optional<PriceQuote> find(String cardName, String collectorCode, String setName, String rarity)
            throws IOException, InterruptedException;

    record PriceQuote(Double lowestUsd, Double marketUsd, String source, String sourceUrl, Instant checkedAt) { }
}
