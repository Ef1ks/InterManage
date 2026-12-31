package com.intermanage.backend.stocktake.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.intermanage.backend.stocktake.component.AnomalyAnalyzer.Analysis;
import com.intermanage.backend.stocktake.component.AnomalyAnalyzer.BrandGroup;
import com.intermanage.backend.stocktake.component.AnomalyAnalyzer.Unit;
import com.intermanage.backend.stocktake.component.AnomalyModel.Finding;
import com.intermanage.backend.stocktake.dto.AnomalyFacts;
import com.intermanage.backend.stocktake.dto.AnomalyFacts.Article;
import com.intermanage.backend.stocktake.dto.AnomalyReport;
import com.intermanage.backend.stocktake.dto.AnomalyReport.Brand;
import com.intermanage.backend.stocktake.dto.AnomalyReport.Entry;
import com.intermanage.backend.stocktake.dto.AnomalyReport.Line;
import com.intermanage.backend.stocktake.dto.AnomalyReport.Never;
import com.intermanage.backend.stocktake.dto.AnomalyType;

/**
 * Składa raport z policzonych faktów i odpowiedzi modelu. Modelowi nie wierzymy na słowo: marki spoza listy, artykuły
 * innej marki albo z drugim znakiem i powtórzenia odpadają, a pominięte marki, duże różnice i wskazania programu
 * dopisuje program.
 */
public final class AnomalyReportBuilder {

    private static final int BRAND_LINES = 6;
    private static final int ENTRY_LINES = 8;
    private static final int TEXT_LENGTH = 400;
    private static final int SUMMARY_LENGTH = 1200;
    private static final int KEY_LENGTH = 200;
    private static final double SMALLEST = .5;
    private static final String NO_DESCRIPTION = "Różnice idą w jedną stronę, dane nie pokazują przyczyny.";

