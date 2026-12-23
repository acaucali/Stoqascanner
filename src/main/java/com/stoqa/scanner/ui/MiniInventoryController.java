package com.stoqa.scanner.ui;

import com.stoqa.scanner.inventory.InventoryRepository;
import com.stoqa.scanner.export.CardPriceWorkbookExporter;
import com.stoqa.scanner.persistence.Database;
import com.stoqa.scanner.persistence.DashboardRepository;
import com.stoqa.scanner.recognition.CardRecognitionService;
import com.stoqa.scanner.recognition.CardCatalogProvider;
import com.stoqa.scanner.recognition.PokemonCatalogProvider;
import com.stoqa.scanner.recognition.YuGiOhCatalogProvider;
import javafx.beans.property.ReadOnlyIntegerWrapper;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.concurrent.Task;
import javafx.event.Event;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.FileChooser;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.text.NumberFormat;
import java.util.Locale;
import java.time.LocalDate;

public final class MiniInventoryController {
    private final Database database;
    private final InventoryRepository repository;
    private final CardRecognitionService recognitionService = new CardRecognitionService();
    private final Stage stage;
    private final boolean openPendingTab;
    private final Set<Long> attemptedCards = new HashSet<>();
    private InventoryRepository.PendingCard selectedCard;
    private boolean automaticBatchRunning;

    @FXML private TextField searchField;
    @FXML private TableView<InventoryRepository.PendingCard> pendingTable;
    @FXML private TableColumn<InventoryRepository.PendingCard, String> pendingFileColumn;
    @FXML private TableColumn<InventoryRepository.PendingCard, Number> pendingPageColumn;
    @FXML private TableColumn<InventoryRepository.PendingCard, String> pendingGameColumn;
    @FXML private Label pendingCount;
    @FXML private Label recognitionStatus;
    @FXML private ProgressBar recognitionProgress;
    @FXML private ImageView pagePreview;
    @FXML private Label previewStatus;
    @FXML private Label ocrDiagnostics;
    @FXML private TextField nameField;
    @FXML private TextField codeField;
    @FXML private TextField setField;
    @FXML private TextField languageField;
    @FXML private TextField rarityField;
    @FXML private TextField quantityField;
    @FXML private TextField priceField;
    @FXML private ComboBox<String> currencyChoice;
    @FXML private Button saveButton;
    @FXML private Label reviewStatus;
    @FXML private TableView<InventoryRepository.InventoryCard> inventoryTable;
    @FXML private TabPane inventoryTabs;
    @FXML private TableColumn<InventoryRepository.InventoryCard, InventoryRepository.InventoryCard> inventoryImageColumn;
    @FXML private TableColumn<InventoryRepository.InventoryCard, String> inventoryNameColumn;
    @FXML private TableColumn<InventoryRepository.InventoryCard, String> inventoryCodeColumn;
    @FXML private TableColumn<InventoryRepository.InventoryCard, String> inventoryGameColumn;
    @FXML private TableColumn<InventoryRepository.InventoryCard, String> inventoryRarityColumn;
    @FXML private TableColumn<InventoryRepository.InventoryCard, Number> inventoryQuantityColumn;
    @FXML private TableColumn<InventoryRepository.InventoryCard, String> inventoryUsdColumn;
    @FXML private TableColumn<InventoryRepository.InventoryCard, String> inventoryCopColumn;
    @FXML private TableColumn<InventoryRepository.InventoryCard, Boolean> inventoryReviewColumn;
    @FXML private TableColumn<InventoryRepository.InventoryCard, InventoryRepository.InventoryCard> inventoryActionsColumn;
    @FXML private Button inventoryPreviousPage;
    @FXML private Button inventoryNextPage;
    @FXML private Label inventoryPageStatus;
    @FXML private ComboBox<Integer> inventoryPageSize;
    @FXML private Button updatePricesButton;
    @FXML private Button exportInventoryButton;
    @FXML private Label inventoryActionStatus;
    @FXML private Label inventoryCount;
    private final YuGiOhCatalogProvider priceCatalog = new YuGiOhCatalogProvider();
    private final PokemonCatalogProvider pokemonPriceCatalog = new PokemonCatalogProvider();
    private double usdCopRate = 4000;
    private List<InventoryRepository.InventoryCard> inventoryRecords = List.of();
    private int inventoryPageIndex;
    private int inventoryPageLength = 25;

    public MiniInventoryController(Database database, Stage stage, boolean openPendingTab) {
        this.database = database;
        this.repository = new InventoryRepository(database);
        this.stage = stage;
        this.openPendingTab = openPendingTab;
    }

