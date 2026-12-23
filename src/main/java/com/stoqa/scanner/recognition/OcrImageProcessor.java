package com.stoqa.scanner.recognition;

import java.awt.image.BufferedImage;

/** Small, dependency-free image preparation for the cropped OCR regions. */
public final class OcrImageProcessor {
    public BufferedImage prepare(BufferedImage source, int scale, boolean threshold) {
        int width = Math.max(1, source.getWidth() * Math.max(1, scale));
        int height = Math.max(1, source.getHeight() * Math.max(1, scale));
        int[] histogram = new int[256];
        int[] gray = new int[width * height];
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
            int rgb = source.getRGB(Math.min(source.getWidth() - 1, x / Math.max(1, scale)),
                    Math.min(source.getHeight() - 1, y / Math.max(1, scale)));
            int value = (int) Math.round(((rgb >> 16 & 255) * .299) + ((rgb >> 8 & 255) * .587) + ((rgb & 255) * .114));
            gray[y * width + x] = value; histogram[value]++;
        }
        int low = percentile(histogram, gray.length, .03), high = percentile(histogram, gray.length, .97);
        int spread = Math.max(1, high - low);
        BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        int cut = threshold ? otsu(gray) : -1;
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
            int value = Math.max(0, Math.min(255, (gray[y * width + x] - low) * 255 / spread));
            if (threshold) value = value < cut ? 0 : 255;
            result.getRaster().setSample(x, y, 0, value);
        }
        return result;
    }

    public BufferedImage invert(BufferedImage source) {
        BufferedImage result = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < source.getHeight(); y++) for (int x = 0; x < source.getWidth(); x++) {
            result.getRaster().setSample(x, y, 0, 255 - source.getRaster().getSample(x, y, 0));
        }
        return result;
    }

    private static int percentile(int[] histogram, int total, double fraction) {
        int goal = (int) Math.ceil(total * fraction), seen = 0;
        for (int i = 0; i < histogram.length; i++) { seen += histogram[i]; if (seen >= goal) return i; }
        return 255;
    }
    private static int otsu(int[] pixels) {
        int[] hist = new int[256]; for (int p : pixels) hist[p]++;
        long totalSum = 0; for (int i = 0; i < 256; i++) totalSum += (long) i * hist[i];
        long backgroundSum = 0; int background = 0, total = pixels.length; double best = -1; int selected = 127;
        for (int i = 0; i < 256; i++) {
            background += hist[i]; if (background == 0) continue;
            int foreground = total - background; if (foreground == 0) break;
            backgroundSum += (long) i * hist[i];
            double meanBackground = (double) backgroundSum / background;
            double meanForeground = (double) (totalSum - backgroundSum) / foreground;
            double between = (double) background * foreground * Math.pow(meanBackground - meanForeground, 2);
            if (between > best) { best = between; selected = i; }
        }
        return selected;
    }
}
