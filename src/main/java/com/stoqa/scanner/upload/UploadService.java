package com.stoqa.scanner.upload;

import com.stoqa.scanner.persistence.Database;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.UUID;
import java.util.function.DoubleConsumer;
import java.io.OutputStream;
import java.io.InputStream;

public final class UploadService {
    public static final long MAX_FILE_SIZE = 100L * 1024 * 1024;
    private final Database database;

    public UploadService(Database database) { this.database = database; }

    public PdfPreview inspect(Path file) throws IOException {
        return inspect(file, ignored -> { });
    }

    public PdfPreview inspect(Path file, DoubleConsumer progress) throws IOException {
        if (file == null || !Files.isRegularFile(file) || !Files.isReadable(file))
            throw new IOException("No se puede leer el archivo seleccionado.");
        if (!file.getFileName().toString().toLowerCase().endsWith(".pdf"))
            throw new IOException("Selecciona un archivo con extensión PDF.");
        long size = Files.size(file);
        if (size == 0) throw new IOException("El archivo está vacío.");
        if (size > MAX_FILE_SIZE) throw new IOException("El archivo supera el límite de 100 MB.");
        String hash = sha256(file, fraction -> progress.accept(fraction * 70.0));
        progress.accept(75.0);
        try (PDDocument document = Loader.loadPDF(file.toFile())) {
            if (document.isEncrypted()) throw new IOException("El PDF está protegido con contraseña.");
            if (document.getNumberOfPages() < 1) throw new IOException("El PDF no contiene páginas.");
            progress.accept(100.0);
            return new PdfPreview(size, document.getNumberOfPages(), hash);
        } catch (IOException e) {
            throw new IOException("No se pudo validar el contenido del PDF. Comprueba que no esté dañado o protegido.", e);
        }
    }

    public UploadResult receive(Path source, String game, String rarity) throws IOException, SQLException {
        return receive(source, game, rarity, ignored -> { });
    }

    public UploadResult receive(Path source, String game, String rarity, DoubleConsumer progress) throws IOException, SQLException {
        return receive(source, null, game, rarity, progress);
    }

    public UploadResult receive(Path source, Path backupNames, String game, String rarity, DoubleConsumer progress) throws IOException, SQLException {
        if (game == null || game.isBlank()) throw new IllegalArgumentException("Selecciona el juego de cartas.");
        if (rarity == null || rarity.isBlank()) throw new IllegalArgumentException("Selecciona una rareza de referencia.");
        PdfPreview preview = inspect(source, fraction -> progress.accept(fraction * 15.0));
        if (backupNames != null) validateBackupNames(backupNames, preview.pageCount());
        String uploadNumber = "SCN-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Path uploadDirectory = database.getDataDirectory().resolve("uploads");
        Files.createDirectories(uploadDirectory);
        Path storedFile = uploadDirectory.resolve(uploadNumber + ".pdf");
        Path storedBackup = backupNames == null ? null : uploadDirectory.resolve(uploadNumber + "-nombres.csv");
        try { copyWithProgress(source, storedFile, preview.sizeBytes(), progress); }
        catch (IOException | RuntimeException e) {
            Files.deleteIfExists(storedFile);
            throw e;
        }
        if (backupNames != null) {
            try { Files.copy(backupNames, storedBackup); }
            catch (IOException | RuntimeException e) {
                Files.deleteIfExists(storedFile);
                Files.deleteIfExists(storedBackup);
                throw e;
            }
        }
        try (Connection connection = database.openConnection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement duplicate = connection.prepareStatement("SELECT 1 FROM uploaded_files WHERE sha256 = ?")) {
                    duplicate.setString(1, preview.sha256());
                    try (ResultSet result = duplicate.executeQuery()) {
                        if (result.next()) throw new IllegalArgumentException("Este PDF ya fue recibido anteriormente.");
                    }
                }
                long uploadId;
                try (PreparedStatement insert = connection.prepareStatement("INSERT INTO uploads(upload_number, source_file_name, status, game, reference_rarity) VALUES(?, ?, 'RECEIVED', ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
                    insert.setString(1, uploadNumber);
                    insert.setString(2, source.getFileName().toString());
                    insert.setString(3, game);
                    insert.setString(4, rarity);
                    insert.executeUpdate();
                    try (ResultSet keys = insert.getGeneratedKeys()) {
                        if (!keys.next()) throw new SQLException("No se pudo obtener el identificador del cargue.");
                        uploadId = keys.getLong(1);
                    }
                }
                progress.accept(75.0);
                try (PreparedStatement insert = connection.prepareStatement("INSERT INTO uploaded_files(upload_id, original_file_name, stored_path, file_size_bytes, page_count, sha256, backup_names_path) VALUES(?, ?, ?, ?, ?, ?, ?)")) {
                    insert.setLong(1, uploadId);
                    insert.setString(2, source.getFileName().toString());
                    insert.setString(3, storedFile.toAbsolutePath().toString());
                    insert.setLong(4, preview.sizeBytes());
                    insert.setInt(5, preview.pageCount());
                    insert.setString(6, preview.sha256());
                    if (storedBackup == null) insert.setNull(7, java.sql.Types.VARCHAR); else insert.setString(7, storedBackup.toAbsolutePath().toString());
                    insert.executeUpdate();
                }
                progress.accept(80.0);
                try (PreparedStatement insertPage = connection.prepareStatement("INSERT INTO upload_cards(upload_id, page_number, identification_status, quantity) VALUES(?, ?, 'PENDING', 1)")) {
                    for (int page = 1; page <= preview.pageCount(); page++) {
                        insertPage.setLong(1, uploadId);
                        insertPage.setInt(2, page);
                        insertPage.executeUpdate();
                        progress.accept(80.0 + 18.0 * page / preview.pageCount());
                    }
                }
                connection.commit();
                progress.accept(100.0);
                return new UploadResult(uploadNumber, preview.pageCount());
            } catch (Exception e) {
                connection.rollback();
                if (e instanceof IllegalArgumentException badInput) throw badInput;
                if (e instanceof SQLException sql) throw sql;
                throw new SQLException("No se pudo registrar el cargue.", e);
            }
        } catch (SQLException | RuntimeException e) {
            Files.deleteIfExists(storedFile);
            if (storedBackup != null) Files.deleteIfExists(storedBackup);
            throw e;
        }
    }

    private static void validateBackupNames(Path file, int pageCount) throws IOException {
        if (!Files.isRegularFile(file) || !Files.isReadable(file)
                || !file.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".csv"))
            throw new IOException("Selecciona un CSV legible con un nombre por página.");
        java.util.List<String> rows = BackupNameCsv.readRows(file);
        if (rows.size() != pageCount)
            throw new IOException("El CSV tiene " + rows.size() + " filas y el PDF " + pageCount + " páginas. Debe haber una fila por página, en el mismo orden.");
    }

    private String sha256(Path file, DoubleConsumer progress) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long size = Files.size(file);
            long processed = 0;
            try (var input = Files.newInputStream(file)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    digest.update(buffer, 0, read);
                    processed += read;
                    progress.accept(size == 0 ? 1 : (double) processed / size);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private void copyWithProgress(Path source, Path target, long size, DoubleConsumer progress) throws IOException {
        long copied = 0;
        try (InputStream input = Files.newInputStream(source); OutputStream output = Files.newOutputStream(target)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
                copied += read;
                progress.accept(15.0 + 55.0 * copied / size);
            }
        }
    }

    public record PdfPreview(long sizeBytes, int pageCount, String sha256) { }
    public record UploadResult(String uploadNumber, int pageCount) { }
}
