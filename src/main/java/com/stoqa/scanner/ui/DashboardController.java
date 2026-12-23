package com.stoqa.scanner.ui;

import com.stoqa.scanner.persistence.DashboardRepository;
import com.stoqa.scanner.persistence.Database;
import javafx.fxml.FXML;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.scene.layout.Priority;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.stage.Stage;
import javafx.fxml.FXMLLoader;
import javafx.scene.Scene;
import javafx.scene.Parent;
import javafx.event.Event;
import javafx.stage.Modality;
import javafx.scene.image.Image;
import java.sql.SQLException;
import java.io.IOException;
import java.text.NumberFormat;
import java.util.Locale;
import java.util.List;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

public final class DashboardController {
    private final DashboardRepository repository;
    private final Database database;
    @FXML private Label processedCards;
    @FXML private Label uploads;
    @FXML private Label identifiedCards;
    @FXML private Label pendingCards;
    @FXML private Label referenceValue;
    @FXML private Label exchangeRate;
    @FXML private TextField exchangeRateInput;
    @FXML private Label exchangeRateStatus;
    @FXML private VBox recentUploadsRows;
    @FXML private Label emptyUploads;
    public DashboardController(Database database) { this.database = database; repository = new DashboardRepository(database); }
    @FXML private void initialize() { refreshDashboard(); }
    @FXML private void saveExchangeRate() {
        try {
            String normalized = exchangeRateInput.getText().trim().replace(".", "").replace(",", ".");
            double rate = Double.parseDouble(normalized);
            repository.saveExchangeRate(rate);
            exchangeRateStatus.setText("Tasa guardada");
            refreshDashboard();
        } catch (IllegalArgumentException e) {
            exchangeRateStatus.setText("Ingresa una tasa válida mayor que cero.");
        } catch (SQLException e) {
            exchangeRateStatus.setText("No se pudo guardar la tasa.");
        }
    }
    private void refreshDashboard() {
        try {
            var summary = repository.loadSummary();
            processedCards.setText(Long.toString(summary.processedCards()));
            uploads.setText(Long.toString(summary.uploads()));
            identifiedCards.setText(Long.toString(summary.identifiedCards()));
            pendingCards.setText(Long.toString(summary.pendingCards()));
            referenceValue.setText(NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-CO")).format(summary.referenceValue()));
            exchangeRate.setText("1 USD = " + NumberFormat.getNumberInstance(Locale.forLanguageTag("es-CO")).format(summary.usdCopRate()) + " COP · tasa configurable");
            exchangeRateInput.setText(NumberFormat.getNumberInstance(Locale.forLanguageTag("es-CO")).format(summary.usdCopRate()));
            renderRecentUploads(repository.recentUploads(5), recentUploadsRows, emptyUploads);
        } catch (SQLException e) {
            processedCards.setText("—"); uploads.setText("—"); identifiedCards.setText("—"); pendingCards.setText("—"); referenceValue.setText("—"); exchangeRate.setText("No se pudo leer la tasa de cambio");
        }
    }

    static void renderRecentUploads(List<DashboardRepository.RecentUpload> uploads, VBox container, Label emptyState) {
        container.getChildren().clear();
        if (uploads.isEmpty()) {
            emptyState.setVisible(true);
            emptyState.setManaged(true);
            container.getChildren().add(emptyState);
            return;
        }
        emptyState.setVisible(false);
        emptyState.setManaged(false);
        for (var upload : uploads) {
            VBox fileCell = new VBox(3);
            Label file = new Label(upload.sourceFileName());
            file.getStyleClass().add("file-name");
            Label subline = new Label(upload.uploadNumber() + " · " + upload.game());
            subline.getStyleClass().add("small-muted");
            fileCell.getChildren().addAll(file, subline);
            HBox.setHgrow(fileCell, Priority.ALWAYS);
            Label date = new Label(formatUploadDate(upload.createdAt()));
            date.getStyleClass().add("small-muted");
            date.setPrefWidth(150);
            Label cards = new Label(upload.pageCount() + (upload.pageCount() == 1 ? " carta" : " cartas"));
            cards.getStyleClass().add("small-muted");
            cards.setPrefWidth(100);
            Label status = new Label(upload.status().equalsIgnoreCase("RECEIVED") ? "Recibido" : upload.status());
            status.getStyleClass().add("status-badge");
            status.setPrefWidth(140);
            HBox row = new HBox(12, fileCell, date, cards, status);
            row.setAlignment(Pos.CENTER_LEFT);
            row.getStyleClass().add("upload-row");
            container.getChildren().add(row);
        }
    }

    static String formatUploadDate(String storedUtcDate) {
        try {
            return LocalDateTime.parse(storedUtcDate, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                    .atZone(ZoneOffset.UTC).withZoneSameInstant(java.time.ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm"));
        } catch (RuntimeException ignored) {
            return storedUtcDate;
        }
    }

    @FXML private void openManualUpload(Event event) {
        try {
            Stage owner = (Stage) ((Node) event.getSource()).getScene().getWindow();
            ScreenRouter.showManualUpload(database, owner, this::refreshDashboard);
        } catch (IOException e) {
            exchangeRateStatus.setText("No se pudo abrir la pantalla de cargue.");
        }
    }

    @FXML private void openUploadHistory(Event event) {
        try {
            Stage owner = (Stage) ((Node) event.getSource()).getScene().getWindow();
            ScreenRouter.showHistory(database, owner);
        } catch (IOException e) {
            exchangeRateStatus.setText("No se pudo abrir el historial de cargues.");
        }
    }

    @FXML private void openMiniInventory(Event event) {
        try {
            Stage owner = (Stage) ((Node) event.getSource()).getScene().getWindow();
            ScreenRouter.showMiniInventory(database, owner);
        } catch (IOException e) {
            exchangeRateStatus.setText("No se pudo abrir el mini inventario.");
        }
    }
}
