package com.intermanage.backend.intake.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.intermanage.backend.dataentry.component.Measure;

/**
 * Kaucje dostawy: kwota kaucji z faktury (pozycje kaucji i obciążenia z kaucją w Rozliczeniu) kontra kaucja, którą
 * policzy program sklepu z kart artykułów (sztuki × kwota kodu kaucji z listy opakowań zwrotnych). Nowy artykuł z
 * kaucją (wskazał go model albo nazwa) dostaje rodzaj z nazwy (puszka, PET, szkło), a artykuł z kartoteki bez kodu
 * kaucji, którego nazwa wskazuje opakowanie zwrotne, jest brany pod uwagę, gdy bez niego suma się nie zgadza. Jeden
 * nowy artykuł bez rodzaju z nazwy dostaje rodzaj z kwoty, gdy pasuje dokładnie jedna. Wynik: kody do ustawienia
 * makrem albo opis rozbieżności (wtedy dostawa idzie do weryfikacji).
 */
public final class DepositCheck {

    /** Rodzaj kaucji z listy opakowań zwrotnych sklepu. */
    public record Kind(short code, String name, BigDecimal value) {
    }

    /**
     * Pozycja z artykułem: {@code pieces} sztuk w programie sklepu (po opakowaniu zbiorczym), {@code catalogCode} kod
     * kaucji z kartoteki (nowy artykuł: pusty), {@code text} nazwy do rodzaju, {@code hinted} kaucję wskazał model albo
     * nazwa z faktury.
     */
    public record Item(int no, boolean known, Short catalogCode, BigDecimal pieces, String text, boolean hinted) {
    }

    /**
     * {@code toSet}: pozycja → kod kaucji do ustawienia na karcie artykułu; {@code expected}: kaucja z kart artykułów
     * po ustawieniu; {@code problem}: rozbieżność (pusta, gdy kaucja się zgadza).
     */
    public record Result(BigDecimal invoiceDeposit, BigDecimal expected, Map<Integer, Short> toSet, String problem) {
    }

    /** Słowa w nazwie artykułu i w nazwie rodzaju z listy opakowań zwrotnych (jak w makrze kaucji z tabeli). */
    private record Words(Pattern item, Pattern kind) {
    }

    private static final List<Words> KIND_WORDS = List.of(
            new Words(Pattern.compile("PUSZ(?!YST)|\\bCAN\\b|\\bPSZ\\b"), Pattern.compile("PUSZ")),
            new Words(Pattern.compile("\\bPET\\b|PLASTIK|\\bBUT(?:ELKA)?\\.?\\s*PL"), Pattern.compile("PET|PLAST")),
            new Words(Pattern.compile("SZKL|\\bBUT\\.?\\s*SZ|\\bBZW\\b|ZWROTN"), Pattern.compile("SZKL|BUTELKA")));
    /** Towar na gramy albo kilogramy (wędlina „PLASTRY 250G”, groszek w puszce): kaucję mają tylko napoje. */
    private static final Pattern WEIGHT = Pattern.compile("\\d\\s*(?:G|GR|KG)\\b");
    public static final BigDecimal TOLERANCE = new BigDecimal("0.02");

    private DepositCheck() {
    }

    /** Kod rodzaju kaucji z nazwy artykułu; {@code null}, gdy nazwa nie wskazuje opakowania albo podaje wagę. */
    public static Short guess(String text, List<Kind> kinds) {
        String name = Measure.plain(text == null ? "" : text);
        if (WEIGHT.matcher(name).find()) {
            return null;
        }
        for (Words words : KIND_WORDS) {
            if (!words.item().matcher(name).find()) {
                continue;
            }
            for (Kind kind : kinds) {
                if (kind.value() != null && kind.value().signum() > 0
                        && words.kind().matcher(Measure.plain(kind.name())).find()) {
                    return kind.code();
                }
            }
        }
        return null;
    }

