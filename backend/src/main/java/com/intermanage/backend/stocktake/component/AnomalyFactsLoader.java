package com.intermanage.backend.stocktake.component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.intermanage.backend.stocktake.dto.AnomalyFacts;
import com.intermanage.backend.stocktake.dto.AnomalyFacts.Article;
import com.intermanage.backend.stocktake.dto.AnomalyFacts.Movement;
import com.intermanage.backend.stocktake.dto.AnomalyFacts.Sale;
import com.intermanage.backend.stocktake.dto.AnomalyFacts.TransferLine;
import com.intermanage.backend.stocktake.repository.StocktakeAnomalyRepository;
import com.intermanage.backend.stocktake.repository.StocktakeAnomalyRepository.ArticleInfo;
import com.intermanage.backend.stocktake.repository.StocktakeAnomalyRepository.MovementLine;

/** Dokumenty i sprzedaż artykułów z różnicami, do {@link AnomalyAnalyzer}. */
@Component
public class AnomalyFactsLoader {

    private static final int SHORTEST_EAN = 8;
    /** Typy, które przy zerowej wartości i dodatniej ilości zdejmują towar ze stanu. */
    private static final Set<String> OUTGOING = Set.of("PL", "RWPO", "RWREP", "RWDA", "ZW", "WZ");

    private final StocktakeAnomalyRepository repository;

    public AnomalyFactsLoader(StocktakeAnomalyRepository repository) {
        this.repository = repository;
    }

    public AnomalyFacts load(UUID storeId, String title, LocalDate day, LocalDate previous, List<Article> articles) {
        String[] itm8s = articles.stream().map(Article::itm8).toArray(String[]::new);
        Map<String, ArticleInfo> infos = repository.findArticleInfo(storeId, itm8s, day).stream()
                .collect(Collectors.toMap(ArticleInfo::getItm8, Function.identity(), (first, second) -> first));
        List<Article> complete = articles.stream().map(article -> complete(article, infos.get(article.itm8()))).toList();

        Map<String, String> byEan = articlesByEan(storeId, articles, itm8s);
        String[] eans = byEan.keySet().toArray(String[]::new);
        LocalDate until = day.plusDays(AnomalyAnalyzer.DAYS_AFTER);
        Set<String> known = Set.of(itm8s);
        List<Movement> movements = repository.findMovements(storeId, itm8s, eans, previous, until).stream()
                .map(line -> movement(known.contains(line.getItm8()) ? line.getItm8() : byEan.get(line.getEan()), line))
                .toList();
        Set<String> received = repository.findEverReceived(storeId, itm8s, eans, day).stream()
                .map(code -> known.contains(code) ? code : byEan.getOrDefault(code, code)).collect(Collectors.toSet());
        Map<String, Sale> sales = new HashMap<>();
        repository.findSold(storeId, itm8s, previous, day, until).forEach(sold -> sales.put(sold.getItm8(),
                new Sale(sold.getSold().doubleValue(), sold.getAfter().doubleValue(), sold.getLast())));
        List<TransferLine> transfers = repository.findTransfers(storeId, previous, day).stream()
                .map(line -> new TransferLine(line.getNumber(), line.getDay(), line.getItm8(), line.getName(),
                        number(line.getQuantity()), number(line.getValue()))).toList();
        return new AnomalyFacts(title, day, previous, complete, movements, sales, transfers, received);
    }

    private static Article complete(Article article, ArticleInfo info) {
        if (info == null) {
            return article;
        }
        return new Article(article.itm8(), article.ean(), article.name(),
                info.getBrand() == null || info.getBrand().isBlank() ? article.brand() : info.getBrand(),
                info.getNomenclature() == null ? article.nomenclature() : info.getNomenclature(), article.counted(),
                article.stock(), article.difference(), article.value(), article.kind(), number(info.getCaseSize()),
                article.scanned());
    }

    /** EAN bez zer wiodących → artykuł. Kody wagowe i sklepowe (20-29, 00) wracają do obiegu, więc nie łączą towarów. */
    private Map<String, String> articlesByEan(UUID storeId, List<Article> articles, String[] itm8s) {
        Map<String, Set<String>> owners = new HashMap<>();
        articles.forEach(article -> addEan(owners, article.ean(), article.itm8()));
        repository.findSingleCodes(storeId, itm8s).forEach(code -> addEan(owners, code.getEan(), code.getItm8()));
        Map<String, String> single = new HashMap<>();
        owners.forEach((ean, itm8) -> {
            if (itm8.size() == 1) {
                single.put(ean, itm8.iterator().next());
            }
        });
        return single;
    }

    private static void addEan(Map<String, Set<String>> owners, String ean, String itm8) {
        if (ean == null) {
            return;
        }
        String code = ean.strip();
        if (code.length() >= SHORTEST_EAN && !code.startsWith("2") && !code.startsWith("00")) {
            owners.computeIfAbsent(code.replaceFirst("^0+", ""), key -> new HashSet<>()).add(itm8);
        }
    }

    /** Raport nie trzyma jednego znaku ilości: o kierunku mówi wartość zakupu, a bez niej typ dokumentu. */
    private static Movement movement(String itm8, MovementLine line) {
        double quantity = number(line.getQuantity());
        double value = number(line.getValue());
        double signed = value != 0 ? Math.abs(quantity) * Math.signum(value)
                : OUTGOING.contains(line.getType()) ? -Math.abs(quantity) : quantity;
        return new Movement(itm8, line.getType(), line.getDay(), line.getNumber(), line.getSupplierName(),
                line.getSupplierDocument(), signed, number(line.getPrice()));
    }

    private static double number(BigDecimal value) {
        return value == null ? 0 : value.doubleValue();
    }
}