    @FXML private void initialize() {
        inventoryTabs.getSelectionModel().select(openPendingTab ? 0 : 1);
        inventoryPageSize.getItems().setAll(10, 25, 50, 100);
        inventoryPageSize.setValue(inventoryPageLength);
        inventoryPageSize.valueProperty().addListener((obs, before, after) -> {
            if (after != null) { inventoryPageLength = after; inventoryPageIndex = 0; renderInventoryPage(); }
        });
        inventoryPreviousPage.setOnAction(event -> { if (inventoryPageIndex > 0) { inventoryPageIndex--; renderInventoryPage(); } });
        inventoryNextPage.setOnAction(event -> {
            if ((inventoryPageIndex + 1) * inventoryPageLength < inventoryRecords.size()) { inventoryPageIndex++; renderInventoryPage(); }
        });
        updatePricesButton.setOnAction(event -> updateInventoryPrices());
        exportInventoryButton.setOnAction(event -> exportInventory());
        pendingFileColumn.setCellValueFactory(data -> new ReadOnlyStringWrapper(data.getValue().fileName()));
        pendingPageColumn.setCellValueFactory(data -> new ReadOnlyIntegerWrapper(data.getValue().pageNumber()));
        pendingGameColumn.setCellValueFactory(data -> new ReadOnlyStringWrapper(data.getValue().game()));
        inventoryImageColumn.setCellValueFactory(data -> new ReadOnlyObjectWrapper<>(data.getValue()));
        inventoryImageColumn.setCellFactory(column -> new TableCell<>() {
            private final ImageView thumbnail = new ImageView();
            private String requestedKey;
            {
                thumbnail.setFitWidth(36); thumbnail.setFitHeight(50);
                thumbnail.setPreserveRatio(true); thumbnail.setSmooth(true);
                setAlignment(javafx.geometry.Pos.CENTER);
            }
            @Override protected void updateItem(InventoryRepository.InventoryCard card, boolean empty) {
                super.updateItem(card, empty);
                setText(null); setGraphic(null); requestedKey = null;
                if (empty || card == null || card.previewPdfPath() == null) return;
                String key = CardThumbnailService.key(card.previewPdfPath(), card.previewPageNumber());
                requestedKey = key;
                Image cached = CardThumbnailService.cached(key);
                if (cached != null) { thumbnail.setImage(cached); setGraphic(thumbnail); return; }
                CardThumbnailService.load(key, card.previewPdfPath(), card.previewPageNumber(), image -> {
                    if (key.equals(requestedKey) && getItem() != null) {
                        thumbnail.setImage(image); setGraphic(thumbnail);
                    }
                });
            }
        });
        inventoryNameColumn.setCellValueFactory(data -> new ReadOnlyStringWrapper(data.getValue().name()));
        inventoryCodeColumn.setCellValueFactory(data -> new ReadOnlyStringWrapper(empty(data.getValue().code())));
        inventoryGameColumn.setCellValueFactory(data -> new ReadOnlyStringWrapper(data.getValue().game()));
        inventoryRarityColumn.setCellValueFactory(data -> new ReadOnlyStringWrapper(empty(data.getValue().rarity())));
        inventoryQuantityColumn.setCellValueFactory(data -> new ReadOnlyIntegerWrapper(data.getValue().quantity()));
        inventoryUsdColumn.setCellValueFactory(data -> new ReadOnlyStringWrapper(formatUsd(data.getValue())));
        inventoryCopColumn.setCellValueFactory(data -> new ReadOnlyStringWrapper(formatCop(data.getValue())));
        inventoryReviewColumn.setCellValueFactory(data -> new javafx.beans.property.ReadOnlyBooleanWrapper(data.getValue().reviewSuggested()));
        inventoryReviewColumn.setCellFactory(column -> new TableCell<>() {
            @Override protected void updateItem(Boolean review, boolean empty) {
                super.updateItem(review, empty);
                getStyleClass().removeAll("review-needed", "review-ok");
                if (empty || review == null) { setText(null); setTooltip(null); return; }
                if (review) {
                    setText("⚠ Revisar"); getStyleClass().add("review-needed");
                    setTooltip(new Tooltip("La carta se guardó automáticamente. Revisarla es opcional; puedes corregir sus datos cuando quieras."));
                } else {
                    setText("✓ Lista"); getStyleClass().add("review-ok"); setTooltip(null);
                }
            }
        });
        inventoryTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        inventoryActionsColumn.setCellValueFactory(data -> new ReadOnlyObjectWrapper<>(data.getValue()));
        inventoryActionsColumn.setCellFactory(column -> new TableCell<>() {
            private final Button edit = new Button("Editar datos");
            private final Button view = new Button("Consultar carta");
            private final javafx.scene.layout.HBox actions = new javafx.scene.layout.HBox(6, edit, view);
            {
                edit.getStyleClass().add("secondary-button");
                view.getStyleClass().add("secondary-button");
                edit.setOnAction(event -> { if (getItem() != null) editInventoryCard(getItem()); });
                view.setOnAction(event -> { if (getItem() != null) showCardDetails(getItem()); });
                setAlignment(javafx.geometry.Pos.CENTER_LEFT);
            }
            @Override protected void updateItem(InventoryRepository.InventoryCard card, boolean empty) {
                super.updateItem(card, empty);
                setText(null);
                setGraphic(empty || card == null ? null : actions);
                edit.setDisable(card == null);
                edit.setTooltip(null);
            }
        });
        inventoryTable.setFixedCellSize(54);
        try { usdCopRate = new DashboardRepository(database).loadSummary().usdCopRate(); }
        catch (SQLException ignored) { usdCopRate = 4000; }
        currencyChoice.getItems().setAll("COP", "USD");
        try {
            repository.zeroMissingPricesForIdentifiedCards();
            repository.consolidateExactNameCopies();
        }
        catch (SQLException ignored) { }
        inventoryTable.setRowFactory(table -> {
            TableRow<InventoryRepository.InventoryCard> row = new TableRow<>();
            row.setOnMouseClicked(event -> {
                if (event.getClickCount() == 2 && !row.isEmpty()) editInventoryCard(row.getItem());
            });
            return row;
        });
        setReviewEnabled(false);
        pendingTable.getSelectionModel().selectedItemProperty().addListener((obs, before, after) -> {
            if (!automaticBatchRunning) selectCard(after);
        });
        searchField.textProperty().addListener((obs, before, after) -> { inventoryPageIndex = 0; loadData(); });
        loadData();
    }

