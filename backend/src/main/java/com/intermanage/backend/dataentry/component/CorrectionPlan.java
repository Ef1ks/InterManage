package com.intermanage.backend.dataentry.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

import com.intermanage.backend.dataentry.dto.CorrectionDeliveryLine;
import com.intermanage.backend.dataentry.dto.DataEntryLine;
import com.intermanage.backend.ksef.component.KsefInvoiceReader;

/**
 * Plan makra korekty po stronie serwera, dla automatu korekt: ta sama logika co {@code planCorrectionMacro}
 * w {@code correction-macro.ts} (zmiana zasad = zmiana w obu miejscach). Z pozycji korekty i linii bonów (pierwszy bon
 * główny) wylicza, co makro wpisze, czego nie wpisze i dlaczego, oraz ile pozycji niczego nie zmienia.
 */
public final class CorrectionPlan {

    private static final BigDecimal TOLERANCE = new BigDecimal("0.0005");
    private static final BigDecimal ZERO_VALUE = new BigDecimal("0.005");
    private static final BigDecimal DEPOSIT_PRICE = new BigDecimal("0.5");
    private static final Pattern DIGITS = Pattern.compile("\\d+");
    private static final Pattern DELIVERY = Pattern.compile("\\bDOSTAW[AYE]?\\b|\\bTRANSPORT\\b");
    private static final Pattern MARKS = Pattern.compile("\\p{M}");

    /** Pozycja korekty jak wiersz tabeli ({@code rowFromLine}): kod w kolumnie EAN, artykuł z kartoteki i stan przed. */
    public record Row(String ean, boolean eanFallback, String itm8, String name, BigDecimal quantity,
            BigDecimal unitNet, BigDecimal beforeQuantity, BigDecimal beforeUnitNet) {

        boolean hasBefore() {
            return beforeQuantity != null;
        }
    }

    /** Bon korekty; {@code lines} = {@code null}, gdy bonu nie ma w raportach. */
    public record Bon(String number, List<CorrectionDeliveryLine> lines) {
    }

    /** Pozycja do wpisania, pola jak {@code CorrectionMacroItem}. */
    public record Item(String bonNumber, String ean, String itm8, String name, BigDecimal bonQuantity,
            BigDecimal bonPrice, BigDecimal quantity, BigDecimal price, boolean bonDiffers, boolean added) {

        /** Kod do pola artykułu: ITM8, a bez niego EAN. */
        public String code() {
            return itm8 != null ? itm8 : ean;
        }

        public CorrectionMacro.Item macroItem() {
            return new CorrectionMacro.Item(bonNumber, code(), quantity, price,
                    !added && (bonPrice == null || bonPrice.signum() != 0));
        }
    }

    public record Problem(Row row, String reason) {
    }

    public record Result(List<Item> items, List<Problem> problems, int unchanged) {
    }

    /** Pozycje protokołu typu 10 i te, których zwrotem wpisać się nie da. */
    public record Returns(List<Item> items, List<Item> skipped) {
    }

    private CorrectionPlan() {
    }

    /**
     * Plan dla protokołu typu 10 (bon starszy niż półtora roku, jak {@code toReturnItems} we froncie): ilość to to, co
     * wraca do dostawcy (stan bonu minus stan po korekcie), cena z bonu. Wpisujemy tylko zwroty ilości: korekta ceny,
     * dosłanie towaru i artykuł bez stanu z bonu zostają dla człowieka.
     */
    public static Returns returns(List<Item> items) {
        List<Item> returned = new ArrayList<>();
        List<Item> skipped = new ArrayList<>();
        for (Item item : items) {
            BigDecimal quantity = item.bonQuantity() == null ? null
                    : round(item.bonQuantity().subtract(item.quantity()), 3);
            if (quantity == null || quantity.compareTo(TOLERANCE) <= 0) {
                skipped.add(item);
                continue;
            }
            BigDecimal price = item.bonPrice() != null ? round(item.bonPrice(), 4) : item.price();
            returned.add(new Item(item.bonNumber(), item.ean(), item.itm8(), item.name(), item.bonQuantity(),
                    item.bonPrice(), quantity, price, item.bonDiffers(), item.added()));
        }
        return new Returns(returned, skipped);
    }

