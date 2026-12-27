package com.intermanage.backend.assistant.component;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.exception.InvalidWorkbookException;
import com.intermanage.backend.common.component.ScanFiles;
import com.intermanage.backend.common.component.XlsReader;
import com.intermanage.backend.common.component.XlsxReader;
import com.intermanage.backend.common.exception.ApiException;

/**
 * Plik dodany do pytania w postaci, którą rozumie model. Zdjęcia i PDF idą bez zmian, GIF, BMP i TIFF jako PNG (każda
 * strona osobno), a Excel, Word, CSV i inne pliki z tekstem jako sam tekst. ZIP to pliki, które są w środku. Rodzaj
 * poznajemy po zawartości, nie po nazwie.
 */
@Component
public class AssistantFiles {

    /** Tyle tekstu z jednego pliku dostaje model; dalej jest dopisek, że plik jest dłuższy. */
    static final int TEXT_LENGTH = 40_000;
    static final String TEXT = "text/plain;charset=UTF-8";
    static final String HEIC = "image/heic";
    private static final String BINARY = "application/octet-stream";
    /** Ochrona przed „bombą zip” i zdjęciem, które po rozpakowaniu zajęłoby całą pamięć. */
    private static final int MAX_ENTRY_BYTES = 30 * 1024 * 1024;
    private static final int MAX_UNPACKED_BYTES = 60 * 1024 * 1024;
    private static final long MAX_PIXELS = 60_000_000L;
    private static final int NAME_LENGTH = 200;
    private static final Charset WINDOWS = Charset.forName("windows-1250");
    private static final Pattern ENTITY = Pattern.compile("&(#x[0-9a-fA-F]{1,6}|#\\d{1,7}|amp|lt|gt|quot|apos|nbsp);");
    private static final Pattern RTF = Pattern.compile(
            "\\\\'([0-9a-fA-F]{2})|\\\\u(-?\\d+) ?(?:\\\\'[0-9a-fA-F]{2}|\\?)?|\\\\([a-z]+)(-?\\d+)? ?|\\\\([^a-z])"
                    + "|([{}])|([^\\\\{}\\r\\n]+)");
    private static final List<String> RTF_HIDDEN = List.of("fonttbl", "colortbl", "stylesheet", "info", "pict",
            "listtable", "listoverridetable", "themedata", "datastore", "generator");

    private final XlsxReader xlsx;
    private final XlsReader xls;

    public AssistantFiles(XlsxReader xlsx, XlsReader xls) {
        this.xlsx = xlsx;
        this.xls = xls;
    }

    /** Jeden plik z formularza; TIFF i ZIP dają ich kilka. Nieobsługiwany = 400 z podpowiedzią, co zrobić. */
    public List<AssistantPhotoReader.Photo> read(String rawName, byte[] content) {
        return read(rawName, content, true);
    }

    private List<AssistantPhotoReader.Photo> read(String rawName, byte[] content, boolean unpack) {
        String name = name(rawName);
        String scan = ScanFiles.contentType(content);
        if (scan != null) {
            return List.of(new AssistantPhotoReader.Photo(content, scan, name, null));
        }
        if (isHeic(content)) {
            return List.of(new AssistantPhotoReader.Photo(content, HEIC, name, null));
        }
        if (starts(content, "GIF8") || starts(content, "BM") || starts(content, "II*\0") || starts(content, "MM\0*")) {
            List<AssistantPhotoReader.Photo> pages = images(name, content);
            if (!pages.isEmpty()) {
                return pages;
            }
        }
        if (starts(content, "PK\3\4")) {
            return zip(name, content, unpack);
        }
        if (starts(content, "\u00d0\u00cf\u0011\u00e0")) {
            try {
                return List.of(document(name, content, "application/vnd.ms-excel", rows(xls.readFirstSheet(content))));
            } catch (InvalidWorkbookException e) {
                throw unreadable(name, "Zapisz go jako .docx, .xlsx albo PDF i dodaj jeszcze raz");
            }
        }
        if (starts(content, "{\\rtf")) {
            return List.of(document(name, content, "application/rtf", rtf(content)));
        }
        String text = text(content);
        if (text == null) {
            throw unreadable(name, "Dodaj zdjęcie, PDF, Excel, Word, CSV albo plik tekstowy");
        }
        // Strona WWW i SVG też jako zwykły tekst: przeglądarka nie może ich uruchomić z adresu aplikacji.
        return List.of(document(name, content, TEXT, looksLikeMarkup(text) ? markup(text) : text));
    }

