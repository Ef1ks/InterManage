package com.intermanage.backend.dataentry.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import com.intermanage.backend.common.component.XlsWriter;
import com.intermanage.backend.dataentry.dto.ProductFileRequest;

/**
 * Plik nowych i zmienionych artykułów (CADBEZP, .xls) dla programu sklepu, w układzie z pliku wzorcowego
 * {@code CADBEZP-IMPEK.xls}: 25 kolumn: 19 kolumn danych, 5 pustych (bez nagłówków) i CN (zawsze {@value #CN}). Ref. dostawcy to EAN. Opakowanie i zamówienie minimalne 1, rabat
 * 0, cena po rabacie = cena zakupu, cena sugerowana = cena sprzedaży, PKWIU 0. Marka ma najwyżej
 * {@value #BRAND_LIMIT} znaków jak we wzorze („DR PEPPE”).
 */
public final class ProductFile {

    public static final String CN = "99999980";
    static final int BRAND_LIMIT = 8;
    private static final String KG = "K";

    public static final List<String> HEADERS = List.of("Ref.Dostawct", "Nazwa", "Nazwa Handl.", "Kod EAN13",
            "Opak.Bazy", "Zamówienie minimalne", "Jednostka miary", "Masa/Objętość", "Marka", "CZ", "Rabat",
            "CZ po rabacie", "VAT", "CS", "CS sugerowana", "PKWIU", "Rejon", "Rodzina", "Pod - rodzina",
            "Segment", "", "", "", "", "CN");

    private ProductFile() {
    }

    /**
     * Wiersze 1:1 jak w pliku CADBEZP z Impeka, który program sklepu wczytuje; Segment jak u nich: 0 w pierwszym
     * wierszu, w kolejnych pusty tekst.
     */
    public static List<List<Object>> rows(List<ProductFileRequest.Row> rows) {
        return java.util.stream.IntStream.range(0, rows.size())
                .mapToObj(i -> row(rows.get(i), i == 0 ? (Object) BigDecimal.ZERO : XlsWriter.EMPTY_TEXT)).toList();
    }

    /** {@code EAN;procent VAT} artykułów z EAN-em i stawką, dla makra wczytującego plik. */
    public static List<String> articles(List<ProductFileRequest.Row> rows) {
        return rows.stream().filter(row -> ean(row.ean()) != null && row.vatPercent() != null)
                .map(row -> ean(row.ean()) + ";" + row.vatPercent().stripTrailingZeros().toPlainString())
                .distinct().toList();
    }

    private static List<Object> row(ProductFileRequest.Row row, Object segment) {
        String subfamily = row.subfamilyCode() != null ? row.subfamilyCode().strip() : "";
        BigDecimal purchase = money(row.purchasePrice());
        BigDecimal sale = money(row.salePrice());
        BigDecimal pack = pack(row.pack());
        // Lada tradycyjna (rejony 32 i 33, sery i wędliny na wagę): Mercalys wymaga jednostki kg (ustalenie 11.12.2026).
        String unit = unit(row.unit());
        BigDecimal netContent = row.netContent();
        if (traditional(subfamily) && !KG.equals(unit)) {
            unit = KG;
            netContent = BigDecimal.ONE;
        }
        List<Object> cells = new ArrayList<>(Arrays.asList(
                ean(row.ean()), text(row.name()), text(row.name()), ean(row.ean()), pack, pack, unit,
                netContent, brand(row.brand()), purchase, BigDecimal.ZERO, purchase, vat(row.vatPercent()),
                sale, sale, BigDecimal.ZERO, level(subfamily, 0), level(subfamily, 2), level(subfamily, 4)));
        // CN zawsze domyślny, nie z faktury: Mercalys zna tylko część kodów CN („1905” z faktury dawał „Wprowadzony
        // kod CN nie jest znany lub nie kwalifikuje się do wpisu” i makro stawało, sklep 10023, 9.12.2026).
        cells.addAll(Arrays.asList(segment, null, null, null, null, CN));
        return cells;
    }

    /**
     * Opak.Bazy i Zamówienie minimalne: sztuk w kartonie z dostawy z bazy, bez niego (faktura) 1. Liczba, nie tekst,
     * jak w pliku CADBEZP z Impeka, który program sklepu wczytuje.
     */
    private static BigDecimal pack(BigDecimal pack) {
        return pack != null && pack.signum() > 0 ? pack.stripTrailingZeros() : BigDecimal.ONE;
    }

    /** Tylko kod z cyfr (krótki kod wewnętrzny do 6 cyfr też, Mercalys go przyjmuje); kod zastępczy (nazwa, indeks) to brak EAN-u. */
    private static String ean(String ean) {
        return ean != null && ean.strip().matches("\\d{1,6}|\\d{8,14}") ? ean.strip() : null;
    }

    /** Podrodzina z rejonu lady tradycyjnej: 32 Nabiał Trad, 33 Wędliny Trad. */
    static boolean traditional(String subfamily) {
        return subfamily.startsWith("32") || subfamily.startsWith("33");
    }

    /** Jednostka programu sklepu: P sztuka, K kilogram, L litr. */
    static String unit(String unit) {
        if (unit == null) {
            return "P";
        }
        return switch (unit.strip().toLowerCase(Locale.ROOT)) {
            case "kg" -> KG;
            case "l" -> "L";
            default -> "P";
        };
    }

    static String brand(String brand) {
        if (brand == null || brand.isBlank()) {
            return null;
        }
        String plain = plain(brand);
        return plain.length() > BRAND_LIMIT ? plain.substring(0, BRAND_LIMIT).strip() : plain;
    }

    private static String vat(BigDecimal percent) {
        return percent == null ? null : percent.stripTrailingZeros().toPlainString() + "%";
    }

    private static String level(String subfamily, int from) {
        return subfamily.length() >= from + 2 ? subfamily.substring(from, from + 2) : null;
    }

    private static BigDecimal money(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    /**
     * Nazwa pliku: CADBEZP-<dostawca>[-<nr faktury>].xls, bez znaków niedozwolonych w nazwach plików i bez „..”:
     * agent odrzuca taką nazwę (wyjście z folderu), a „SP. Z O.O.” bez numeru faktury dawało „O.O..xls”.
     */
    public static String fileName(String supplierName, String invoiceNumber) {
        String supplier = supplierPart(supplierName);
        StringBuilder name = new StringBuilder("CADBEZP");
        if (!supplier.isEmpty()) {
            name.append('-').append(supplier);
        }
        if (invoiceNumber != null && !invoiceNumber.isBlank()) {
            name.append('-').append(invoiceNumber.strip());
        }
        return name.toString().replaceAll("[\\\\/:*?\"<>|()\\p{Cntrl}\\s]+", "_").replaceAll("_+", "_")
                .replaceAll("\\.{2,}", ".").replaceAll("[._-]+$", "") + ".xls";
    }

    /** Wielkie litery bez polskich znaków. */
    /** Nazwa dostawcy w nazwie pliku: wielkie litery bez polskich znaków, najwyżej 40 znaków; pusta bez nazwy. */
    public static String supplierPart(String supplierName) {
        String supplier = supplierName == null ? "" : plain(supplierName);
        return supplier.length() > 40 ? supplier.substring(0, 40).strip() : supplier;
    }

    private static String plain(String text) {
        return Normalizer.normalize(text.strip().toUpperCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").replace('Ł', 'L');
    }
}