    /**
     * Wiersz tabeli z pozycji faktury jak {@code rowFromLine}: EAN priorytetowy z kartoteki zamiast multikodu, bez EAN-u
     * inny kod z faktury; {@code null} dla kaucji i dostawy ({@code serviceKind}) i pustych pozycji.
     */
    public static Row row(DataEntryLine line) {
        var product = line.product();
        boolean digitFallback = line.ean() == null && line.fallbackCode() != null
                && line.fallbackCode().matches("\\d{8,14}");
        String priorityEan = line.ean() != null && product != null && product.itm8() != null
                && product.catalogEan() != null ? product.catalogEan() : null;
        String ean = priorityEan != null ? priorityEan
                : line.ean() != null ? line.ean() : line.fallbackCode() != null ? line.fallbackCode() : "";
        String name = product != null && product.name() != null ? product.name()
                : line.invoiceName() != null ? line.invoiceName() : "";
        if (ean.isEmpty() && name.isEmpty()) {
            return null;
        }
        if (product == null && service(line)) {
            return null;
        }
        return new Row(ean, line.ean() == null && !digitFallback, product != null ? product.itm8() : null, name,
                line.quantity(), line.unitNet(), line.beforeQuantity(), line.beforeUnitNet());
    }

    /** Kaucja (50 gr za sztukę netto albo brutto) albo dostawa i transport: makro ich nie wpisuje. */
    private static boolean service(DataEntryLine line) {
        String name = plain(line.invoiceName() != null ? line.invoiceName() : "");
        if (KsefInvoiceReader.depositName(name) && line.unitNet() != null) {
            BigDecimal gross = line.vatPercent() == null ? null
                    : line.unitNet().multiply(BigDecimal.ONE.add(line.vatPercent().movePointLeft(2)));
            if (near(line.unitNet(), DEPOSIT_PRICE) || gross != null && near(gross, DEPOSIT_PRICE)) {
                return true;
            }
        }
        return DELIVERY.matcher(name).find();
    }

    private static String plain(String text) {
        String upper = text.toUpperCase(Locale.ROOT).replace('Ł', 'L');
        return MARKS.matcher(Normalizer.normalize(upper, Normalizer.Form.NFD)).replaceAll("");
    }

    private static boolean near(BigDecimal value, BigDecimal target) {
        return value.subtract(target).abs().compareTo(ZERO_VALUE) < 0;
    }