    // --- archiwa: Office, OpenDocument, zwykły ZIP ---

    private List<AssistantPhotoReader.Photo> zip(String name, byte[] content, boolean unpack) {
        Map<String, byte[]> entries;
        try {
            entries = entries(content);
        } catch (IOException | IllegalArgumentException e) {
            throw unreadable(name, "Plik jest uszkodzony, zaszyfrowany albo za duży po rozpakowaniu");
        }
        if (entries.containsKey("xl/workbook.xml")) {
            return List.of(document(name, content,
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", workbook(name, content)));
        }
        if (entries.containsKey("word/document.xml")) {
            return List.of(document(name, content,
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    markup(utf8(entries.get("word/document.xml")))));
        }
        if (entries.containsKey("ppt/presentation.xml")) {
            return List.of(document(name, content,
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                    entries.entrySet().stream().filter(entry -> entry.getKey().matches("ppt/slides/slide\\d+\\.xml"))
                            .sorted(Comparator.comparingInt(entry -> Integer
                                    .parseInt(entry.getKey().replaceAll("\\D", ""))))
                            .map(entry -> markup(utf8(entry.getValue()))).collect(Collectors.joining("\n\n"))));
        }
        if (entries.containsKey("content.xml") && entries.containsKey("mimetype")) {
            String type = utf8(entries.get("mimetype")).strip();
            return List.of(document(name, content, type.startsWith("application/vnd.oasis.opendocument.") ? type
                    : BINARY, markup(utf8(entries.get("content.xml")))));
        }
        if (!unpack) {
            throw unreadable(name, "Archiwum jest w drugim archiwum: rozpakuj je i dodaj pliki osobno");
        }
        List<AssistantPhotoReader.Photo> found = new ArrayList<>();
        entries.forEach((path, file) -> {
            String entry = name(path);
            if (file.length > 0 && !entry.startsWith(".") && !path.startsWith("__MACOSX/")) {
                found.addAll(read(entry, file, false));
            }
        });
        if (found.isEmpty()) {
            throw unreadable(name, "Archiwum jest puste");
        }
        return found;
    }

    private static Map<String, byte[]> entries(byte[] content) throws IOException {
        Map<String, byte[]> result = new LinkedHashMap<>();
        int total = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(content))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.isDirectory()) {
                    continue;
                }
                // Arkusz Excela czyta osobny odczyt prosto z pliku, tu wystarczy wiedzieć, że jest.
                if (entry.getName().startsWith("xl/")) {
                    result.put(entry.getName(), new byte[0]);
                    if (entry.getName().equals("xl/workbook.xml")) {
                        return result;
                    }
                    continue;
                }
                byte[] file = zip.readNBytes(MAX_ENTRY_BYTES + 1);
                total += file.length;
                if (file.length > MAX_ENTRY_BYTES || total > MAX_UNPACKED_BYTES) {
                    throw new IOException("Za duży plik w archiwum");
                }
                result.put(entry.getName(), file);
            }
        }
        return result;
    }

    /** Wszystkie arkusze po kolei, wiersz w linii, komórki po „|”. */
    private String workbook(String name, byte[] content) {
        Path file = null;
        try {
            file = Files.createTempFile("asystent-", ".xlsx");
            Files.write(file, content);
            StringBuilder text = new StringBuilder();
            List<String> sheets = xlsx.sheetNames(file);
            for (String sheet : sheets) {
                if (text.length() > TEXT_LENGTH) {
                    break;
                }
                if (sheets.size() > 1) {
                    text.append("Arkusz „").append(sheet).append("”:\n");
                }
                xlsx.readSheet(file, sheet, (number, cells) -> {
                    if (text.length() <= TEXT_LENGTH) {
                        row(text, cells);
                    }
                });
            }
            return text.toString();
        } catch (IOException | InvalidWorkbookException e) {
            throw unreadable(name, "Zapisz arkusz jeszcze raz w Excelu albo jako PDF");
        } finally {
            if (file != null) {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException e) {
                    file.toFile().deleteOnExit();
                }
            }
        }
    }

    private static String rows(List<List<String>> rows) {
        StringBuilder text = new StringBuilder();
        for (List<String> cells : rows) {
            if (text.length() > TEXT_LENGTH) {
                break;
            }
            row(text, cells);
        }
        return text.toString();
    }

    private static void row(StringBuilder text, List<String> cells) {
        String line = cells.stream().map(cell -> cell == null ? "" : cell.strip().replaceAll("\\s+", " "))
                .collect(Collectors.joining(" | ")).replaceAll("( \\| ?)+$", "");
        if (!line.isBlank()) {
            text.append(line).append('\n');
        }
    }

    // --- tekst ---

    /** Sam tekst z XML Worda, OpenDocument i stron WWW; akapit i wiersz tabeli w osobnej linii. */
    private static String markup(String xml) {
        String text = xml.replaceAll("(?is)<(script|style)\\b.*?</\\1>", "")
                .replaceAll("(?i)</(w:p|text:p)>\\s*(?=</(w:tc|table:table-cell)>)", " ")
                .replaceAll("(?i)</(w:tc|table:table-cell|td|th)>", " | ")
                .replaceAll("(?i)</(w:p|a:p|text:p|text:h|w:tr|table:table-row|tr|p|div|li|h[1-6])>|<(w:br|br)\\b[^>]*>",
                        "\n")
                .replaceAll("<(w:tab|text:tab|text:s)\\b[^>]*>", " ")
                .replaceAll("(?s)<[^>]*>", "");
        return ENTITY.matcher(text).replaceAll(match -> Matcher.quoteReplacement(entity(match.group(1))));
    }

    private static String entity(String code) {
        if (code.startsWith("#")) {
            int value = code.startsWith("#x") ? Integer.parseInt(code.substring(2), 16)
                    : Integer.parseInt(code.substring(1));
            return Character.isValidCodePoint(value) ? Character.toString(value) : "";
        }
        return switch (code) {
            case "amp" -> "&";
            case "lt" -> "<";
            case "gt" -> ">";
            case "quot" -> "\"";
            case "apos" -> "'";
            default -> " ";
        };
    }

    private static boolean looksLikeMarkup(String text) {
        String start = text.stripLeading().toLowerCase(Locale.ROOT);
        return start.startsWith("<!doctype html") || start.startsWith("<html");
    }

    private static String rtf(byte[] content) {
        StringBuilder text = new StringBuilder();
        Matcher matcher = RTF.matcher(new String(content, WINDOWS));
        int depth = 0;
        int hidden = Integer.MAX_VALUE;
        while (matcher.find() && text.length() <= TEXT_LENGTH) {
            if (matcher.group(6) != null) {
                depth += matcher.group(6).equals("{") ? 1 : -1;
                if (depth < hidden) {
                    hidden = Integer.MAX_VALUE;
                }
                continue;
            }
            String word = matcher.group(3);
            if (hidden == Integer.MAX_VALUE && ("*".equals(matcher.group(5)) || word != null && RTF_HIDDEN.contains(word))) {
                hidden = depth;
            }
            if (hidden != Integer.MAX_VALUE) {
                continue;
            }
            if (matcher.group(1) != null) {
                text.append(new String(new byte[] {(byte) Integer.parseInt(matcher.group(1), 16)}, WINDOWS));
            } else if (matcher.group(2) != null) {
                text.append((char) Integer.parseInt(matcher.group(2)));
            } else if (word != null) {
                text.append(switch (word) {
                    case "par", "line", "row" -> "\n";
                    case "cell" -> " | ";
                    case "tab" -> " ";
                    default -> "";
                });
            } else if (matcher.group(5) != null) {
                text.append("\\{}".contains(matcher.group(5)) ? matcher.group(5) : "~".equals(matcher.group(5)) ? " "
                        : "");
            } else {
                text.append(matcher.group(7));
            }
        }
        return text.toString();
    }

    /** Tekst pliku: UTF-8, UTF-16 ze znacznikiem albo Windows-1250 (CSV z polskiego Excela); binarny = {@code null}. */
    private static String text(byte[] content) {
        if (content.length > 1 && (content[0] == (byte) 0xFF && content[1] == (byte) 0xFE
                || content[0] == (byte) 0xFE && content[1] == (byte) 0xFF)) {
            return new String(content, StandardCharsets.UTF_16);
        }
        for (byte one : content) {
            if (one >= 0 && one < 32 && one != '\t' && one != '\n' && one != '\r' && one != '\f' && one != 27) {
                return null;
            }
        }
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(content)).toString();
            return text.startsWith("\uFEFF") ? text.substring(1) : text;
        } catch (CharacterCodingException e) {
            return new String(content, WINDOWS);
        }
    }

    // --- zdjęcia ---

    /** Każda strona TIFF osobno; GIF tylko pierwszą klatką. Pusta lista = to jednak nie zdjęcie. */
    private static List<AssistantPhotoReader.Photo> images(String name, byte[] content) {
        List<AssistantPhotoReader.Photo> pages = new ArrayList<>();
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(content))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                return List.of();
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input);
                int count = starts(content, "GIF8") ? 1 : reader.getNumImages(true);
                if (count > AssistantPhotos.LIMIT) {
                    throw unreadable(name, "Ma " + count + " stron, a do pytania można dodać najwyżej "
                            + AssistantPhotos.LIMIT + ". Zapisz go jako PDF");
                }
                for (int i = 0; i < count; i++) {
                    if ((long) reader.getWidth(i) * reader.getHeight(i) > MAX_PIXELS) {
                        throw unreadable(name, "Zdjęcie ma za dużą rozdzielczość");
                    }
                    pages.add(new AssistantPhotoReader.Photo(png(reader.read(i)), "image/png", name, null));
                }
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof ApiException known) {
                throw known;
            }
            throw unreadable(name, "Zapisz zdjęcie jako JPG albo PNG");
        }
        return pages;
    }

    private static byte[] png(BufferedImage image) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", out)) {
            // Nietypowy zapis kolorów (CMYK, 16 bitów): przerysowany do zwykłego RGB.
            BufferedImage plain = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
            plain.createGraphics().drawImage(image, 0, 0, null);
            ImageIO.write(plain, "png", out);
        }
        return out.toByteArray();
    }

    private static boolean isHeic(byte[] content) {
        if (content.length < 12 || !new String(content, 4, 4, StandardCharsets.ISO_8859_1).equals("ftyp")) {
            return false;
        }
        return List.of("heic", "heix", "hevc", "heim", "heis", "mif1", "msf1")
                .contains(new String(content, 8, 4, StandardCharsets.ISO_8859_1));
    }

    // --- pomocnicze ---

    private static AssistantPhotoReader.Photo document(String name, byte[] content, String type, String raw) {
        String text = raw.replace("\r", "").replaceAll("[ \\t\\u00a0]+", " ").replaceAll("( ?\\n){3,}", "\n\n").strip();
        if (text.isEmpty()) {
            throw unreadable(name, "Nie ma w nim tekstu. Jeśli to skan, dodaj go jako PDF albo zdjęcie");
        }
        if (text.length() > TEXT_LENGTH) {
            text = text.substring(0, TEXT_LENGTH) + "\n(to tylko początek, plik jest dłuższy)";
        }
        return new AssistantPhotoReader.Photo(content, type, name, text);
    }

    private static ApiException unreadable(String name, String hint) {
        return ApiException.badRequest("Nie da się odczytać pliku „" + name + "”. " + hint);
    }

    private static String utf8(byte[] content) {
        return new String(content, StandardCharsets.UTF_8);
    }

    private static boolean starts(byte[] content, String prefix) {
        byte[] bytes = prefix.getBytes(StandardCharsets.ISO_8859_1);
        if (content.length < bytes.length) {
            return false;
        }
        for (int i = 0; i < bytes.length; i++) {
            if (content[i] != bytes[i]) {
                return false;
            }
        }
        return true;
    }

    private static String name(String raw) {
        String name = Objects.requireNonNullElse(raw, "").replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("\\p{Cntrl}", "").strip();
        return name.isEmpty() ? "plik" : name.length() > NAME_LENGTH ? name.substring(name.length() - NAME_LENGTH) : name;
    }
}
