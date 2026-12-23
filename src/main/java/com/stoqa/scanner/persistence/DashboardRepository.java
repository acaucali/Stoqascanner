package com.stoqa.scanner.persistence;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.nio.file.Path;
import java.util.Optional;

public final class DashboardRepository {
    private final Database database;
    public DashboardRepository(Database database) { this.database = database; }
    public Summary loadSummary() throws SQLException {
        try (Connection connection = database.openConnection()) {
            double exchangeRate = exchangeRate(connection);
            return new Summary(count(connection, "SELECT COUNT(*) FROM upload_cards"),
                    count(connection, "SELECT COUNT(*) FROM uploads"),
                    count(connection, "SELECT COUNT(*) FROM upload_cards WHERE identification_status = 'IDENTIFIED'"),
                    count(connection, "SELECT COUNT(*) FROM upload_cards WHERE identification_status <> 'IDENTIFIED'"),
                    value(connection, """
                            SELECT COALESCE(SUM(CASE
                                WHEN UPPER(currency) = 'COP' THEN unit_price * quantity
                                WHEN UPPER(currency) = 'USD' THEN unit_price * quantity * ?
                                ELSE 0 END), 0)
                            FROM upload_cards
                            """, exchangeRate), exchangeRate);
        }
    }
    private long count(Connection c, String sql) throws SQLException { try (Statement s=c.createStatement(); ResultSet r=s.executeQuery(sql)) { return r.next()?r.getLong(1):0; } }
    private double value(Connection c, String sql, double exchangeRate) throws SQLException {
        try (PreparedStatement s=c.prepareStatement(sql)) {
            s.setDouble(1, exchangeRate);
            try (ResultSet r=s.executeQuery()) { return r.next()?r.getDouble(1):0; }
        }
    }
    private double exchangeRate(Connection c) throws SQLException {
        try (PreparedStatement s=c.prepareStatement("SELECT setting_value FROM app_settings WHERE setting_key = 'exchange.usd_cop'");
             ResultSet r=s.executeQuery()) {
            if (!r.next()) return 4000;
            try {
                double rate = Double.parseDouble(r.getString(1));
                return Double.isFinite(rate) && rate > 0 ? rate : 4000;
            } catch (NumberFormatException e) { return 4000; }
        }
    }
    public void saveExchangeRate(double rate) throws SQLException {
        if (!Double.isFinite(rate) || rate <= 0) throw new IllegalArgumentException("La tasa debe ser mayor que cero.");
        try (var connection = database.openConnection();
             PreparedStatement statement = connection.prepareStatement("UPDATE app_settings SET setting_value = ?, updated_at = ? WHERE setting_key = 'exchange.usd_cop'")) {
            statement.setString(1, Double.toString(rate));
            statement.setString(2, Instant.now().toString());
            if (statement.executeUpdate() == 0) {
                try (PreparedStatement insert = connection.prepareStatement("INSERT INTO app_settings(setting_key, setting_value) VALUES('exchange.usd_cop', ?)")) {
                    insert.setString(1, Double.toString(rate));
                    insert.executeUpdate();
                }
            }
        }
    }
    public List<RecentUpload> recentUploads(int limit) throws SQLException {
        String sql = """
                SELECT u.upload_number, u.source_file_name, u.created_at, u.game, u.status,
                       (SELECT COUNT(*) FROM upload_cards c WHERE c.upload_id = u.id) AS page_count
                FROM uploads u
                ORDER BY u.created_at DESC, u.id DESC
                LIMIT ?
                """;
        try (var connection = database.openConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, Math.max(1, limit));
            try (ResultSet result = statement.executeQuery()) {
                List<RecentUpload> uploads = new ArrayList<>();
                while (result.next()) uploads.add(new RecentUpload(
                        result.getString("upload_number"), result.getString("source_file_name"),
                        result.getString("created_at"), result.getString("game"),
                        result.getString("status"), result.getInt("page_count")));
                return uploads;
            }
        }
    }
    public int clearUploadCards(String uploadNumber) throws SQLException {
        try (var connection = database.openConnection();
             PreparedStatement statement = connection.prepareStatement("DELETE FROM upload_cards WHERE upload_id = (SELECT id FROM uploads WHERE upload_number = ?)")) {
            statement.setString(1, uploadNumber);
            return statement.executeUpdate();
        }
    }
    public Optional<Path> deleteUpload(String uploadNumber) throws SQLException {
        try (var connection = database.openConnection()) {
            connection.setAutoCommit(false);
            try {
                Path storedPath = null;
                try (PreparedStatement statement = connection.prepareStatement("SELECT f.stored_path FROM uploaded_files f JOIN uploads u ON u.id = f.upload_id WHERE u.upload_number = ?")) {
                    statement.setString(1, uploadNumber);
                    try (ResultSet result = statement.executeQuery()) {
                        if (result.next()) storedPath = Path.of(result.getString(1));
                    }
                }
                try (PreparedStatement cards = connection.prepareStatement("DELETE FROM upload_cards WHERE upload_id = (SELECT id FROM uploads WHERE upload_number = ?)");
                     PreparedStatement file = connection.prepareStatement("DELETE FROM uploaded_files WHERE upload_id = (SELECT id FROM uploads WHERE upload_number = ?)");
                     PreparedStatement upload = connection.prepareStatement("DELETE FROM uploads WHERE upload_number = ?")) {
                    cards.setString(1, uploadNumber); cards.executeUpdate();
                    file.setString(1, uploadNumber); file.executeUpdate();
                    upload.setString(1, uploadNumber);
                    if (upload.executeUpdate() == 0) throw new SQLException("El cargue ya no existe.");
                }
                connection.commit();
                return Optional.ofNullable(storedPath);
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(true);
            }
        }
    }
    public record Summary(long processedCards, long uploads, long identifiedCards, long pendingCards, double referenceValue, double usdCopRate) { }
    public record RecentUpload(String uploadNumber, String sourceFileName, String createdAt, String game, String status, int pageCount) { }
}