    public static Result plan(List<Row> rows, boolean hasBeforeRows, List<Bon> bons) {
        List<Bon> merged = bons.stream()
                .map(bon -> new Bon(bon.number(), bon.lines() == null ? null : mergeBonLines(bon.lines()))).toList();
        Bon main = merged.isEmpty() ? null : merged.getFirst();
        boolean bonKnown = merged.stream().anyMatch(bon -> bon.lines() != null);
        List<Item> items = new ArrayList<>();
        List<Problem> problems = new ArrayList<>();
        int unchanged = 0;
        record Group(CorrectionDeliveryLine line, String bonNumber, List<Row> rows) {
        }
        Map<String, Group> groups = new LinkedHashMap<>();

        for (Row row : rows) {
            boolean changes = hasBeforeRows ? changedState(row) : difference(row) != null;
            if (!hasBeforeRows && !changes) {
                unchanged++;
                continue;
            }
            CorrectionDeliveryLine line = null;
            String bonNumber = main != null ? main.number() : "";
            for (Bon bon : merged) {
                CorrectionDeliveryLine found = bon.lines() != null ? bonLineOf(bon.lines(), row) : null;
                if (found != null) {
                    line = found;
                    bonNumber = bon.number();
                    break;
                }
            }
            boolean numeric = DIGITS.matcher(row.ean()).matches();
            boolean added = row.hasBefore() && row.beforeQuantity().signum() == 0 && numeric && !row.eanFallback();
            if (line == null && !added && (bonKnown || !numeric || row.eanFallback())) {
                if (changes) {
                    problems.add(new Problem(row, bonKnown ? "Tego artykułu nie ma na bonie" : "Pozycja nie ma EAN-u"));
                } else {
                    unchanged++;
                }
                continue;
            }
            if (line == null && !hasBeforeRows) {
                problems.add(new Problem(row, "Korekta podaje różnicę, a bonu nie ma w raportach"));
                continue;
            }
            String id = bonNumber + ":" + (line != null ? "bon:" + lineKey(line) : "ean:" + key(row.ean()));
            CorrectionDeliveryLine groupLine = line;
            String groupBon = bonNumber;
            groups.computeIfAbsent(id, ignored -> new Group(groupLine, groupBon, new ArrayList<>())).rows().add(row);
        }

        for (Group group : groups.values()) {
            Row first = group.rows().getFirst();
            CorrectionDeliveryLine line = group.line();
            BigDecimal bonQuantity = line != null ? line.quantity() : null;
            BigDecimal bonPrice = line != null ? line.purchasePrice() : null;
            String itm8 = line != null && itm8Code(line.itm8()) != null ? itm8Code(line.itm8()) : itm8Code(first.itm8());
            if (hasBeforeRows) {
                if (group.rows().stream().noneMatch(CorrectionPlan::changedState)) {
                    unchanged += group.rows().size();
                    continue;
                }
                if (group.rows().stream().anyMatch(row -> row.quantity() == null || row.unitNet() == null)) {
                    problems.add(new Problem(first, "Uzupełnij ilość i cenę w tabeli"));
                    continue;
                }
                BigDecimal quantity = round(sum(group.rows(), Row::quantity), 3);
                if (quantity.signum() < 0) {
                    problems.add(new Problem(first, "Ilość po korekcie jest na minusie"));
                    continue;
                }
                BigDecimal value = sum(group.rows(), row -> row.quantity().multiply(row.unitNet()));
                BigDecimal before = sum(group.rows(), row -> row.beforeQuantity() != null ? row.beforeQuantity()
                        : row.quantity());
                BigDecimal price = quantity.signum() == 0 ? group.rows().getLast().unitNet()
                        : value.divide(quantity, 8, RoundingMode.HALF_UP);
                items.add(new Item(group.bonNumber(), first.ean(), itm8, first.name(), bonQuantity, bonPrice, quantity,
                        round(price, 4), bonQuantity != null && !same(before, bonQuantity),
                        bonKnown && line == null));
                continue;
            }

            // Tu zawsze jest linia bonu: bez niej pozycja trafiła do problemów.
            BigDecimal quantityChange = BigDecimal.ZERO;
            BigDecimal priceChange = BigDecimal.ZERO;
            for (Row row : group.rows()) {
                BigDecimal[] change = difference(row);
                if (change != null) {
                    quantityChange = quantityChange.add(change[0]);
                    priceChange = priceChange.add(change[1]);
                }
            }
            BigDecimal quantity = round(orZero(bonQuantity).add(quantityChange), 3);
            BigDecimal basePrice = bonPrice != null ? bonPrice : orZero(first.unitNet()).abs();
            BigDecimal price = round(basePrice.add(priceChange), 4);
            if (quantity.signum() < 0) {
                problems.add(new Problem(first, "Korekta zabiera więcej, niż jest na bonie"));
            } else if (price.signum() < 0) {
                problems.add(new Problem(first, "Cena po korekcie jest na minusie"));
            } else {
                items.add(new Item(group.bonNumber(), first.ean(), itm8, first.name(), bonQuantity, bonPrice, quantity,
                        price, false, false));
            }
        }
        return new Result(List.copyOf(items), List.copyOf(problems), unchanged);
    }

