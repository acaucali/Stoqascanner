package com.stoqa.scanner.application;

import com.stoqa.scanner.persistence.Database;
import com.stoqa.scanner.ui.DashboardController;
import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.image.Image;
import javafx.scene.Scene;
import javafx.stage.Stage;
import java.io.IOException;

public final class StoqaScannerApplication extends Application {
    @Override public void start(Stage stage) throws IOException {
        Database database = new Database();
        database.migrate();
        FXMLLoader loader = new FXMLLoader(getClass().getResource("/com/stoqa/scanner/ui/dashboard.fxml"));
        loader.setControllerFactory(type -> new DashboardController(database));
        Scene scene = new Scene(loader.load(), 1440, 900);
        scene.getStylesheets().add(getClass().getResource("/com/stoqa/scanner/ui/theme.css").toExternalForm());
        stage.setTitle("Stoqa Card Scanner");
        stage.getIcons().add(new Image(getClass().getResourceAsStream("/assets/stoqa-card-scanner-icon.png")));
        stage.setMinWidth(1080);
        stage.setMinHeight(700);
        stage.setScene(scene);
        stage.show();
    }
    public static void main(String[] args) { launch(args); }
}