    private void loadData() {
        try {
            List<InventoryRepository.PendingCard> pending = repository.pendingCards(searchField.getText());
            List<InventoryRepository.InventoryCard> inventory = repository.inventory(searchField.getText());
            if (!pending.isEmpty() && !automaticBatchRunning) startAutomaticBatch(pending);
            pendingTable.getItems().setAll(pending);
            inventoryRecords = inventory;
            renderInventoryPage();
            pendingCount.setText(pending.size() + (pending.size() == 1 ? " carta pendiente" : " cartas pendientes"));
            if (pending.isEmpty()) {
                clearReview("No hay cartas pendientes de identificación.");
            } else if (automaticBatchRunning) {
                setReviewEnabled(false);
            } else if (selectedCard != null) {
                pendingTable.getSelectionModel().select(pending.stream().filter(card -> card.uploadCardId() == selectedCard.uploadCardId()).findFirst().orElse(null));
            } else {
                pendingTable.getSelectionModel().selectFirst();
            }
        } catch (SQLException e) {
            reviewStatus.setText("No se pudo leer el inventario local.");
        }
    }

    private void renderInventoryPage() {
        int total = inventoryRecords.size();
        int start = Math.min(inventoryPageIndex * inventoryPageLength, total);
        int end = Math.min(start + inventoryPageLength, total);
        inventoryTable.getItems().setAll(inventoryRecords.subList(start, end));
        inventoryPreviousPage.setDisable(inventoryPageIndex == 0);
        inventoryNextPage.setDisable(end >= total);
        inventoryPageStatus.setText(total == 0 ? "Sin registros" : "Mostrando " + (start + 1) + "–" + end + " de " + total);
        inventoryCount.setText(total + (total == 1 ? " carta" : " cartas"));
    }

