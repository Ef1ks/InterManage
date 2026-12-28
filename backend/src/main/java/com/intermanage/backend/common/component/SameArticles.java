package com.intermanage.backend.common.component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BinaryOperator;
import java.util.function.Function;

/**
 * Ten sam artykuł w kilku pozycjach protokołu albo przeniesienia stanów to zawsze jedna pozycja: EAN bez zer wiodących,
 * na miejscu pierwszej z nich. To samo robi przeglądarka ({@code mergedArticleLines}), tu także dla innych zleceń.
 */
public final class SameArticles {

    private SameArticles() {
    }

    public static <T> List<T> merge(List<T> lines, Function<T, String> ean, BinaryOperator<T> sum) {
        Map<String, T> merged = new LinkedHashMap<>();
        for (T line : lines) {
            merged.merge(ean.apply(line).strip().replaceFirst("^0+", ""), line, sum);
        }
        return new ArrayList<>(merged.values());
    }
}
