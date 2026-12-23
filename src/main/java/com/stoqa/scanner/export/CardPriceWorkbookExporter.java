package com.stoqa.scanner.export;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.util.Units;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Builds the inventory price workbook sorted by source page. */
public final class CardPriceWorkbookExporter {
    private static final String DATA_SHEET = "Inventario";
    private static final String NOTES_SHEET = "Criterios y pendientes";

    public void export(Path target, List<PriceRow> rows, double copPerUsd, LocalDate checkedOn) throws IOException {
        if (copPerUsd <= 0 || !Double.isFinite(copPerUsd)) throw new IllegalArgumentException("La tasa COP/USD debe ser mayor que cero.");
        Files.createDirectories(target.toAbsolutePath().getParent());
        Map<String, PDDocument> pdfDocuments = new HashMap<>();
        try (Workbook workbook = new XSSFWorkbook()) {
            CellStyle header = headerStyle(workbook);
            CellStyle usd = workbook.createCellStyle();
            usd.setDataFormat(workbook.createDataFormat().getFormat("$#,##0.00"));
            CellStyle cop = workbook.createCellStyle();
            cop.setDataFormat(workbook.createDataFormat().getFormat("[$COP-es-CO] #,##0"));
            Sheet data = workbook.createSheet(DATA_SHEET);
            Sheet notes = workbook.createSheet(NOTES_SHEET);
            createNotes(notes, header, cop, copPerUsd, checkedOn);
            workbook.setActiveSheet(0);
            String[] titles = {"Imagen", "P\u00e1gina PDF", "Carta identificada", "C\u00f3digo de set", "Rareza / impresi\u00f3n", "Precio m\u00ednimo listado (USD)", "Market Price (USD)", "Market Price (COP)", "Notas"};
            Row headings = data.createRow(0);
            for (int i = 0; i < titles.length; i++) {
                Cell cell = headings.createCell(i); cell.setCellValue(titles[i]); cell.setCellStyle(header);
            }
            int rowIndex = 1;
            for (PriceRow price : rows.stream().sorted(Comparator.comparingInt(PriceRow::page)
                    .thenComparing(row -> value(row.name()), String.CASE_INSENSITIVE_ORDER)).toList()) {
                Row row = data.createRow(rowIndex);
                row.setHeightInPoints(82);
                row.createCell(1).setCellValue(price.page());
                row.createCell(2).setCellValue(value(price.name()));
                row.createCell(3).setCellValue(value(price.collectorCode()));
                row.createCell(4).setCellValue(value(price.rarity()));
                setOptionalNumber(row.createCell(5), price.lowestUsd(), usd);
                setOptionalNumber(row.createCell(6), price.marketUsd(), usd);
                Cell copCell = row.createCell(7);
                if (price.marketUsd() != null) {
                    copCell.setCellFormula("G" + (rowIndex + 1) + "*'" + NOTES_SHEET + "'!$B$2");
                    copCell.setCellStyle(cop);
                }
                row.createCell(8).setCellValue(value(price.notes()));
                addThumbnail(workbook, data, rowIndex, price, pdfDocuments);
                rowIndex++;
            }
            workbook.setForceFormulaRecalculation(true);
            data.createFreezePane(0, 1);
            data.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(0, Math.max(0, rowIndex - 1), 0, titles.length - 1));
            int[] widths = {14, 11, 38, 20, 25, 24, 19, 22, 65};
            for (int i = 0; i < widths.length; i++) data.setColumnWidth(i, widths[i] * 256);
            try (OutputStream output = Files.newOutputStream(target)) { workbook.write(output); }
        } finally {
            for (PDDocument document : pdfDocuments.values()) {
                try { document.close(); } catch (IOException ignored) { }
            }
        }
    }

    private static void addThumbnail(Workbook workbook, Sheet sheet, int rowIndex, PriceRow price,
                                     Map<String, PDDocument> documents) throws IOException {
        if (price.imagePdfPath() == null || price.imagePdfPath().isBlank() || price.page() < 1) return;
        PDDocument document = documents.get(price.imagePdfPath());
        if (document == null) {
            Path path = Path.of(price.imagePdfPath());
            if (!Files.isReadable(path)) return;
            document = Loader.loadPDF(path.toFile());
            documents.put(price.imagePdfPath(), document);
        }
        if (price.page() > document.getNumberOfPages()) return;
        BufferedImage source = new PDFRenderer(document).renderImageWithDPI(price.page() - 1, 120);
        BufferedImage cropped = trimWhiteMargins(source);
        double scale = Math.min(72.0 / cropped.getWidth(), 100.0 / cropped.getHeight());
        int width = Math.max(1, (int) Math.round(cropped.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(cropped.getHeight() * scale));
        BufferedImage thumbnail = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = thumbnail.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        graphics.drawImage(cropped, 0, 0, width, height, null);
        graphics.dispose();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(thumbnail, "png", bytes);
        int pictureIndex = workbook.addPicture(bytes.toByteArray(), Workbook.PICTURE_TYPE_PNG);
        ClientAnchor anchor = workbook.getCreationHelper().createClientAnchor();
        anchor.setCol1(0); anchor.setCol2(1); anchor.setRow1(rowIndex); anchor.setRow2(rowIndex + 1);
        anchor.setDx1(3 * Units.EMU_PER_PIXEL); anchor.setDy1(3 * Units.EMU_PER_PIXEL);
        sheet.createDrawingPatriarch().createPicture(anchor, pictureIndex);
    }

    private static BufferedImage trimWhiteMargins(BufferedImage source) {
        int minX = source.getWidth(), minY = source.getHeight(), maxX = -1, maxY = -1;
        for (int y = 0; y < source.getHeight(); y += 2) for (int x = 0; x < source.getWidth(); x += 2) {
            int rgb = source.getRGB(x, y);
            if (((rgb >>> 16) & 255) < 238 || ((rgb >>> 8) & 255) < 238 || (rgb & 255) < 238) {
                minX = Math.min(minX, x); minY = Math.min(minY, y); maxX = Math.max(maxX, x); maxY = Math.max(maxY, y);
            }
        }
        if (maxX < minX || maxY < minY) return source;
        int margin = Math.max(2, Math.min(source.getWidth(), source.getHeight()) / 100);
        minX = Math.max(0, minX - margin); minY = Math.max(0, minY - margin);
        maxX = Math.min(source.getWidth() - 1, maxX + margin); maxY = Math.min(source.getHeight() - 1, maxY + margin);
        return source.getSubimage(minX, minY, maxX - minX + 1, maxY - minY + 1);
    }

    private static void createNotes(Sheet sheet, CellStyle header, CellStyle cop, double rate, LocalDate date) {
        Row heading = sheet.createRow(0);
        heading.createCell(0).setCellValue("Tema"); heading.createCell(1).setCellValue("Detalle");
        heading.getCell(0).setCellStyle(header); heading.getCell(1).setCellStyle(header);
        addNote(sheet, 1, "Tasa configurable COP/USD", rate);
        sheet.getRow(1).getCell(1).setCellStyle(cop);
        addNote(sheet, 2, "Fecha de elaboración", date.toString());
        addNote(sheet, 3, "Orden", "Detalle ordenado por n\u00famero de p\u00e1gina de origen; cartas agrupadas en la p\u00e1gina de su primera impresi\u00f3n registrada.");
        addNote(sheet, 4, "Fuente del precio", "Maximo set_price de YGOPRODeck entre impresiones de la rareza seleccionada.");
        addNote(sheet, 5, "Precios sin dato", "Se dejan vacíos cuando no se pudo resolver con confianza la rareza/impresión o una cotización comparable.");
        addNote(sheet, 6, "Rareza", "Un mismo código puede corresponder a varias rarezas. Revisa las notas por página cuando la foto no permita distinguirlas con seguridad.");
        addNote(sheet, 7, "Automatizacion de precios", "Consulta el catalogo publico YGOPRODeck y toma el precio maximo de la rareza.");
        sheet.setColumnWidth(0, 31 * 256); sheet.setColumnWidth(1, 100 * 256);
        sheet.createFreezePane(0, 1);
    }

    private static void addNote(Sheet sheet, int rowIndex, String label, Object value) {
        Row row = sheet.createRow(rowIndex); row.createCell(0).setCellValue(label);
        if (value instanceof Number number) row.createCell(1).setCellValue(number.doubleValue());
        else row.createCell(1).setCellValue(value.toString());
    }

    private static void setOptionalNumber(Cell cell, Double value, CellStyle style) {
        if (value != null) { cell.setCellValue(value); cell.setCellStyle(style); }
    }

    private static String value(String text) { return text == null ? "" : text; }

    private static CellStyle headerStyle(Workbook workbook) {
        CellStyle style = workbook.createCellStyle();
        style.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        style.setAlignment(HorizontalAlignment.CENTER);
        Font font = workbook.createFont(); font.setBold(true); font.setColor(IndexedColors.WHITE.getIndex()); style.setFont(font);
        return style;
    }

    public record PriceRow(int page, String name, String collectorCode, String rarity, String imagePdfPath,
                           Double lowestUsd, Double marketUsd, String notes) { }
}