    private void updateInventoryPrices() {
        List<InventoryRepository.InventoryCard> cards;
        try { cards = repository.inventory(""); }
        catch (SQLException error) {
            inventoryActionStatus.setText("No se pudo cargar el inventario para actualizar precios.");
            return;
        }
        if (cards.isEmpty()) { inventoryActionStatus.setText("No hay cartas para actualizar."); return; }
        updatePricesButton.setDisable(true);
        Task<Integer> task = new Task<>() {
            @Override protected Integer call() throws Exception {
                int updated = 0;
                for (int i = 0; i < cards.size(); i++) {
                    InventoryRepository.InventoryCard card = cards.get(i);
                    updateMessage("Consultando " + (i + 1) + " de " + cards.size());
                    var match = catalogForGame(card.game()).find(card.game(), card.name(), "", "", card.rarity()).orElse(null);
                    Double unitPrice = match == null ? null : match.referencePriceUsd();
                    if (unitPrice != null && Double.isFinite(unitPrice) && unitPrice > 0) {
                        repository.updateMarketPrice(card.printingId(), unitPrice); updated++;
                    }
                }
                return updated;
            }
        };
        inventoryActionStatus.textProperty().bind(task.messageProperty());
        task.setOnSucceeded(event -> {
            inventoryActionStatus.textProperty().unbind();
            inventoryActionStatus.setText("Precios actualizados: " + task.getValue());
            updatePricesButton.setDisable(false); loadData();
        });
        task.setOnFailed(event -> {
            inventoryActionStatus.textProperty().unbind(); inventoryActionStatus.setText("No se pudo completar la consulta.");
            updatePricesButton.setDisable(false);
            Alert alert = new Alert(Alert.AlertType.ERROR, task.getException().getMessage(), ButtonType.OK);
            alert.setHeaderText("Error al actualizar precios"); alert.showAndWait();
        });
        Thread worker = new Thread(task, "inventory-price-refresh"); worker.setDaemon(true); worker.start();
    }