    /** Linie bonu z jednym ITM8 razem (artykuł bywa na bonie kilka razy); cena = wartość / ilość. */
    static List<CorrectionDeliveryLine> mergeBonLines(List<CorrectionDeliveryLine> lines) {
        Map<String, CorrectionDeliveryLine> merged = new LinkedHashMap<>();
        for (CorrectionDeliveryLine line : lines) {
            String id = lineKey(line);
            CorrectionDeliveryLine known = merged.get(id);
            if (known == null) {
                merged.put(id, line);
                continue;
            }
            BigDecimal quantity = orZero(known.quantity()).add(orZero(line.quantity()));
            BigDecimal value = orZero(known.quantity()).multiply(orZero(known.purchasePrice()))
                    .add(orZero(line.quantity()).multiply(orZero(line.purchasePrice())));
            BigDecimal price = quantity.signum() == 0
                    ? (line.purchasePrice() != null ? line.purchasePrice() : known.purchasePrice())
                    : value.divide(quantity, 8, RoundingMode.HALF_UP);
            merged.put(id, new CorrectionDeliveryLine(known.itm8(), known.ean(), known.name(), known.brand(),
                    quantity, price, known.articleItm8(), known.articleEan()));
        }
        return List.copyOf(merged.values());
    }

    private static String lineKey(CorrectionDeliveryLine line) {
        String itm8 = key(line.itm8());
        return itm8.isEmpty() ? key(line.ean()) : itm8;
    }

    /** Linia bonu pozycji: po ITM8 albo EAN-ie linii lub jej artykułu z kartoteki. */
    static CorrectionDeliveryLine bonLineOf(List<CorrectionDeliveryLine> lines, Row row) {
        String itm8 = key(row.itm8());
        String ean = row.eanFallback() ? "" : key(row.ean());
        for (CorrectionDeliveryLine line : lines) {
            if (!itm8.isEmpty() && (key(line.itm8()).equals(itm8) || key(line.articleItm8()).equals(itm8))
                    || !ean.isEmpty() && (key(line.ean()).equals(ean) || key(line.articleEan()).equals(ean))) {
                return line;
            }
        }
        return null;
    }

    /**
     * Co pozycja bez wierszy „przed korektą” zmienia na bonie: [ilość, cena]. Ilość na plusie z ceną na minusie to
     * obniżka ceny, pozycja z wartością 0 jest bez zmian ({@code null}).
     */
    private static BigDecimal[] difference(Row row) {
        BigDecimal quantity = orZero(row.quantity());
        BigDecimal price = orZero(row.unitNet());
        if (quantity.signum() == 0 || quantity.signum() > 0 && quantity.multiply(price).abs().compareTo(ZERO_VALUE) < 0) {
            return null;
        }
        return quantity.signum() > 0 && price.signum() < 0 ? new BigDecimal[] {BigDecimal.ZERO, price}
                : new BigDecimal[] {quantity, BigDecimal.ZERO};
    }

    private static boolean changedState(Row row) {
        if (!row.hasBefore()) {
            return false;
        }
        return !same(orZero(row.beforeQuantity()), orZero(row.quantity()))
                || !same(orZero(row.beforeUnitNet()), orZero(row.unitNet()));
    }

    private static boolean same(BigDecimal a, BigDecimal b) {
        return a.subtract(b).abs().compareTo(TOLERANCE) < 0;
    }

    private static String key(String code) {
        return code == null ? "" : code.replaceFirst("^0+", "");
    }

    /** ITM8 do pola kodu artykułu: 13 cyfr z zerami, jak w Mercalys. */
    static String itm8Code(String code) {
        String digits = code == null ? "" : code.replaceAll("\\D", "");
        if (digits.isEmpty() || digits.matches("0+") || digits.length() > 13) {
            return null;
        }
        return "0".repeat(13 - digits.length()) + digits;
    }

    private static BigDecimal round(BigDecimal value, int digits) {
        return value.setScale(digits, RoundingMode.HALF_UP);
    }

    private static BigDecimal orZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static <T> BigDecimal sum(List<T> items, Function<T, BigDecimal> value) {
        return items.stream().map(value).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
