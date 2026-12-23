package com.stoqa.scanner.ui;

import com.stoqa.scanner.persistence.Database;
import com.stoqa.scanner.upload.UploadService;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.input.DragEvent;
import javafx.scene.input.TransferMode;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.scene.layout.VBox;
import javafx.event.Event;
import java.io.IOException;

import java.io.File;
import java.nio.file.Path;
import java.text.NumberFormat;
import java.util.Locale;

public final class ManualUploadController {
    private final Database database;
    private final UploadService uploadService;
    private final Runnable onSaved;
    private final Stage stage;
    private Path selectedFile;
    private Path selectedBackupFile;
    private boolean fileValidated;

    @FXML private VBox dropZone;
    @FXML private Label fileName;
    @FXML private Label fileDetails;
    @FXML private Label backupFileName;
    @FXML private Label validationMessage;
    @FXML private VBox progressPanel;
    @FXML private ProgressBar progressBar;
    @FXML private Label progressPercent;
    @FXML private Label progressStatus;
    @FXML private ComboBox<String> gameChoice;
    @FXML private ComboBox<String> rarityChoice;
    @FXML private Button saveButton;
    @FXML private Label resultMessage;

    public ManualUploadController(Database database, Runnable onSaved, Stage stage) {
        this.database = database;
        this.uploadService = new UploadService(database);
        this.onSaved = onSaved;
        this.stage = stage;
    }

    @FXML private void openDashboard(Event event) {
        try { ScreenRouter.showDashboard(database, stage); }
        catch (IOException e) { validationMessage.setText("No se pudo abrir el dashboard."); }
    }

    @FXML private void openUploadHistory(Event event) {
        try { ScreenRouter.showHistory(database, stage); }
        catch (IOException e) { validationMessage.setText("No se pudo abrir el historial de cargues."); }
    }

    @FXML private void openMiniInventory(Event event) {
        try { ScreenRouter.showMiniInventory(database, stage); }
        catch (IOException e) { validationMessage.setText("No se pudo abrir el mini inventario."); }
    }

    @FXML private void initialize() {
        gameChoice.getItems().setAll("Yu-Gi-Oh!", "Pokémon", "Magic: The Gathering", "One Piece Card Game");
        rarityChoice.getItems().setAll("Común", "Infrecuente", "Rara", "Ultra rara", "Secreta", "Holo", "Sin especificar");
        gameChoice.setPromptText("Selecciona un juego");
        rarityChoice.setEditable(true);
        rarityChoice.setPromptText("Escribe o selecciona una rareza");
        rarityChoice.getEditor().setPromptText("Escribe o selecciona una rareza");
        rarityChoice.getEditor().textProperty().addListener((observable, previous, current) -> updateSaveState());
        saveButton.setDisable(true);
        dropZone.setOnDragOver(this::handleDragOver);
        dropZone.setOnDragDropped(this::handleDrop);
    }

