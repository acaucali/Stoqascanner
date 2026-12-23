package com.stoqa.scanner.ui;

import javafx.application.Platform;
import javafx.scene.image.Image;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Loads small card previews from the stored upload PDF without blocking the inventory table. */
final class CardThumbnailService {
    private static final Map<String, Image> CACHE = new ConcurrentHashMap<>();
    private static final ExecutorService WORKERS = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "card-thumbnail-loader");
        thread.setDaemon(true);
        return thread;
    });

    private CardThumbnailService() { }

    static String key(String pdfPath, int page) { return pdfPath + "#" + page; }
    static Image cached(String key) { return CACHE.get(key); }

    static void load(String key, String pdfPath, int page, Consumer<Image> completion) {
        WORKERS.execute(() -> {
            Image image = CACHE.computeIfAbsent(key, ignored -> render(pdfPath, page));
            if (image != null) Platform.runLater(() -> completion.accept(image));
        });
    }

    static void loadLarge(String key, String pdfPath, int page, Consumer<Image> completion) {
        String largeKey = key + "#detail";
        WORKERS.execute(() -> {
            Image image = CACHE.computeIfAbsent(largeKey, ignored -> render(pdfPath, page, 280, 392, 180));
            if (image != null) Platform.runLater(() -> completion.accept(image));
        });
    }

    private static Image render(String pdfPath, int pageNumber) {
        return render(pdfPath, pageNumber, 96, 128, 90);
    }

    private static Image render(String pdfPath, int pageNumber, int maxWidth, int maxHeight, float dpi) {
        if (pdfPath == null || pdfPath.isBlank() || pageNumber < 1) return null;
        try {
            Path pdf = Path.of(pdfPath);
            if (!Files.isReadable(pdf)) return null;
            try (PDDocument document = Loader.loadPDF(pdf.toFile())) {
                if (pageNumber > document.getNumberOfPages()) return null;
                BufferedImage source = new PDFRenderer(document).renderImageWithDPI(pageNumber - 1, dpi);
                BufferedImage cropped = trimWhiteMargins(source);
                double scale = Math.min((double) maxWidth / cropped.getWidth(), (double) maxHeight / cropped.getHeight());
                int width = Math.max(1, (int) Math.round(cropped.getWidth() * scale));
                int height = Math.max(1, (int) Math.round(cropped.getHeight() * scale));
                BufferedImage thumbnail = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
                Graphics2D graphics = thumbnail.createGraphics();
                graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                graphics.drawImage(cropped, 0, 0, width, height, null);
                graphics.dispose();
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                ImageIO.write(thumbnail, "png", bytes);
                return new Image(new ByteArrayInputStream(bytes.toByteArray()), width, height, true, true);
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    private static BufferedImage trimWhiteMargins(BufferedImage source) {
        int minX = source.getWidth(), minY = source.getHeight(), maxX = -1, maxY = -1;
        for (int y = 0; y < source.getHeight(); y += 2) {
            for (int x = 0; x < source.getWidth(); x += 2) {
                int rgb = source.getRGB(x, y);
                int red = (rgb >>> 16) & 0xff, green = (rgb >>> 8) & 0xff, blue = rgb & 0xff;
                if (red < 238 || green < 238 || blue < 238) {
                    minX = Math.min(minX, x); minY = Math.min(minY, y);
                    maxX = Math.max(maxX, x); maxY = Math.max(maxY, y);
                }
            }
        }
        if (maxX < minX || maxY < minY) return source;
        int margin = Math.max(2, Math.min(source.getWidth(), source.getHeight()) / 100);
        minX = Math.max(0, minX - margin); minY = Math.max(0, minY - margin);
        maxX = Math.min(source.getWidth() - 1, maxX + margin); maxY = Math.min(source.getHeight() - 1, maxY + margin);
        return source.getSubimage(minX, minY, maxX - minX + 1, maxY - minY + 1);
    }
}
