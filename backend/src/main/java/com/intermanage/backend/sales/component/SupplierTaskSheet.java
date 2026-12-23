package com.intermanage.backend.sales.component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.Nip;
import com.intermanage.backend.common.component.XlsxReader;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.common.exception.InvalidWorkbookException;

/**
 * Lista „zadanie - dostawca” z Excela: pierwszy arkusz, nagłówek w dowolnym wierszu (REJON, Nazwa zadania, Numer
 * dostawcy, Dostawca, NIP; we wzorze wiersz 5), pod nim po wierszu na dostawcę i zadanie.
 */
@Component
public class SupplierTaskSheet {

    private static final List<String> HEADERS = List.of("rejon", "nazwa zadania", "numer dostawcy", "dostawca", "nip");

    public record Row(String regionCode, String taskName, String supplierNumber, String supplierName, String nip) {
    }

    /** {@code skipped}: wiersze, których nie da się użyć, z numerem i powodem. */
    public record Sheet(List<Row> rows, List<String> skipped) {
    }

    private final XlsxReader reader;

    public SupplierTaskSheet(XlsxReader reader) {
        this.reader = reader;
    }

    public Sheet parse(byte[] bytes) {
        Set<Row> rows = new LinkedHashSet<>();
        List<String> skipped = new ArrayList<>();
        Map<String, Integer> columns = new HashMap<>();
        try {
            Path temp = Files.createTempFile("supplier-tasks-", ".xlsx");
            try {
                Files.write(temp, bytes);
                reader.readFirstSheet(temp, (number, cells) -> {
                    if (columns.isEmpty()) {
                        columns.putAll(header(cells));
                    } else {
                        row(number, cells, columns, rows, skipped);
                    }
                });
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (InvalidWorkbookException e) {
            throw ApiException.badRequest(e.getMessage());
        } catch (IOException e) {
            throw ApiException.badRequest("Nie udało się odczytać pliku. Sprawdź, czy nie jest uszkodzony.");
        }
        if (columns.isEmpty()) {
            throw ApiException.badRequest("To nie jest lista zadań dostawców: brak nagłówka z kolumnami REJON, "
                    + "Nazwa zadania, Numer dostawcy, Dostawca i NIP");
        }
        if (rows.isEmpty()) {
            throw ApiException.badRequest("Lista nie ma żadnego dostawcy z rejonem, zadaniem, numerem i NIP-em");
        }
        return new Sheet(List.copyOf(rows), skipped);
    }

    private static Map<String, Integer> header(List<String> cells) {
        Map<String, Integer> columns = new HashMap<>();
        for (int i = 0; i < cells.size(); i++) {
            String name = text(cells, i).toLowerCase(Locale.ROOT);
            if (HEADERS.contains(name)) {
                columns.putIfAbsent(name, i);
            }
        }
        return columns.size() == HEADERS.size() ? columns : Map.of();
    }

    private static void row(int number, List<String> cells, Map<String, Integer> columns, Set<Row> rows,
            List<String> skipped) {
        List<String> values = HEADERS.stream().map(header -> text(cells, columns.get(header))).toList();
        if (values.stream().allMatch(String::isEmpty)) {
            return;
        }
        // Rejon zapisany jako liczba traci zero na początku.
        String region = values.get(0).length() == 1 ? "0" + values.get(0) : values.get(0);
        String nip = values.get(4).replaceAll("\\D", "");
        String problem = null;
        if (!region.matches("\\d{2}")) {
            problem = "rejon nie ma dwóch cyfr";
        } else if (values.get(1).isEmpty() || values.get(1).length() > 200) {
            problem = "brak nazwy zadania";
        } else if (!values.get(2).matches("[A-Za-z0-9]{1,20}")) {
            problem = "nieprawidłowy numer dostawcy";
        } else if (!Nip.isValid(nip)) {
            problem = "nieprawidłowy NIP";
        }
        if (problem != null) {
            String supplier = values.get(3).isEmpty() ? values.get(2) : values.get(3);
            skipped.add("Wiersz " + number + (supplier.isEmpty() ? "" : " (" + supplier + ")") + ": " + problem);
            return;
        }
        String name = values.get(3).isEmpty() ? values.get(2) : values.get(3);
        rows.add(new Row(region, values.get(1), values.get(2), name.substring(0, Math.min(200, name.length())), nip));
    }

    private static String text(List<String> cells, int column) {
        String value = column < cells.size() ? cells.get(column) : null;
        return value == null ? "" : value.replaceAll("[\\s\\u00a0]+", " ").strip();
    }
}