    @FXML private void choosePdf() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Seleccionar archivo PDF");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Documentos PDF", "*.pdf", "*.PDF"));
        File file = chooser.showOpenDialog(stage);
        if (file != null) inspectFile(file.toPath());
    }

    @FXML private void chooseBackupNames() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Seleccionar CSV de nombres por página");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV", "*.csv", "*.CSV"));
        File file = chooser.showOpenDialog(stage);
        if (file != null) {
            selectedBackupFile = file.toPath();
            backupFileName.setText(file.getName());
            validationMessage.setText("El CSV se usará por fila: fila 1 para página 1, fila 2 para página 2, y así sucesivamente.");
        }
    }

    private void handleDragOver(DragEvent event) {
        if (event.getDragboard().hasFiles()) event.acceptTransferModes(TransferMode.COPY);
        event.consume();
    }

    private void handleDrop(DragEvent event) {
        var files = event.getDragboard().getFiles();
        boolean accepted = false;
        if (!files.isEmpty()) {
            inspectFile(files.get(0).toPath());
            accepted = true;
        }
        event.setDropCompleted(accepted);
        event.consume();
    }

    private void inspectFile(Path file) {
        selectedFile = file;
        fileValidated = false;
        saveButton.setDisable(true);
        fileName.setText(file.getFileName().toString());
        fileDetails.setText("Validando archivo PDF…");
        validationMessage.setText("");
        Task<UploadService.PdfPreview> task = new Task<>() {
            @Override protected UploadService.PdfPreview call() throws Exception {
                updateProgress(0, 100);
                updateMessage("Leyendo archivo");
                return uploadService.inspect(file, value -> {
                    updateProgress(value, 100);
                    updateMessage(value < 75 ? "Leyendo archivo" : "Verificando páginas del PDF");
                });
            }
        };
        bindProgress(task);
        showProgress();
        task.setOnSucceeded(event -> {
            unbindProgress();
            var preview = task.getValue();
            fileValidated = true;
            fileDetails.setText(preview.pageCount() + (preview.pageCount() == 1 ? " página" : " páginas") + " · " + formatSize(preview.sizeBytes()));
            validationMessage.setText("PDF válido. Cada página se registrará como una carta pendiente de identificación.");
            progressStatus.setText("PDF validado");
            progressPercent.setText("100%");
            progressBar.setProgress(1);
            updateSaveState();
        });
        task.setOnFailed(event -> {
            unbindProgress();
            fileDetails.setText("No se pudo validar este archivo.");
            validationMessage.setText(task.getException().getMessage());
            validationMessage.getStyleClass().setAll("validation-error");
            progressStatus.setText("No se pudo completar la validación");
        });
        Thread worker = new Thread(task, "pdf-preview-validation");
        worker.setDaemon(true);
        worker.start();
    }

    @FXML private void saveUpload() {
        String rarity = selectedRarity();
        if (!fileValidated || selectedFile == null || gameChoice.getValue() == null || rarity.isBlank()) return;
        saveButton.setDisable(true);
        saveButton.setText("Guardando…");
        validationMessage.getStyleClass().setAll("validation-note");
        Task<UploadService.UploadResult> task = new Task<>() {
            @Override protected UploadService.UploadResult call() throws Exception {
                updateProgress(0, 100);
                updateMessage("Preparando cargue");
                return uploadService.receive(selectedFile, selectedBackupFile, gameChoice.getValue(), rarity, value -> {
                    updateProgress(value, 100);
                    updateMessage(value < 15 ? "Analizando PDF" : value < 70 ? "Copiando PDF al equipo" : value < 100 ? "Registrando páginas" : "Finalizando cargue");
                });
            }
        };
        bindProgress(task);
        showProgress();
        task.setOnSucceeded(event -> {
            unbindProgress();
            var result = task.getValue();
            resultMessage.setText("Cargue " + result.uploadNumber() + " registrado · " + result.pageCount() + " cartas pendientes de identificación.");
            resultMessage.setVisible(true);
            resultMessage.setManaged(true);
            validationMessage.setText("El PDF original quedó guardado en este equipo.");
            progressStatus.setText("Cargue completado");
            progressPercent.setText("100%");
            progressBar.setProgress(1);
            try {
                onSaved.run();
            } catch (RuntimeException refreshError) {
                validationMessage.setText("El cargue quedó guardado; vuelve al dashboard para actualizar los indicadores.");
            } finally {
                saveButton.setText("Cargue registrado");
                saveButton.setDisable(true);
            }
            try {
                ScreenRouter.showMiniInventory(database, stage, true);
            } catch (IOException navigationError) {
                validationMessage.setText("Cargue registrado. No se pudo abrir el mini inventario automáticamente.");
            }
        });
        task.setOnFailed(event -> {
            unbindProgress();
            saveButton.setText("Registrar cargue");
            validationMessage.setText(task.getException().getMessage());
            validationMessage.getStyleClass().setAll("validation-error");
            progressStatus.setText("No se pudo completar el cargue");
            updateSaveState();
        });
        Thread worker = new Thread(task, "pdf-upload-save");
        worker.setDaemon(true);
        worker.start();
    }

    private void updateSaveState() {
        saveButton.setDisable(!fileValidated || gameChoice.getValue() == null || selectedRarity().isBlank());
    }

    @FXML private void metadataChanged() { updateSaveState(); }

    private void bindProgress(Task<?> task) {
        unbindProgress();
        progressBar.progressProperty().bind(task.progressProperty());
        progressPercent.textProperty().bind(task.progressProperty().multiply(100).asString("%.0f%%"));
        progressStatus.textProperty().bind(task.messageProperty());
    }

    private void unbindProgress() {
        progressBar.progressProperty().unbind();
        progressPercent.textProperty().unbind();
        progressStatus.textProperty().unbind();
    }

    private void showProgress() {
        progressPanel.setVisible(true);
        progressPanel.setManaged(true);
    }

    private String selectedRarity() {
        String typed = rarityChoice.getEditor().getText();
        if (typed != null && !typed.isBlank()) return typed.trim();
        return rarityChoice.getValue() == null ? "" : rarityChoice.getValue().trim();
    }

    private String formatSize(long bytes) {
        return NumberFormat.getNumberInstance(Locale.forLanguageTag("es-CO")).format(bytes / 1024.0 / 1024.0) + " MB";
    }
}
