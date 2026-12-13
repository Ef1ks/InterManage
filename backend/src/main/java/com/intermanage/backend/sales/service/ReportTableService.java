package com.intermanage.backend.sales.service;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.component.XlsxWriter;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.sales.component.ReportTablePdf;
import com.intermanage.backend.sales.component.ReportTableValues;
import com.intermanage.backend.sales.dto.ReportTableRequest;
import com.intermanage.backend.sales.dto.ReportTableRequest.Column;
import com.intermanage.backend.sales.dto.ReportTableRequest.Kind;
import com.intermanage.backend.sales.service.PeriodSummaryService.ExportFile;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Excel i wydruk tabeli raportu z tym, co jest na ekranie: wspólne dla wszystkich raportów, które nie mają własnego
 * pliku. Liczby trafiają do Excela jako liczby (da się je sumować), teksty jako tekst (EAN zachowuje zera).
 */
@Service
public class ReportTableService {

    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final StoreRepository stores;
    private final AppUserRepository users;
    private final XlsxWriter xlsxWriter;
    private final ReportTablePdf tablePdf;

    public ReportTableService(StoreRepository stores, AppUserRepository users, XlsxWriter xlsxWriter,
            ReportTablePdf tablePdf) {
        this.stores = stores;
        this.users = users;
        this.xlsxWriter = xlsxWriter;
        this.tablePdf = tablePdf;
    }

    @Transactional(readOnly = true)
    public ExportFile xlsx(UUID storeId, ReportTableRequest request) {
        validate(request);
        Store store = store(storeId);
        List<XlsxWriter.Row> intro = new ArrayList<>();
        intro.add(XlsxWriter.Row.of(XlsxWriter.Cell.bold(request.title())));
        intro.add(XlsxWriter.Row.of(storeLabel(store)));
        if (request.notes() != null && !request.notes().isEmpty()) {
            intro.add(XlsxWriter.Row.of(String.join(" · ", request.notes())));
        }
        intro.add(XlsxWriter.Row.of());
        List<XlsxWriter.Column> columns = request.columns().stream()
                .map(column -> new XlsxWriter.Column(column.header(), column.width()))
                .toList();
        List<XlsxWriter.Row> rows = request.rows().stream().map(row -> excelRow(request.columns(), row)).toList();
        return new ExportFile(fileName(request.title(), store, "xlsx"), XLSX,
                xlsxWriter.writeRows(sheetName(request.title()), intro, columns, rows));
    }

    @Transactional(readOnly = true)
    public ExportFile pdf(UUID storeId, ReportTableRequest request, UUID userId) {
        validate(request);
        Store store = store(storeId);
        String printedBy = userId != null ? users.findById(userId).map(AppUser::getDisplayName).orElse(null) : null;
        return new ExportFile(fileName(request.title(), store, "pdf"), "application/pdf",
                tablePdf.pdf(request, storeLabel(store), printedBy));
    }

    private static void validate(ReportTableRequest request) {
        int width = request.columns().size();
        if (request.rows().stream().anyMatch(row -> row.size() != width)) {
            throw ApiException.badRequest("Każdy wiersz tabeli musi mieć tyle komórek, ile kolumn.");
        }
    }

    private Store store(UUID storeId) {
        return stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
    }

    private static XlsxWriter.Row excelRow(List<Column> columns, List<String> cells) {
        List<Object> values = new ArrayList<>(cells.size());
        for (int c = 0; c < cells.size(); c++) {
            Kind kind = columns.get(c).kind();
            String value = cells.get(c);
            if (kind == Kind.TEXT || value == null) {
                values.add(value);
                continue;
            }
            var number = ReportTableValues.number(value);
            values.add(number == null ? value : kind == Kind.MONEY ? XlsxWriter.Cell.money(number) : number);
        }
        return new XlsxWriter.Row(values, 0);
    }

    private static String storeLabel(Store store) {
        return "Sklep " + store.getNumber() + " · " + store.getName();
    }

    /** Nazwa arkusza: bez znaków, których Excel nie przyjmuje, najwyżej 31 znaków. */
    private static String sheetName(String title) {
        String name = title.replaceAll("[\\\\/?*\\[\\]:]", " ").trim();
        return name.length() > 31 ? name.substring(0, 31).trim() : name;
    }

    /** Np. „Ujemne stany” → {@code ujemne-stany-09575-2026-12-12.xlsx}. */
    private static String fileName(String title, Store store, String extension) {
        String slug = Normalizer.normalize(title.toLowerCase(Locale.ROOT).replace('ł', 'l'), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-|-$)", "");
        return (slug.isEmpty() ? "raport" : slug) + "-" + store.getNumber() + "-" + LocalDate.now(StoreTime.ZONE)
                + "." + extension;
    }
}
