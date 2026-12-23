package com.stoqa.scanner.ui;

import com.stoqa.scanner.persistence.DashboardRepository;
import com.stoqa.scanner.persistence.Database;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.Button;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.image.Image;
import javafx.scene.layout.HBox;
import javafx.geometry.Pos;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.event.Event;

import java.io.IOException;
import java.sql.SQLException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class UploadHistoryController {
    private final Database database;
    private final DashboardRepository repository;
    private final Stage stage;
    private List<DashboardRepository.RecentUpload> allUploads = List.of();

    @FXML private TextField searchField;
    @FXML private VBox historyRows;
    @FXML private Label emptyHistory;
    @FXML private Label resultCount;

    public UploadHistoryController(Database database, DashboardRepository repository, Stage stage) {
        this.database = database;
        this.repository = repository;
        this.stage = stage;
    }

    @FXML private void initialize() {
        searchField.textProperty().addListener((observable, before, after) -> filterRows());
        loadUploads();
    }

    private void loadUploads() {
        try {
            allUploads = repository.recentUploads(500);
            filterRows();
        } catch (SQLException e) {
            allUploads = List.of();
            resultCount.setText("No se pudo consultar el historial.");
            emptyHistory.setText("Verifica la base de datos local e inténtalo de nuevo.");
            renderHistoryRows(List.of());
        }
    }

    private void filterRows() {
        String query = searchField.getText() == null ? "" : searchField.getText().trim().toLowerCase();
        List<DashboardRepository.RecentUpload> filtered = new ArrayList<>();
        for (var upload : allUploads) {
            String searchable = String.join(" ", upload.uploadNumber(), upload.sourceFileName(), upload.game(), upload.status()).toLowerCase();
            if (query.isBlank() || searchable.contains(query)) filtered.add(upload);
        }
        resultCount.setText(filtered.size() + (filtered.size() == 1 ? " cargue" : " cargues"));
        emptyHistory.setText(query.isBlank() ? "Todavía no hay cargues registrados." : "No hay cargues que coincidan con la búsqueda.");
        renderHistoryRows(filtered);
    }

    private void renderHistoryRows(List<DashboardRepository.RecentUpload> uploads) {
        historyRows.getChildren().clear();
        if (uploads.isEmpty()) {
            emptyHistory.setVisible(true);
            emptyHistory.setManaged(true);
            historyRows.getChildren().add(emptyHistory);
            return;
        }
        emptyHistory.setVisible(false);
        emptyHistory.setManaged(false);
        for (var upload : uploads) {
            VBox fileCell = new VBox(3);
            Label file = new Label(upload.sourceFileName());
            file.getStyleClass().add("file-name");
            Label subline = new Label(upload.uploadNumber() + " · " + upload.game());
            subline.getStyleClass().add("small-muted");
            fileCell.getChildren().addAll(file, subline);
            HBox.setHgrow(fileCell, Priority.ALWAYS);
            Label date = new Label(DashboardController.formatUploadDate(upload.createdAt()));
            date.getStyleClass().add("small-muted"); date.setPrefWidth(135);
            Label cards = new Label(upload.pageCount() + (upload.pageCount() == 1 ? " carta" : " cartas"));
            cards.getStyleClass().add("small-muted"); cards.setPrefWidth(85);
            Label status = new Label(upload.status().equalsIgnoreCase("RECEIVED") ? "Recibido" : upload.status());
            status.getStyleClass().add("status-badge"); status.setPrefWidth(105);
            Button clear = new Button("Limpiar cartas");
            clear.getStyleClass().add("secondary-button");
            if (upload.pageCount() == 0) { clear.setText("Sin cartas"); clear.setDisable(true); }
            clear.setOnAction(event -> clearCards(upload));
            Button delete = new Button("Eliminar");
            delete.getStyleClass().add("danger-button");
            delete.setOnAction(event -> deleteUpload(upload));
            HBox actions = new HBox(6, clear, delete);
            actions.setAlignment(Pos.CENTER_RIGHT);
            HBox row = new HBox(10, fileCell, date, cards, status, actions);
            row.setAlignment(Pos.CENTER_LEFT);
            row.getStyleClass().add("upload-row");
            historyRows.getChildren().add(row);
        }
    }

    private boolean confirm(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, message, ButtonType.CANCEL, ButtonType.OK);
        alert.initOwner(stage);
        alert.setTitle(title);
        alert.setHeaderText(null);
        return alert.showAndWait().filter(ButtonType.OK::equals).isPresent();
    }

    private void clearCards(DashboardRepository.RecentUpload upload) {
        if (!confirm("Limpiar cartas", "Se quitarán las " + upload.pageCount() + " cartas de “" + upload.sourceFileName() + "”. El cargue y el PDF se conservarán.")) return;
        try {
            int removed = repository.clearUploadCards(upload.uploadNumber());
            loadUploads();
            showNotice("Cartas eliminadas", removed + (removed == 1 ? " carta fue quitada." : " cartas fueron quitadas."));
        } catch (SQLException e) {
            showNotice("No se pudieron limpiar las cartas", "Verifica el almacenamiento local e inténtalo de nuevo.");
        }
    }

    private void deleteUpload(DashboardRepository.RecentUpload upload) {
        if (!confirm("Eliminar cargue", "Se eliminarán el registro, sus cartas y el PDF local “" + upload.sourceFileName() + "”. Esta acción no se puede deshacer.")) return;
        try {
            var storedPath = repository.deleteUpload(upload.uploadNumber());
            boolean fileRemoved = true;
            if (storedPath.isPresent()) {
                Path uploadsDirectory = database.getDataDirectory().resolve("uploads").toAbsolutePath().normalize();
                Path file = storedPath.get().toAbsolutePath().normalize();
                if (file.startsWith(uploadsDirectory)) fileRemoved = Files.deleteIfExists(file) || !Files.exists(file);
                else fileRemoved = false;
            }
            loadUploads();
            showNotice("Cargue eliminado", fileRemoved ? "Se eliminó el registro y el PDF local." : "Se eliminó el registro; revisa manualmente el archivo original en la carpeta de datos.");
        } catch (java.io.IOException e) {
            loadUploads();
            showNotice("Cargue eliminado", "El registro se eliminó, pero no se pudo borrar el PDF local. Revisa la carpeta de cargues.");
        } catch (SQLException e) {
            showNotice("No se pudo eliminar el cargue", "Verifica el almacenamiento local e inténtalo de nuevo.");
        }
    }

    private void showNotice(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION, message, ButtonType.OK);
        alert.initOwner(stage); alert.setTitle(title); alert.setHeaderText(null); alert.showAndWait();
    }

    @FXML private void openDashboard(Event event) {
        try {
            ScreenRouter.showDashboard(database, stage);
        } catch (IOException e) {
            resultCount.setText("No se pudo abrir el dashboard.");
        }
    }

    @FXML private void openMiniInventory(Event event) {
        try {
            ScreenRouter.showMiniInventory(database, stage);
        } catch (IOException e) {
            resultCount.setText("No se pudo abrir el mini inventario.");
        }
    }

    @FXML private void openManualUpload(Event event) {
        try {
            ScreenRouter.showManualUpload(database, stage, this::loadUploads);
        } catch (IOException e) {
            resultCount.setText("No se pudo abrir la pantalla de cargue.");
        }
    }
}
