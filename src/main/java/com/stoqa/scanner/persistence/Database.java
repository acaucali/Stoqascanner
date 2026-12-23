package com.stoqa.scanner.persistence;

import org.flywaydb.core.Flyway;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

public final class Database {
    private final Path databasePath;
    private final String url;
    public Database() {
        String configured = System.getProperty("stoqa.dataDir");
        Path dataDir = configured == null || configured.isBlank()
                ? Path.of(System.getProperty("user.home"), ".stoqa-card-scanner") : Path.of(configured);
        try { Files.createDirectories(dataDir); }
        catch (Exception e) { throw new IllegalStateException("No se pudo crear el directorio local de datos: " + dataDir, e); }
        databasePath = dataDir.resolve("stoqa-card-scanner.db");
        url = "jdbc:sqlite:" + databasePath.toAbsolutePath();
    }
    public void migrate() {
        Flyway.configure().dataSource(url, null, null).locations("classpath:db/migration").load().migrate();
    }
    public Connection openConnection() throws SQLException { return DriverManager.getConnection(url); }
    public Path getDatabasePath() { return databasePath; }
    public Path getDataDirectory() { return databasePath.getParent(); }
}