    private void exportInventory() {
        if (inventoryRecords.isEmpty()) { inventoryActionStatus.setText("No hay cartas para exportar."); return; }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Exportar inventario");
        chooser.setInitialFileName("inventario-stoqa.xlsx");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Libro de Excel", "*.xlsx"));
        java.io.File selected = chooser.showSaveDialog(stage);
        if (selected == null) return;
        Path target = selected.toPath();
        if (!target.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".xlsx")) target = target.resolveSibling(target.getFileName() + ".xlsx");
        List<CardPriceWorkbookExporter.PriceRow> rows = inventoryRecords.stream().map(card -> {
            Double usd = card.unitPrice();
            if (usd != null && "COP".equalsIgnoreCase(card.currency())) usd /= usdCopRate;
            return new CardPriceWorkbookExporter.PriceRow(card.previewPageNumber(), card.name(), card.code(), card.rarity(),
                    card.previewPdfPath(), null, usd, "Precio actual del inventario");
        }).toList();
        Path exportPath = target;
        exportInventoryButton.setDisable(true);
        Task<Void> task = new Task<>() {
            @Override protected Void call() throws Exception {
                updateMessage("Preparando imágenes y creando Excel…");
                new CardPriceWorkbookExporter().export(exportPath, rows, usdCopRate, LocalDate.now());
                return null;
            }
        };
        inventoryActionStatus.textProperty().bind(task.messageProperty());
        task.setOnSucceeded(event -> {
            inventoryActionStatus.textProperty().unbind();
            inventoryActionStatus.setText("Inventario exportado: " + exportPath.getFileName());
            exportInventoryButton.setDisable(false);
        });
        task.setOnFailed(event -> {
            inventoryActionStatus.textProperty().unbind(); inventoryActionStatus.setText("No se pudo exportar el inventario.");
            exportInventoryButton.setDisable(false);
            Alert alert = new Alert(Alert.AlertType.ERROR, task.getException().getMessage(), ButtonType.OK);
            alert.setHeaderText("Error al crear el Excel"); alert.showAndWait();
        });
        Thread worker = new Thread(task, "inventory-excel-export"); worker.setDaemon(true); worker.start();
    }

    private void startAutomaticBatch(List<InventoryRepository.PendingCard> pending) {
        List<InventoryRepository.PendingCard> queue = pending.stream()
                .filter(card -> attemptedCards.add(card.uploadCardId())).toList();
        if (queue.isEmpty()) return;
        automaticBatchRunning = true;
        setReviewEnabled(false);
        recognitionProgress.setProgress(0);
        recognitionProgress.setVisible(true); recognitionProgress.setManaged(true);
        recognitionStatus.setText("Preparando reconocimiento automático de " + queue.size() + " páginas…");
        recognitionStatus.setVisible(true); recognitionStatus.setManaged(true);

        Task<BatchSummary> task = new Task<>() {
            @Override protected BatchSummary call() {
                int identified = 0;
                int failed = 0;
                for (int i = 0; i < queue.size(); i++) {
                    InventoryRepository.PendingCard card = queue.get(i);
                    updateMessage("Leyendo página " + (i + 1) + " de " + queue.size() + " · " + card.fileName());
                    try {
                        CardRecognitionService.PageAnalysis analysis = recognitionService.analyze(card);
                        if (saveAutomaticIdentification(card, analysis)) identified++;
                        else failed++;
                    } catch (Exception error) {
                        // OCR/catalog failures stay pending for manual identification.
                        failed++;
                    }
                    updateProgress(i + 1, queue.size());
                }
                return new BatchSummary(queue.size(), identified, failed);
            }
        };
        recognitionProgress.progressProperty().bind(task.progressProperty());
        recognitionStatus.textProperty().bind(task.messageProperty());
        task.setOnSucceeded(event -> {
            recognitionProgress.progressProperty().unbind();
            recognitionStatus.textProperty().unbind();
            automaticBatchRunning = false;
            BatchSummary summary = task.getValue();
            recognitionStatus.setText("Reconocimiento terminado: " + summary.identified() + " identificadas, "
                    + (summary.total() - summary.identified()) + " pendientes" +
                    (summary.failed() == 0 ? "." : " (" + summary.failed() + " páginas para reintentar)."));
            recognitionProgress.setVisible(false); recognitionProgress.setManaged(false);
            loadData();
        });
        task.setOnFailed(event -> {
            recognitionProgress.progressProperty().unbind();
            recognitionStatus.textProperty().unbind();
            automaticBatchRunning = false;
            recognitionStatus.setText("El reconocimiento se detuvo: " + task.getException().getMessage());
            recognitionProgress.setVisible(false); recognitionProgress.setManaged(false);
            loadData();
        });
        Thread worker = new Thread(task, "card-upload-recognition");
        worker.setDaemon(true);
        worker.start();
    }

    private boolean saveAutomaticIdentification(InventoryRepository.PendingCard card,
                                                CardRecognitionService.PageAnalysis analysis) {
        var match = analysis == null ? null : analysis.match();
        if (match == null) return false;
        if (!"IDENTIFIED".equals(analysis.recognitionState())) return false;
        String name = match.name();
        if (name == null || name.isBlank()) return false;
        Double price = analysis != null && analysis.price() != null ? bestUsdPrice(analysis.price()) : null;
        if (price == null || !Double.isFinite(price) || price <= 0) price = null;
        boolean exactPrinting = match.exactPrinting() && !match.collectorCode().isBlank();
        // A catalog-confirmed card with a positive unit price can be identified
        // even when the set code is missing. Keep unconfirmed printing fields blank.
        if (!exactPrinting && price == null) return false;
        String scannedCode = analysis == null ? "" : analysis.collectorCode();
        String code = exactPrinting ? match.collectorCode() : scannedCode;
        String set = exactPrinting ? match.setName() : "";
        String language = exactPrinting ? match.language() : "";
        if (price == null) price = 0.0;
        String rarity = card.referenceRarity() == null || card.referenceRarity().isBlank()
                ? (match.rarity().isBlank() ? "Sin especificar" : match.rarity())
                : card.referenceRarity();
        try {
            repository.identify(card.uploadCardId(), new InventoryRepository.Identification(
                    card.game(), name, code, set, language, rarity, 1, price, "USD", price == 0.0));
            return true;
        } catch (SQLException | IllegalArgumentException e) {
            return false;
        }
    }

    private record BatchSummary(int total, int identified, int failed) { }

    private void selectCard(InventoryRepository.PendingCard card) {
        if (card == null) return;
        selectedCard = card;
        setReviewEnabled(true);
        nameField.clear(); codeField.clear(); setField.clear(); languageField.clear();
        rarityField.setText(card.referenceRarity() == null ? "" : card.referenceRarity());
        quantityField.setText("1"); priceField.clear(); currencyChoice.setValue(null);
        reviewStatus.setText("Completa los datos que puedas confirmar visualmente.");
        renderPreview(card);
    }

    private void renderPreview(InventoryRepository.PendingCard card) {
        pagePreview.setImage(null);
        previewStatus.setText("Cargando imagen de la página " + card.pageNumber() + " desde el PDF...");
        Task<Image> imageTask = new Task<>() {
            @Override protected Image call() throws Exception { return recognitionService.renderPreview(card); }
        };
        imageTask.setOnSucceeded(event -> {
            if (selectedCard != null && selectedCard.uploadCardId() == card.uploadCardId()) {
                pagePreview.setImage(imageTask.getValue());
                previewStatus.setText(card.fileName() + " · Página " + card.pageNumber());
            }
        });
        imageTask.setOnFailed(event -> {
            if (selectedCard != null && selectedCard.uploadCardId() == card.uploadCardId())
                previewStatus.setText("No se pudo cargar la página del PDF: " + imageTask.getException().getMessage());
        });
        Thread imageWorker = new Thread(imageTask, "card-pdf-page-preview");
        imageWorker.setDaemon(true);
        imageWorker.start();

        reviewStatus.setText("Leyendo nombre y código de la carta...");
        Task<CardRecognitionService.PageAnalysis> task = new Task<>() {
            @Override protected CardRecognitionService.PageAnalysis call() throws Exception {
                return recognitionService.analyze(card);
            }
        };
        task.setOnSucceeded(event -> {
            CardRecognitionService.PageAnalysis analysis = task.getValue();
            if (selectedCard == null || selectedCard.uploadCardId() != card.uploadCardId()) return;
            ocrDiagnostics.setText("Estado: " + analysis.recognitionState() + " · confianza "
                    + Math.round(analysis.confidence() * 100) + "% · " + analysis.reason()
                    + " · Expansión: " + analysis.expansionCode() + " · Número: " + analysis.collectorNumber()
                    + (analysis.setTotal().isBlank() ? "" : "/" + analysis.setTotal())
                    + "\nOCR bruto: " + analysis.rawText());
            if (analysis.match() != null) {
                var match = analysis.match();
                nameField.setText(analysis.title().isBlank() ? match.name() : analysis.title());
                codeField.setText(analysis.collectorCode().isBlank()
                        ? (match.exactPrinting() ? match.collectorCode() : "") : analysis.collectorCode());
                setField.setText(match.exactPrinting() ? match.setName() : "");
                languageField.setText(match.exactPrinting() ? match.language() : "");
                if (analysis.price() != null && analysis.price().marketUsd() != null) {
                    priceField.setText(Double.toString(analysis.price().marketUsd()));
                    currencyChoice.setValue("USD");
                } else {
                    priceField.clear();
                    currencyChoice.setValue(null);
                }
                rarityField.setText(card.referenceRarity() == null ? match.rarity() : card.referenceRarity());
                reviewStatus.setText("IDENTIFIED".equals(analysis.recognitionState())
                        ? "Nombre y código confirmados; se guardará con el precio consultado o 0 si no está disponible."
                        : "El catálogo propone el nombre, pero el código no confirmó la impresión. Revisa antes de guardar.");
            } else {
                boolean hasBackupName = analysis.rawText().contains("Nombre de respaldo: ");
                nameField.setText(!analysis.title().isBlank() ? analysis.title() : (hasBackupName ? analysis.title() : ""));
                codeField.setText(analysis.collectorCode());
                setField.clear();
                languageField.clear();
                rarityField.setText(card.referenceRarity());
                priceField.clear();
                currencyChoice.setValue(null);
                reviewStatus.setText(!analysis.title().isBlank()
                        ? "Nombre y código leídos del PDF. El catálogo no confirmó la impresión; revisa los datos."
                        : hasBackupName
                        ? "El CSV propone este nombre, pero la impresión no se confirmó. Revisa los datos antes de guardar."
                        : "El catálogo no confirmó un nombre. Verifica la carta y escribe el nombre correcto antes de guardar.");
            }
        });
        task.setOnFailed(event -> {
            previewStatus.setText(task.getException().getMessage());
            if (selectedCard != null && selectedCard.uploadCardId() == card.uploadCardId())
                reviewStatus.setText("No se pudo completar el reconocimiento automático. Revisa la carta y captura sus datos.");
        });
        Thread worker = new Thread(task, "card-page-recognition");
        worker.setDaemon(true);
        worker.start();
    }

    @FXML private void saveIdentification() {
        if (selectedCard == null) return;
        try {
            String priceText = priceField.getText() == null ? "" : priceField.getText().trim();
            Double price = priceText.isBlank() ? null : Double.parseDouble(priceText.replace(" ", "").replace(',', '.'));
            repository.identify(selectedCard.uploadCardId(), new InventoryRepository.Identification(
                    selectedCard.game(), nameField.getText(), codeField.getText(), setField.getText(),
                    languageField.getText(), rarityField.getText(), Integer.parseInt(quantityField.getText().trim()),
                    price, currencyChoice.getValue(), price == null || price <= 0));
            reviewStatus.setText("Carta identificada y guardada en el inventario.");
            selectedCard = null;
            loadData();
        } catch (NumberFormatException e) {
            reviewStatus.setText("Revisa la cantidad y el precio. Usa punto o coma para los decimales.");
        } catch (IllegalArgumentException e) {
            reviewStatus.setText(e.getMessage());
        } catch (SQLException e) {
            reviewStatus.setText("No se pudo guardar la identificación en la base local.");
        }
    }

    private void clearReview(String message) {
        selectedCard = null;
        setReviewEnabled(false);
        pagePreview.setImage(null);
        ocrDiagnostics.setText("El resultado bruto y su confianza aparecerán aquí.");
        previewStatus.setText(message);
        nameField.clear(); codeField.clear(); setField.clear(); languageField.clear(); rarityField.clear(); quantityField.setText("1"); priceField.clear();
    }

    private void editInventoryCard(InventoryRepository.InventoryCard card) {
        Dialog<InventoryRepository.Identification> dialog = new Dialog<>();
        dialog.setTitle("Editar carta identificada");
        dialog.setHeaderText(card.name());
        ButtonType save = new ButtonType("Guardar cambios", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
        TextField name = new TextField(card.name());
        TextField code = new TextField(empty(card.code()));
        TextField game = new TextField(card.game());
        TextField set = new TextField(empty(card.setName()));
        TextField language = new TextField(empty(card.language()));
        TextField rarity = new TextField(card.rarity());
        TextField quantity = new TextField(Integer.toString(card.quantity()));
        TextField price = new TextField(card.unitPrice() == null ? "0" : Double.toString(card.unitPrice()));
        ComboBox<String> currency = new ComboBox<>(); currency.getItems().setAll("USD", "COP");
        currency.setValue(card.currency() == null ? "USD" : card.currency());
        GridPane fields = new GridPane(); fields.setHgap(10); fields.setVgap(8);
        String[] labels = {"Nombre", "Código", "Juego", "Expansión", "Idioma", "Rareza", "Cantidad", "Precio", "Moneda"};
        javafx.scene.Node[] controls = {name, code, game, set, language, rarity, quantity, price, currency};
        for (int i = 0; i < labels.length; i++) {
            fields.add(new Label(labels[i]), 0, i); fields.add(controls[i], 1, i);
            if (controls[i] instanceof TextField text) text.setPrefColumnCount(26);
        }
        dialog.getDialogPane().setContent(fields);
        dialog.setResultConverter(button -> {
            if (button != save) return null;
            try {
                return new InventoryRepository.Identification(game.getText(), name.getText(), code.getText(), set.getText(),
                        language.getText(), rarity.getText(), Integer.parseInt(quantity.getText().trim()),
                        Double.parseDouble(price.getText().replace(',', '.').trim()), currency.getValue());
            } catch (RuntimeException invalid) { return null; }
        });
        dialog.showAndWait().ifPresent(identification -> {
            try {
                repository.updateInventory(card.printingId(), identification);
                if (identification.unitPrice() == null || identification.unitPrice() <= 0) {
                    refreshEditedCardPrice(card.printingId(), identification);
                } else {
                    loadData();
                }
            }
            catch (SQLException | IllegalArgumentException failure) {
                Alert alert = new Alert(Alert.AlertType.ERROR, failure.getMessage(), ButtonType.OK);
                alert.setHeaderText("No se pudieron guardar los cambios"); alert.showAndWait();
            }
        });
    }

    private void refreshEditedCardPrice(long printingId, InventoryRepository.Identification identification) {
        inventoryActionStatus.setText("Cambios guardados. Buscando precio maximo por rareza...");
        Task<Double> task = new Task<>() {
            @Override protected Double call() throws Exception {
                var match = catalogForGame(identification.game()).find(identification.game(), identification.name(), "", "",
                        identification.rarity()).orElse(null);
                return match == null ? null : match.referencePriceUsd();
            }
        };
        task.setOnSucceeded(event -> {
            try {
                Double unitPrice = task.getValue();
                if (unitPrice != null && Double.isFinite(unitPrice) && unitPrice > 0) {
                    repository.updateMarketPrice(printingId, unitPrice);
                    inventoryActionStatus.setText("Precio maximo de rareza actualizado.");
                } else {
                    inventoryActionStatus.setText("No se encontro precio para esa rareza.");
                }
                loadData();
            } catch (SQLException failure) {
                inventoryActionStatus.setText("Cambios guardados, pero no se pudo guardar el precio consultado.");
            }
        });
        task.setOnFailed(event -> {
            inventoryActionStatus.setText("Fallo la consulta del precio maximo de rareza.");
            loadData();
        });
        Thread worker = new Thread(task, "edited-card-price-refresh");
        worker.setDaemon(true);
        worker.start();
    }

    private static Double bestUsdPrice(com.stoqa.scanner.pricing.CardPriceProvider.PriceQuote quote) {
        Double market = quote.marketUsd();
        if (market != null && Double.isFinite(market) && market > 0) return market;
        Double lowest = quote.lowestUsd();
        return lowest != null && Double.isFinite(lowest) && lowest > 0 ? lowest : null;
    }

    private void showCardDetails(InventoryRepository.InventoryCard card) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("Consultar carta");
        dialog.setHeaderText(card.name());
        dialog.getDialogPane().getStyleClass().add("card-details-dialog");
        dialog.getDialogPane().getStylesheets().add(
                getClass().getResource("/com/stoqa/scanner/ui/theme.css").toExternalForm());
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);

        ImageView image = new ImageView();
        image.setFitWidth(280); image.setFitHeight(392); image.setPreserveRatio(true); image.setSmooth(true);
        image.setStyle("-fx-effect: dropshadow(gaussian, #101A2D33, 10, 0.2, 0, 2);");
        String key = card.previewPdfPath() == null ? null : CardThumbnailService.key(card.previewPdfPath(), card.previewPageNumber());
        if (key != null) {
            Image cached = CardThumbnailService.cached(key + "#detail");
            if (cached != null) image.setImage(cached);
            else CardThumbnailService.loadLarge(key, card.previewPdfPath(), card.previewPageNumber(), image::setImage);
        }

        GridPane details = new GridPane(); details.setHgap(12); details.setVgap(10);
        String[] labels = {"Código", "Juego", "Expansión", "Rareza", "Cantidad", "Precio unitario (USD)", "Valor en pesos colombianos"};
        String[] values = {empty(card.code()), empty(card.game()), empty(card.setName()), empty(card.rarity()),
                Integer.toString(card.quantity()), formatUsd(card), formatCop(card)};
        for (int i = 0; i < labels.length; i++) {
            Label label = new Label(labels[i]); label.getStyleClass().add("card-detail-label");
            Label value = new Label(values[i]); value.getStyleClass().add("card-detail-value"); value.setWrapText(true);
            details.add(label, 0, i); details.add(value, 1, i);
        }
        javafx.scene.layout.HBox content = new javafx.scene.layout.HBox(22, image, details);
        content.setAlignment(javafx.geometry.Pos.TOP_LEFT);
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().setPrefWidth(800);
        dialog.getDialogPane().setMinHeight(500);
        dialog.showAndWait();
    }

    private static String empty(String value) { return value == null || value.isBlank() ? "—" : value; }

    private CardCatalogProvider catalogForGame(String game) {
        return game != null && game.toLowerCase(Locale.ROOT).contains("pok") ? pokemonPriceCatalog : priceCatalog;
    }

    private void setReviewEnabled(boolean enabled) {
        nameField.setDisable(!enabled); codeField.setDisable(!enabled); setField.setDisable(!enabled);
        languageField.setDisable(!enabled); rarityField.setDisable(!enabled); quantityField.setDisable(!enabled);
        priceField.setDisable(!enabled); currencyChoice.setDisable(!enabled); saveButton.setDisable(!enabled);
    }

    private String formatUsd(InventoryRepository.InventoryCard card) {
        if (card.unitPrice() == null || card.currency() == null) return "0.00";
        double usd = "COP".equalsIgnoreCase(card.currency()) ? card.unitPrice() / usdCopRate : card.unitPrice();
        NumberFormat format = NumberFormat.getNumberInstance(Locale.US);
        format.setMinimumFractionDigits(2); format.setMaximumFractionDigits(2);
        return format.format(usd);
    }

    private String formatCop(InventoryRepository.InventoryCard card) {
        if (card.unitPrice() == null || card.currency() == null) return "0";
        double cop = "USD".equalsIgnoreCase(card.currency()) ? card.unitPrice() * usdCopRate : card.unitPrice();
        return NumberFormat.getNumberInstance(Locale.forLanguageTag("es-CO")).format(Math.round(cop));
    }

    @FXML private void openDashboard(Event event) { navigate(() -> ScreenRouter.showDashboard(database, stage)); }
    @FXML private void openManualUpload(Event event) { navigate(() -> ScreenRouter.showManualUpload(database, stage, this::loadData)); }
    @FXML private void openUploadHistory(Event event) { navigate(() -> ScreenRouter.showHistory(database, stage)); }
    private void navigate(IoAction action) {
        try { action.run(); }
        catch (IOException e) { reviewStatus.setText("No se pudo cambiar de módulo."); }
    }
    @FunctionalInterface private interface IoAction { void run() throws IOException; }
}
