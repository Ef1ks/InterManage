package com.intermanage.backend.mea.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;

/**
 * Formularz MEA z nowego API portalu ({@code /api/mea2/mea/}), jak {@code AnalizujJsonMea} w eMEA 1.0.26.1129:
 * nagłówek z {@code mea} (numer, opis, okres promocji i rezerwacji), pozycje z {@code produkty} w kolejności {@code lp}
 * z portalu (towary standu idą zaraz za standem). Pozycja: {@code itm} = ITM8 promocyjny, {@code rownolegly.itm} =
 * ITM8 równoległy (CAD) z jego cenami, {@code ces} cena zakupu netto, {@code pub} cena półkowa, {@code marza},
 * {@code trwalosc_dni}; standy wprost ({@code stand}, {@code stand_itm} = stand towaru). Daty rozrzutów są przy każdej
 * pozycji ({@code rozrzuty: [{r, data}]}, do 8): każdy rozrzut z pierwszej pozycji, która ma jego datę (eMEA bierze tylko
 * pierwszą pozycję), najwyżej 4, bo tyle ma rekord zamówienia do ATHOS.
 */
@Component
public class MeaFormParser {

    private static final Logger log = LoggerFactory.getLogger(MeaFormParser.class);

    /** Rozrzutów jest w formularzu do 8, ale zamówienie do ATHOS (rekord 45 znaków) ma miejsce tylko na 4. */
    public static final int MAX_DISPATCHES = 4;

    /** Nieczytelny formularz; komunikat idzie do użytkownika. */
    public static class InvalidForm extends RuntimeException {
        public InvalidForm(String message) {
            super(message);
        }
    }

    public record Form(String number, String title, LocalDate promoFrom, LocalDate promoTo,
            LocalDate reservationFrom, LocalDate reservationTo, List<LocalDate> dispatches, List<Line> lines) {
    }

    /**
     * Pozycja formularza. {@code stand}: pozycja jest standem (cena 0,01 zł, jego towary mają {@code standItm8} = jej
     * ITM8). {@code note}: oznaczenia pozycji z formularza (np. „Megapromocja, Aplikacja mobilna”).
     */
    public record Line(int lp, String meaItm8, String parallelItm8, String ean, String name, String brand,
            Integer packsPerPallet, Integer unitsPerPack, Integer vatPercent, BigDecimal purchasePrice,
            BigDecimal parallelPurchasePrice, BigDecimal shelfPrice, BigDecimal parallelShelfPrice, BigDecimal margin,
            BigDecimal parallelMargin, Integer guaranteedDays, String note, boolean stand, String standItm8) {
    }