    /** Czynności, których przy zatrzymanych stanach nie da się wykonać. */
    private static final Pattern IMPOSSIBLE = Pattern.compile("\\b(cofn|wycof|przeksięg|przenieś stan|wpisz |wpisać|"
            + "wprowadź|uzupełni|rozbij|rozbić|wyrówn|popraw(?!n)|skoryguj|połącz|zaksięg|dopisz|usuń)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern NUMBER = Pattern.compile("\\s*\\(?\\b[JD]\\d+\\b\\)?");

    private AnomalyReportBuilder() {
    }

    public static AnomalyReport build(AnomalyFacts facts, Analysis analysis, AnomalyModel.Answer answer) {
        Map<String, Unit> numbered = analysis.numbered();
        Set<Unit> described = new HashSet<>();
        List<Brand> brands = analysis.brands().stream()
                .map(group -> brand(group, answer.brands(), numbered, described)).toList();
        List<Entry> articles = articles(answer.articles(), numbered, described);
        List<Entry> undescribed = numbered.values().stream()
                .filter(unit -> !described.contains(unit) && !unit.neverReceived
                        && (Math.abs(unit.value) >= AnomalyAnalyzer.BIG_VALUE || analysis.hinted().containsKey(unit)))
                .sorted(Comparator.comparingDouble(unit -> -Math.abs(unit.value)))
                .map(unit -> entry(List.of(unit), AnomalyType.UNEXPLAINED,
                        notes(unit, analysis.hinted().get(unit)),
                        AnomalyType.UNEXPLAINED.check())).toList();
        Set<Unit> inEntries = articleUnits(answer.articles(), numbered);
        List<Entry> lookAlikes = analysis.lookAlikes().stream()
                .filter(pair -> !inEntries.contains(pair.shortage()) || !inEntries.contains(pair.surplus()))
                .map(pair -> entry(List.of(pair.shortage(), pair.surplus()), AnomalyType.CODE_SWAP,
                        "Prawie ta sama nazwa i podobna ilość na dwóch kodach.", AnomalyType.CODE_SWAP.check()))
                .toList();
        return new AnomalyReport(summary(answer.summary()), facts.articles().size(),
                money(facts.articles().stream().mapToDouble(Article::value).sum()),
                brands.stream().filter(brand -> brand.value().signum() < 0).toList(),
                brands.stream().filter(brand -> brand.value().signum() > 0).toList(), articles, undescribed,
                lookAlikes, never(facts, analysis.units()));
    }

    private static Brand brand(BrandGroup group, List<Finding> findings, Map<String, Unit> numbered,
            Set<Unit> described) {
        Finding finding = findings.stream().filter(one -> one.shortage() == group.shortage()
                && one.brand().toUpperCase(Locale.ROOT).equals(group.brand())).findFirst().orElse(null);
        List<Unit> units = finding == null ? List.of() : finding.articles().stream().map(numbered::get)
                .filter(group.units()::contains).distinct().toList();
        if (units.isEmpty()) {
            units = group.units();
        }
        described.addAll(units);
        AnomalyType type = finding == null ? AnomalyType.UNEXPLAINED : AnomalyType.of(finding.type());
        return new Brand("B:" + (group.shortage() ? "-" : "+") + ":" + group.brand(), group.brand(),
                money(group.value()), group.units().size(), group.total(), type,
                finding == null ? NO_DESCRIPTION : description(finding.what(), NO_DESCRIPTION),
                finding == null ? type.check() : check(finding.check(), type),
                lines(units, group.shortage() ? -1 : 1, BRAND_LINES));
    }

    private static List<Entry> articles(List<Finding> findings, Map<String, Unit> numbered, Set<Unit> described) {
        List<Entry> entries = new ArrayList<>();
        Set<Unit> used = new HashSet<>();
        for (Finding finding : findings) {
            List<Unit> units = finding.articles().stream().map(numbered::get)
                    .filter(unit -> unit != null && used.add(unit)).toList();
            if (units.isEmpty()) {
                continue;
            }
            described.addAll(units);
            AnomalyType type = AnomalyType.of(finding.type());
            entries.add(entry(units, type, description(finding.what(), type.label() + "."),
                    check(finding.check(), type)));
        }
        entries.sort(Comparator.comparing(Entry::type));
        return entries;
    }

    private static Set<Unit> articleUnits(List<Finding> findings, Map<String, Unit> numbered) {
        return findings.stream().flatMap(finding -> finding.articles().stream()).map(numbered::get)
                .filter(java.util.Objects::nonNull).collect(Collectors.toSet());
    }

    private static Entry entry(List<Unit> units, AnomalyType type, String what, String check) {
        String key = "A:" + units.stream()
                .map(unit -> unit.articles().stream().map(Article::itm8).min(Comparator.naturalOrder()).orElse(""))
                .sorted().collect(Collectors.joining("+"));
        return new Entry(key.length() > KEY_LENGTH ? key.substring(0, KEY_LENGTH) : key, type, what, check,
                lines(units, 0, ENTRY_LINES));
    }

    /** Pojedyncze artykuły, także każdy smak osobno, od największej kwoty. {@code sign} 0: obie strony. */
    private static List<Line> lines(Collection<Unit> units, int sign, int limit) {
        return units.stream().flatMap(unit -> unit.articles().stream())
                .filter(article -> Math.abs(article.difference()) >= SMALLEST
                        && (sign == 0 || article.value() * sign > 0))
                .sorted(Comparator.comparingDouble((Article article) -> -Math.abs(article.value()))
                        .thenComparing(Article::itm8))
                .limit(limit).map(AnomalyReportBuilder::line).toList();
    }

    private static Line line(Article article) {
        return new Line(article.itm8(), article.ean(), article.name(), quantity(article.difference()),
                money(article.value()), article.scanned());
    }

    private static List<Never> never(AnomalyFacts facts, List<Unit> units) {
        return units.stream()
                .filter(unit -> unit.neverReceived && unit.value >= AnomalyAnalyzer.NEVER_RECEIVED_VALUE)
                .sorted(Comparator.comparingDouble(unit -> -unit.value))
                .flatMap(unit -> unit.articles().stream())
                .filter(article -> Math.abs(article.difference()) >= SMALLEST)
                .map(article -> new Never("N:" + article.itm8(), line(article),
                        quantity(facts.sales().containsKey(article.itm8())
                                ? facts.sales().get(article.itm8()).sold() : 0))).toList();
    }

    private static String check(String text, AnomalyType type) {
        return text.isBlank() || IMPOSSIBLE.matcher(text).find() ? type.check() : clean(text, TEXT_LENGTH);
    }

    private static String description(String text, String otherwise) {
        return text.isBlank() ? otherwise : clean(text, TEXT_LENGTH);
    }

    /** Zdania z poradą nie do wykonania wypadają, reszta zostaje. */
    private static String summary(String text) {
        return clean(Arrays.stream(text.split("(?<=[.!?])\\s+(?=[A-ZĄĆĘŁŃÓŚŹŻ])"))
                .filter(sentence -> !IMPOSSIBLE.matcher(sentence).find()).collect(Collectors.joining(" ")),
                SUMMARY_LENGTH);
    }

    private static String clean(String text, int length) {
        String plain = NUMBER.matcher(text).replaceAll("").strip();
        return plain.length() <= length ? plain : plain.substring(0, length - 1).strip() + "…";
    }

    private static String notes(Unit unit, String hint) {
        List<String> all = new ArrayList<>(unit.notes);
        if (hint != null) {
            all.addFirst(hint);
        }
        String text = String.join("; ", all);
        return text.isEmpty() ? "Dane nie pokazują przyczyny."
                : text.substring(0, 1).toUpperCase(Locale.ROOT) + text.substring(1);
    }

    private static BigDecimal money(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal quantity(double value) {
        BigDecimal plain = BigDecimal.valueOf(value).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros();
        return plain.scale() < 0 ? plain.setScale(0) : plain;
    }
}
