package com.stoqa.scanner.inventory;

import com.stoqa.scanner.persistence.Database;
import com.stoqa.scanner.upload.BackupNameCsv;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public final class InventoryRepository {
    private final Database database;

    public InventoryRepository(Database database) { this.database = database; }

    public List<PendingCard> pendingCards(String search) throws SQLException {
        String sql = """
                SELECT c.id AS upload_card_id, u.upload_number, u.source_file_name, u.game,
                       u.reference_rarity, c.page_number, f.stored_path, f.backup_names_path
                FROM upload_cards c
                JOIN uploads u ON u.id = c.upload_id
                JOIN uploaded_files f ON f.upload_id = u.id
                WHERE c.identification_status <> 'IDENTIFIED'
                  AND (? = '' OR LOWER(u.source_file_name) LIKE ? OR LOWER(u.upload_number) LIKE ?
                       OR LOWER(u.game) LIKE ? OR LOWER(u.reference_rarity) LIKE ?)
                ORDER BY u.created_at DESC, u.id DESC, c.page_number
                LIMIT 1000
                """;
        String term = search == null ? "" : search.trim().toLowerCase();
        try (Connection connection = database.openConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, term);
            for (int i = 2; i <= 5; i++) statement.setString(i, "%" + term + "%");
            try (ResultSet result = statement.executeQuery()) {
                List<PendingCard> cards = new ArrayList<>();
                while (result.next()) cards.add(new PendingCard(
                        result.getLong("upload_card_id"), result.getString("upload_number"),
                        result.getString("source_file_name"), result.getString("game"),
                        result.getString("reference_rarity"), result.getInt("page_number"),
                        result.getString("stored_path"), readBackupName(result.getString("backup_names_path"), result.getInt("page_number"))));
                return cards;
            }
        }
    }

    private static String readBackupName(String path, int pageNumber) throws SQLException {
        if (path == null || path.isBlank()) return "";
        try {
            java.util.List<String> rows = BackupNameCsv.readRows(java.nio.file.Path.of(path));
            if (rows.isEmpty()) return "";
            if (pageNumber < 1 || pageNumber > rows.size()) return "";
            return BackupNameCsv.cardName(rows.get(pageNumber - 1));
        } catch (java.io.IOException | RuntimeException e) {
            throw new SQLException("No se pudo leer el nombre de respaldo de la página " + pageNumber + ".", e);
        }
    }

    public List<InventoryCard> inventory(String search) throws SQLException {
        String sql = """
                SELECT p.id AS printing_id, c.canonical_name, c.catalog_identifier, c.game,
                       p.set_name, p.language, p.rarity, SUM(uc.quantity) AS quantity,
                       MAX(uc.unit_price) AS unit_price, uc.currency,
                       CASE WHEN MAX(uc.unit_price) IS NULL OR MAX(uc.unit_price) <= 0 THEN MAX(uc.review_suggested) ELSE 0 END AS review_suggested,
                       GROUP_CONCAT(DISTINCT u.upload_number) AS upload_numbers,
                       (SELECT f.stored_path FROM upload_cards thumb JOIN uploaded_files f ON f.upload_id = thumb.upload_id
                        WHERE thumb.printing_id = p.id AND thumb.identification_status = 'IDENTIFIED' ORDER BY thumb.id LIMIT 1) AS preview_pdf_path,
                       (SELECT thumb.page_number FROM upload_cards thumb
                        WHERE thumb.printing_id = p.id AND thumb.identification_status = 'IDENTIFIED' ORDER BY thumb.id LIMIT 1) AS preview_page_number
                FROM upload_cards uc
                JOIN card_printings p ON p.id = uc.printing_id
                JOIN cards c ON c.id = p.card_id
                JOIN uploads u ON u.id = uc.upload_id
                WHERE uc.identification_status = 'IDENTIFIED'
                  AND (? = '' OR LOWER(c.canonical_name) LIKE ? OR LOWER(COALESCE(c.catalog_identifier,'')) LIKE ?
                       OR LOWER(c.game) LIKE ? OR LOWER(COALESCE(p.set_name,'')) LIKE ?
                       OR LOWER(COALESCE(p.rarity,'')) LIKE ? OR LOWER(u.upload_number) LIKE ?)
                GROUP BY p.id, uc.currency
                ORDER BY c.game, c.canonical_name
                LIMIT 1000
                """;
        String term = search == null ? "" : search.trim().toLowerCase();
        try (Connection connection = database.openConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, term);
            for (int i = 2; i <= 7; i++) statement.setString(i, "%" + term + "%");
            try (ResultSet result = statement.executeQuery()) {
                List<InventoryCard> cards = new ArrayList<>();
                while (result.next()) cards.add(new InventoryCard(
                        result.getLong("printing_id"), result.getString("canonical_name"),
                        result.getString("catalog_identifier"), result.getString("game"),
                        result.getString("set_name"), result.getString("language"),
                        result.getString("rarity"), result.getInt("quantity"),
                        result.getObject("unit_price") == null ? null : result.getDouble("unit_price"),
                        result.getString("currency"), result.getString("upload_numbers"),
                        result.getString("preview_pdf_path"), result.getInt("preview_page_number"),
                        result.getInt("review_suggested") != 0));
                return cards;
            }
        }
    }

    public void identify(long uploadCardId, Identification identification) throws SQLException {
        String name = clean(identification.name());
        String game = clean(identification.game());
        String set = clean(identification.setName());
        String language = clean(identification.language());
        String rarity = clean(identification.rarity());
        String code = clean(identification.code());
        if (name.isBlank()) throw new IllegalArgumentException("Escribe el nombre de la carta.");
        if (game.isBlank()) throw new IllegalArgumentException("El cargue no tiene un juego asignado.");
        if (rarity.isBlank()) throw new IllegalArgumentException("Escribe o selecciona la rareza.");
        if (identification.quantity() < 1) throw new IllegalArgumentException("La cantidad debe ser al menos 1.");
        Double price = identification.unitPrice();
        String currency = clean(identification.currency()).toUpperCase();
        if (price != null && (!Double.isFinite(price) || price < 0)) throw new IllegalArgumentException("El precio debe ser un valor positivo.");
        if (price != null && !currency.equals("USD") && !currency.equals("COP")) throw new IllegalArgumentException("Selecciona USD o COP para el precio.");
        if (price == null) currency = null;

        try (Connection connection = database.openConnection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement check = connection.prepareStatement("SELECT 1 FROM upload_cards WHERE id = ? AND identification_status <> 'IDENTIFIED'")) {
                    check.setLong(1, uploadCardId);
                    try (ResultSet result = check.executeQuery()) {
                        if (!result.next()) throw new IllegalArgumentException("Esta carta ya fue revisada o el cargue fue eliminado.");
                    }
                }
                long cardId = findOrCreateCard(connection, game, name, code);
                long printingId = findOrCreatePrinting(connection, cardId, set, language, rarity);
                try (PreparedStatement update = connection.prepareStatement("UPDATE upload_cards SET printing_id = ?, identification_status = 'IDENTIFIED', quantity = ?, unit_price = ?, currency = ?, review_suggested = ? WHERE id = ?")) {
                    update.setLong(1, printingId);
                    update.setInt(2, identification.quantity());
                    if (price == null) update.setNull(3, java.sql.Types.REAL); else update.setDouble(3, price);
                    if (currency == null) update.setNull(4, java.sql.Types.VARCHAR); else update.setString(4, currency);
                    update.setInt(5, identification.reviewSuggested() ? 1 : 0);
                    update.setLong(6, uploadCardId);
                    update.executeUpdate();
                }
                connection.commit();
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(true);
            }
        }
    }

    public void consolidateExactNameCopies() throws SQLException {
        try (Connection connection = database.openConnection()) {
            connection.setAutoCommit(false);
            try {
                record Duplicate(String game, String name, long primaryCard, String code) { }
                List<Duplicate> duplicates = new ArrayList<>();
                String findDuplicates = """
                        SELECT c.game, MIN(c.canonical_name) AS canonical_name, MIN(c.id) AS primary_card,
                               COALESCE(MAX(NULLIF(c.catalog_identifier, '')), '') AS any_code
                        FROM cards c JOIN card_printings p ON p.card_id = c.id
                        JOIN upload_cards uc ON uc.printing_id = p.id
                        WHERE uc.identification_status = 'IDENTIFIED' AND c.canonical_name IS NOT NULL
                        GROUP BY c.game, LOWER(TRIM(c.canonical_name))
                        HAVING COUNT(DISTINCT c.id) > 1 OR COUNT(DISTINCT p.id) > 1
                        """;
                try (PreparedStatement statement = connection.prepareStatement(findDuplicates);
                     ResultSet result = statement.executeQuery()) {
                    while (result.next()) duplicates.add(new Duplicate(result.getString("game"), result.getString("canonical_name"),
                            result.getLong("primary_card"), result.getString("any_code")));
                }
                for (Duplicate duplicate : duplicates) {
                    long targetPrinting;
                    try (PreparedStatement statement = connection.prepareStatement("SELECT id FROM card_printings WHERE card_id = ? ORDER BY id LIMIT 1")) {
                        statement.setLong(1, duplicate.primaryCard());
                        try (ResultSet result = statement.executeQuery()) {
                            if (!result.next()) continue;
                            targetPrinting = result.getLong(1);
                        }
                    }
                    try (PreparedStatement statement = connection.prepareStatement("UPDATE cards SET catalog_identifier = COALESCE(NULLIF(catalog_identifier,''), NULLIF(?,'')) WHERE id = ?")) {
                        statement.setString(1, duplicate.code()); statement.setLong(2, duplicate.primaryCard()); statement.executeUpdate();
                    }
                    String matchingPrintings = "SELECT p.id FROM card_printings p JOIN cards c ON c.id=p.card_id WHERE c.game=? AND LOWER(TRIM(c.canonical_name))=LOWER(TRIM(?))";
                    try (PreparedStatement statement = connection.prepareStatement("UPDATE upload_cards SET printing_id = ? WHERE printing_id IN (" + matchingPrintings + ")")) {
                        statement.setLong(1, targetPrinting); statement.setString(2, duplicate.game()); statement.setString(3, duplicate.name()); statement.executeUpdate();
                    }
                    try (PreparedStatement statement = connection.prepareStatement("DELETE FROM card_printings WHERE card_id IN (SELECT id FROM cards WHERE game=? AND LOWER(TRIM(canonical_name))=LOWER(TRIM(?))) AND id <> ?")) {
                        statement.setString(1, duplicate.game()); statement.setString(2, duplicate.name()); statement.setLong(3, targetPrinting); statement.executeUpdate();
                    }
                    try (PreparedStatement statement = connection.prepareStatement("DELETE FROM cards WHERE game=? AND LOWER(TRIM(canonical_name))=LOWER(TRIM(?)) AND id <> ?")) {
                        statement.setString(1, duplicate.game()); statement.setString(2, duplicate.name()); statement.setLong(3, duplicate.primaryCard()); statement.executeUpdate();
                    }
                }
                connection.commit();
            } catch (SQLException | RuntimeException error) {
                connection.rollback(); throw error;
            } finally { connection.setAutoCommit(true); }
        }
    }

    public void updateInventory(long printingId, Identification identification) throws SQLException {
        String name = clean(identification.name());
        String game = clean(identification.game());
        String set = clean(identification.setName());
        String language = clean(identification.language());
        String rarity = clean(identification.rarity());
        String code = clean(identification.code());
        String currency = clean(identification.currency()).toUpperCase();
        Double price = identification.unitPrice();
        if (name.isBlank() || game.isBlank() || rarity.isBlank()) throw new IllegalArgumentException("Nombre, juego y rareza son obligatorios.");
        if (identification.quantity() < 1) throw new IllegalArgumentException("La cantidad debe ser al menos 1.");
        if (price == null || !Double.isFinite(price) || price < 0) throw new IllegalArgumentException("El precio debe ser cero o mayor.");
        if (!currency.equals("USD") && !currency.equals("COP")) throw new IllegalArgumentException("Selecciona USD o COP para el precio.");

        try (Connection connection = database.openConnection()) {
            connection.setAutoCommit(false);
            try {
                long cardId;
                try (PreparedStatement query = connection.prepareStatement("SELECT card_id FROM card_printings WHERE id = ?")) {
                    query.setLong(1, printingId);
                    try (ResultSet result = query.executeQuery()) {
                        if (!result.next()) throw new IllegalArgumentException("La carta ya no existe en el inventario.");
                        cardId = result.getLong(1);
                    }
                }
                try (PreparedStatement update = connection.prepareStatement("UPDATE cards SET game = ?, canonical_name = ?, catalog_identifier = ? WHERE id = ?")) {
                    update.setString(1, game); update.setString(2, name); update.setString(3, code.isBlank() ? null : code);
                    update.setLong(4, cardId); update.executeUpdate();
                }
                try (PreparedStatement update = connection.prepareStatement("UPDATE card_printings SET set_name = ?, language = ?, rarity = ? WHERE id = ?")) {
                    update.setString(1, set.isBlank() ? null : set); update.setString(2, language.isBlank() ? null : language);
                    update.setString(3, rarity); update.setLong(4, printingId); update.executeUpdate();
                }
                List<Long> uploadCardIds = new ArrayList<>();
                try (PreparedStatement query = connection.prepareStatement("SELECT id FROM upload_cards WHERE printing_id = ? ORDER BY id")) {
                    query.setLong(1, printingId);
                    try (ResultSet result = query.executeQuery()) { while (result.next()) uploadCardIds.add(result.getLong(1)); }
                }
                for (int i = 0; i < uploadCardIds.size(); i++) {
                    int rowQuantity = i == 0
                            ? (identification.quantity() >= uploadCardIds.size() ? identification.quantity() - uploadCardIds.size() + 1 : identification.quantity())
                            : (identification.quantity() >= uploadCardIds.size() ? 1 : 0);
                    try (PreparedStatement update = connection.prepareStatement("UPDATE upload_cards SET quantity = ?, unit_price = ?, currency = ?, review_suggested = 0 WHERE id = ?")) {
                        update.setInt(1, rowQuantity); update.setDouble(2, price); update.setString(3, currency);
                        update.setLong(4, uploadCardIds.get(i)); update.executeUpdate();
                    }
                }
                connection.commit();
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            } finally { connection.setAutoCommit(true); }
        }
    }

    public void zeroMissingPricesForIdentifiedCards() throws SQLException {
        try (Connection connection = database.openConnection();
             PreparedStatement statement = connection.prepareStatement("UPDATE upload_cards SET unit_price = 0, currency = 'USD' WHERE identification_status = 'IDENTIFIED' AND unit_price IS NULL")) {
            statement.executeUpdate();
        }
    }

    public void updateMarketPrice(long printingId, double priceUsd) throws SQLException {
        if (!Double.isFinite(priceUsd) || priceUsd < 0) throw new IllegalArgumentException("El precio debe ser cero o mayor.");
        try (Connection connection = database.openConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "UPDATE upload_cards SET unit_price = ?, currency = 'USD', review_suggested = CASE WHEN ? > 0 THEN 0 ELSE review_suggested END WHERE printing_id = ? AND identification_status = 'IDENTIFIED'")) {
            statement.setDouble(1, priceUsd);
            statement.setDouble(2, priceUsd);
            statement.setLong(3, printingId);
            statement.executeUpdate();
        }
    }

    private long findOrCreateCard(Connection connection, String game, String name, String code) throws SQLException {
        String query = "SELECT id FROM cards WHERE LOWER(game) = LOWER(?) AND LOWER(TRIM(canonical_name)) = LOWER(TRIM(?)) LIMIT 1";
        long existingCardId = 0;
        try (PreparedStatement statement = connection.prepareStatement(query)) {
            statement.setString(1, game); statement.setString(2, name);
            try (ResultSet result = statement.executeQuery()) { if (result.next()) existingCardId = result.getLong(1); }
        }
        if (existingCardId != 0) {
            try (PreparedStatement update = connection.prepareStatement("UPDATE cards SET catalog_identifier = COALESCE(NULLIF(catalog_identifier,''), NULLIF(?,'')) WHERE id = ?")) {
                update.setString(1, code); update.setLong(2, existingCardId); update.executeUpdate();
            }
            return existingCardId;
        }
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO cards(game, canonical_name, catalog_identifier) VALUES(?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, game); statement.setString(2, name); statement.setString(3, code.isBlank() ? null : code);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) { if (keys.next()) return keys.getLong(1); }
        }
        throw new SQLException("No se pudo crear el registro de carta.");
    }

    private long findOrCreatePrinting(Connection connection, long cardId, String set, String language, String rarity) throws SQLException {
        String query = "SELECT id FROM card_printings WHERE card_id = ? ORDER BY id LIMIT 1";
        try (PreparedStatement statement = connection.prepareStatement(query)) {
            statement.setLong(1, cardId);
            try (ResultSet result = statement.executeQuery()) { if (result.next()) return result.getLong(1); }
        }
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO card_printings(card_id, set_name, language, rarity) VALUES(?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            statement.setLong(1, cardId); statement.setString(2, set); statement.setString(3, language); statement.setString(4, rarity);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) { if (keys.next()) return keys.getLong(1); }
        }
        throw new SQLException("No se pudo crear la impresión de la carta.");
    }

    private static String clean(String value) { return value == null ? "" : value.trim(); }

    public record PendingCard(long uploadCardId, String uploadNumber, String fileName, String game,
                              String referenceRarity, int pageNumber, String pdfPath, String backupName) { }
    public record InventoryCard(long printingId, String name, String code, String game, String setName,
                                String language, String rarity, int quantity, Double unitPrice,
                                String currency, String uploadNumbers, String previewPdfPath, int previewPageNumber,
                                boolean reviewSuggested) { }
    public record Identification(String game, String name, String code, String setName, String language,
                                 String rarity, int quantity, Double unitPrice, String currency,
                                 boolean reviewSuggested) {
        public Identification(String game, String name, String code, String setName, String language,
                              String rarity, int quantity, Double unitPrice, String currency) {
            this(game, name, code, setName, language, rarity, quantity, unitPrice, currency, false);
        }
    }
}