    public Form parse(JsonNode body) {
        JsonNode mea = body.path("mea");
        String number = text(mea.path("numer"));
        if (number == null) {
            throw new InvalidForm("To nie jest formularz MEA (brak numeru)");
        }
        Map<String, String> marks = new HashMap<>();
        for (JsonNode mark : body.path("oznaczenia")) {
            String label = text(mark.path("etykieta"));
            if (label != null) {
                marks.put(mark.path("id").asString(""), label);
            }
        }

        LocalDate[] dispatchDates = new LocalDate[MAX_DISPATCHES];
        Set<Integer> laterDispatches = new LinkedHashSet<>();
        List<Line> lines = new ArrayList<>();
        int position = 0;
        for (JsonNode product : body.path("produkty")) {
            position++;
            String meaItm8 = itm8(product.path("itm"));
            if (meaItm8 == null) {
                continue;
            }
            for (JsonNode dispatch : product.path("rozrzuty")) {
                int r = dispatch.path("r").asInt(0);
                LocalDate date = date(dispatch.path("data"));
                if (date == null || r < 1) {
                    continue;
                }
                if (r <= MAX_DISPATCHES) {
                    if (dispatchDates[r - 1] == null) {
                        dispatchDates[r - 1] = date;
                    }
                } else {
                    laterDispatches.add(r);
                }
            }
            JsonNode parallel = product.path("rownolegly");
            Integer lp = integer(product.path("lp"));
            lines.add(new Line(lp == null ? position : lp, meaItm8,
                    parallel.isObject() ? itm8(parallel.path("itm")) : null,
                    text(product.path("ean")),
                    text(product.path("nazwa")),
                    text(product.path("marka")),
                    integer(product.path("opakowan_na_palecie")),
                    integer(product.path("szt_w_opakowaniu")),
                    integer(product.path("vat")),
                    money(product.path("ces")),
                    parallel.isObject() ? money(parallel.path("ces")) : null,
                    money(product.path("pub")),
                    parallel.isObject() ? money(parallel.path("pub")) : null,
                    money(product.path("marza")),
                    parallel.isObject() ? money(parallel.path("marza")) : null,
                    integer(product.path("trwalosc_dni")),
                    note(product.path("oznaczenia"), marks),
                    "true".equalsIgnoreCase(text(product.path("stand"))),
                    itm8(product.path("stand_itm"))));
        }
        if (!laterDispatches.isEmpty()) {
            log.warn("MEA {}: rozrzuty {} poza R1-R{} pominięte (zamówienie do ATHOS ich nie przyjmie)", number,
                    laterDispatches, MAX_DISPATCHES);
        }
        // Rozrzuty po kolei, do pierwszego bez daty w żadnej pozycji.
        List<LocalDate> dispatches = new ArrayList<>();
        for (LocalDate date : dispatchDates) {
            if (date == null) {
                break;
            }
            dispatches.add(date);
        }
        lines.sort(java.util.Comparator.comparingInt(Line::lp));
        return new Form(number, text(mea.path("opis")), date(mea.path("promocja_od")), date(mea.path("promocja_do")),
                date(mea.path("rezerwacja_od")), date(mea.path("rezerwacja_do")), dispatches, lines);
    }

    /** Etykiety oznaczeń pozycji (id z listy {@code oznaczenia} formularza), po przecinku; bez oznaczeń null. */
    private static String note(JsonNode ids, Map<String, String> marks) {
        List<String> labels = new ArrayList<>();
        for (JsonNode id : ids) {
            String label = marks.get(id.asString(""));
            if (label != null && !labels.contains(label)) {
                labels.add(label);
            }
        }
        return labels.isEmpty() ? null : String.join(", ", labels);
    }

    /** Tekst pola; portal oddaje braki jako null, pusty tekst albo „None”. */
    private static String text(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        String value = node.asString("").trim();
        return value.isEmpty() || "None".equals(value) || "null".equals(value) ? null : value;
    }

    /** ITM8 bez zer wiodących, jak w kartotece po {@code ltrim} (portal podaje równoległy jako „06890566”). */
    private static String itm8(JsonNode node) {
        String value = text(node);
        if (value == null) {
            return null;
        }
        String digits = value.replace(" ", "");
        if (!digits.matches("\\d+")) {
            return null;
        }
        String plain = digits.replaceFirst("^0+", "");
        return plain.isEmpty() ? null : plain;
    }

    private static BigDecimal decimal(JsonNode node) {
        String value = text(node);
        if (value == null) {
            return null;
        }
        try {
            return new BigDecimal(value.replace(',', '.'));
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    /** Ceny i marże przychodzą z ułamkami (6.7999), więc zaokrąglamy do grosza. */
    private static BigDecimal money(JsonNode node) {
        BigDecimal number = decimal(node);
        return number == null ? null : number.setScale(2, RoundingMode.HALF_UP);
    }

    private static Integer integer(JsonNode node) {
        BigDecimal number = decimal(node);
        return number == null ? null : number.setScale(0, RoundingMode.HALF_UP).intValue();
    }

    /** Data RRRR-MM-DD (z godziną albo bez). */
    private static LocalDate date(JsonNode node) {
        String value = text(node);
        if (value == null || value.length() < 10) {
            return null;
        }
        try {
            return LocalDate.parse(value.substring(0, 10));
        } catch (DateTimeParseException exception) {
            return null;
        }
    }
}
