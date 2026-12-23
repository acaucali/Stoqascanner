package com.stoqa.scanner.ui;

import com.stoqa.scanner.persistence.DashboardRepository;
import com.stoqa.scanner.persistence.Database;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.image.Image;
import javafx.stage.Stage;

import java.io.IOException;

/** Replaces the current main view while keeping one primary application window. */
public final class ScreenRouter {
    private ScreenRouter() { }

    public static void showDashboard(Database database, Stage stage) throws IOException {
        FXMLLoader loader = new FXMLLoader(ScreenRouter.class.getResource("/com/stoqa/scanner/ui/dashboard.fxml"));
        loader.setControllerFactory(type -> new DashboardController(database));
        show(loader.load(), stage, "Stoqa Card Scanner");
    }

    public static void showHistory(Database database, Stage stage) throws IOException {
        DashboardRepository repository = new DashboardRepository(database);
        FXMLLoader loader = new FXMLLoader(ScreenRouter.class.getResource("/com/stoqa/scanner/ui/upload-history.fxml"));
        loader.setControllerFactory(type -> new UploadHistoryController(database, repository, stage));
        show(loader.load(), stage, "Historial de cargues · Stoqa Card Scanner");
    }

    public static void showManualUpload(Database database, Stage stage, Runnable onSaved) throws IOException {
        FXMLLoader loader = new FXMLLoader(ScreenRouter.class.getResource("/com/stoqa/scanner/ui/manual-upload.fxml"));
        loader.setControllerFactory(type -> new ManualUploadController(database, onSaved, stage));
        show(loader.load(), stage, "Nuevo escaneo · Stoqa Card Scanner");
    }

    public static void showMiniInventory(Database database, Stage stage) throws IOException {
        showMiniInventory(database, stage, false);
    }

    public static void showMiniInventory(Database database, Stage stage, boolean openPendingTab) throws IOException {
        FXMLLoader loader = new FXMLLoader(ScreenRouter.class.getResource("/com/stoqa/scanner/ui/mini-inventory.fxml"));
        loader.setControllerFactory(type -> new MiniInventoryController(database, stage, openPendingTab));
        show(loader.load(), stage, "Inventario de cargues · Stoqa Card Scanner");
    }

    private static void show(Parent root, Stage stage, String title) {
        Scene currentScene = stage.getScene();
        double width = currentScene == null || currentScene.getWidth() <= 0 ? 1440 : currentScene.getWidth();
        double height = currentScene == null || currentScene.getHeight() <= 0 ? 900 : currentScene.getHeight();
        Scene scene = new Scene(root, width, height);
        scene.getStylesheets().add(ScreenRouter.class.getResource("/com/stoqa/scanner/ui/theme.css").toExternalForm());
        stage.setTitle(title);
        var icon = ScreenRouter.class.getResourceAsStream("/assets/stoqa-card-scanner-icon.png");
        if (icon != null && stage.getIcons().isEmpty()) stage.getIcons().add(new Image(icon));
        stage.setMinWidth(980);
        stage.setMinHeight(700);
        stage.setScene(scene);
    }
}
