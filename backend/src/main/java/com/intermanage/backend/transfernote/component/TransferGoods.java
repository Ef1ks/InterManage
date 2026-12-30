package com.intermanage.backend.transfernote.component;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.intermanage.backend.common.component.PairEan;
import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.document.entity.DocumentLine;

/**
 * Towar MM do porównania dwóch sklepów. ITM8 jest w każdym inne, a kody od 2 znaczą co innego, więc towar rozpoznaje
 * oficjalny EAN, a bez niego te same słowa w nazwie.
 */
public final class TransferGoods {

    private TransferGoods() {
    }

    public static String key(String ean, String name) {
        if (PairEan.of(ean) != null) {
            return TransferArticles.key(ean);
        }
        String words = NameSimilarity.words(name).stream().sorted().collect(Collectors.joining(" "));
        return words.isEmpty() ? "kod:" + TransferArticles.key(ean) : "nazwa:" + words;
    }

    /** {@code negated}: przyjęcie, które w raporcie ma ilości na minusie. */
    public static Map<String, BigDecimal> of(Document document, boolean negated) {
        Map<String, BigDecimal> result = new HashMap<>();
        for (DocumentLine line : document.getLines()) {
            if (line.getQuantity() != null) {
                result.merge(key(line.getEan(), line.getName()), negated ? line.getQuantity().negate()
                        : line.getQuantity(), BigDecimal::add);
            }
        }
        return plain(result);
    }

    /** {@code quantity}: wydane albo przyjęte. */
    public static Map<String, BigDecimal> of(Collection<TransferLedger.Item> items,
            Function<TransferLedger.Item, BigDecimal> quantity) {
        Map<String, BigDecimal> result = new HashMap<>();
        items.forEach(item -> result.merge(key(item.ean(), item.name()), quantity.apply(item), BigDecimal::add));
        return plain(result);
    }

    private static Map<String, BigDecimal> plain(Map<String, BigDecimal> values) {
        values.values().removeIf(value -> value.signum() == 0);
        values.replaceAll((key, value) -> value.stripTrailingZeros());
        return values;
    }
}