    public static Result check(List<Item> items, List<Kind> kinds, BigDecimal invoiceDeposit) {
        BigDecimal invoice = invoiceDeposit == null ? BigDecimal.ZERO : invoiceDeposit;
        Map<Short, BigDecimal> values = new HashMap<>();
        kinds.forEach(kind -> values.put(kind.code(), kind.value()));
        List<String> problems = new ArrayList<>();

        BigDecimal base = BigDecimal.ZERO;
        Map<Integer, Short> fresh = new LinkedHashMap<>();
        List<Item> unresolved = new ArrayList<>();
        Map<Integer, Short> missing = new LinkedHashMap<>();
        Map<Integer, Item> byNo = new HashMap<>();
        for (Item item : items) {
            byNo.put(item.no(), item);
            if (item.pieces() == null) {
                continue;
            }
            if (item.known() && item.catalogCode() != null && item.catalogCode() != 0) {
                BigDecimal value = values.get(item.catalogCode());
                if (value == null) {
                    problems.add("kod kaucji " + item.catalogCode() + " z kartoteki (poz. " + item.no()
                            + ") nie ma kwoty na liście opakowań zwrotnych");
                } else {
                    base = base.add(item.pieces().multiply(value));
                }
                continue;
            }
            Short guessed = guess(item.text(), kinds);
            if (!item.known() && (item.hinted() || guessed != null)) {
                if (guessed != null) {
                    fresh.put(item.no(), guessed);
                } else {
                    unresolved.add(item);
                }
            } else if (item.known() && guessed != null) {
                missing.put(item.no(), guessed);
            }
        }
        boolean anything = invoice.signum() != 0 || base.signum() != 0 || !fresh.isEmpty() || !unresolved.isEmpty();
        if (!anything) {
            return new Result(invoice, BigDecimal.ZERO, Map.of(), null);
        }
        if (kinds.isEmpty()) {
            return new Result(invoice, base, Map.of(), "Kaucja: wgraj listę opakowań zwrotnych w Imporcie danych");
        }
        if (!problems.isEmpty()) {
            return new Result(invoice, base, Map.of(), "Kaucja: " + String.join("; ", problems));
        }

        // Jeden nowy artykuł z kaucją bez rodzaju z nazwy: rodzaj z kwoty, gdy pasuje dokładnie jeden.
        BigDecimal withFresh = base.add(sum(fresh, byNo, values));
        if (unresolved.size() == 1) {
            Item item = unresolved.getFirst();
            List<Kind> matching = kinds.stream().filter(kind -> kind.value() != null && kind.value().signum() > 0)
                    .filter(kind -> near(withFresh.add(item.pieces().multiply(kind.value())), invoice)).toList();
            if (matching.size() == 1) {
                fresh.put(item.no(), matching.getFirst().code());
                unresolved.clear();
            }
        }
        if (!unresolved.isEmpty()) {
            return new Result(invoice, withFresh, Map.of(), "Kaucja: nie wiadomo, jakie opakowanie mają nowe artykuły "
                    + unresolved.stream().map(item -> String.valueOf(item.no())).toList() + ": wybierz kod kaucji");
        }

        BigDecimal expected = base.add(sum(fresh, byNo, values));
        if (near(expected, invoice)) {
            return new Result(invoice, expected, fresh, null);
        }
        if (!missing.isEmpty()) {
            Map<Integer, Short> all = new LinkedHashMap<>(fresh);
            all.putAll(missing);
            BigDecimal withMissing = expected.add(sum(missing, byNo, values));
            if (near(withMissing, invoice)) {
                return new Result(invoice, withMissing, all, null);
            }
        }
        return new Result(invoice, expected, fresh, "Kaucja z faktury " + money(invoice)
                + " zł nie zgadza się z kaucją z kart artykułów i nowych artykułów " + money(expected)
                + " zł: sprawdź kody kaucji");
    }

    private static BigDecimal sum(Map<Integer, Short> codes, Map<Integer, Item> items, Map<Short, BigDecimal> values) {
        BigDecimal total = BigDecimal.ZERO;
        for (Map.Entry<Integer, Short> entry : codes.entrySet()) {
            BigDecimal value = values.get(entry.getValue());
            BigDecimal pieces = items.get(entry.getKey()).pieces();
            if (value != null && pieces != null) {
                total = total.add(pieces.multiply(value));
            }
        }
        return total;
    }

    private static boolean near(BigDecimal a, BigDecimal b) {
        return a.subtract(b).abs().compareTo(TOLERANCE) <= 0;
    }

    private static String money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ',');
    }
}
