package com.stoqa.scanner.recognition;

import java.io.IOException;
import java.util.Optional;

public interface CardCatalogProvider {
    Optional<CardMatch> find(String game, String cardName, String passcode, String collectorCode, String referenceRarity)
            throws IOException, InterruptedException;

    record CardMatch(String name, String passcode, String collectorCode, String setName,
                     String language, String rarity, String imageUrl, String catalogUrl,
                     boolean exactPrinting, Double referencePriceUsd) { }
}
