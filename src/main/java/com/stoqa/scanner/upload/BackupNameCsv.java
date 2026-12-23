package com.stoqa.scanner.upload;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Reads one card name per CSV row from common Excel encodings. */
public final class BackupNameCsv {
    private BackupNameCsv() { }

    public static List<String> readRows(Path path) throws IOException {
        byte[] bytes = Files.readAllBytes(path);
        String text;
        if (startsWith(bytes, 0xEF, 0xBB, 0xBF)) {
            text = decode(bytes, 3, StandardCharsets.UTF_8);
        } else if (startsWith(bytes, 0xFF, 0xFE)) {
            text = decode(bytes, 2, StandardCharsets.UTF_16LE);
        } else if (startsWith(bytes, 0xFE, 0xFF)) {
            text = decode(bytes, 2, StandardCharsets.UTF_16BE);
        } else {
            try { text = decode(bytes, 0, StandardCharsets.UTF_8); }
            catch (CharacterCodingException invalidUtf8) {
                text = new String(bytes, Charset.forName("windows-1252"));
            }
        }
        if (text.isEmpty()) return List.of();
        List<String> rows = new ArrayList<>(List.of(text.split("\\R", -1)));
        if (rows.getFirst().startsWith("\uFEFF")) rows.set(0, rows.getFirst().substring(1));
        if (text.endsWith("\n") || text.endsWith("\r")) rows.removeLast();
        return rows;
    }

    public static String cardName(String row) {
        String name = row == null ? "" : row.trim();
        if (name.length() >= 2 && name.startsWith("\"") && name.endsWith("\""))
            name = name.substring(1, name.length() - 1).replace("\"\"", "\"");
        return name.trim();
    }

    private static String decode(byte[] bytes, int offset, Charset charset) throws CharacterCodingException {
        return charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset)).toString();
    }

    private static boolean startsWith(byte[] bytes, int... prefix) {
        if (bytes.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) if ((bytes[i] & 0xFF) != prefix[i]) return false;
        return true;
    }
}
