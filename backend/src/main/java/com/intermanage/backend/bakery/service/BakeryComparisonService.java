package com.intermanage.backend.bakery.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.bakery.dto.BakeryComparison;
import com.intermanage.backend.bakery.dto.BakeryInvoice;
import com.intermanage.backend.bakery.dto.BakeryReturnSettings;
import com.intermanage.backend.bakery.entity.BakeryCheck;
import com.intermanage.backend.bakery.entity.BakeryCheckDocument;
import com.intermanage.backend.bakery.entity.BakeryReturnSettlement;
import com.intermanage.backend.bakery.entity.BakeryWz;
import com.intermanage.backend.bakery.entity.BakeryWzLine;
import com.intermanage.backend.bakery.repository.BakeryCheckRepository;
import com.intermanage.backend.bakery.repository.BakeryWzRepository;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.dto.CatalogProduct;
import com.intermanage.backend.dataentry.dto.DataEntryLine;
import com.intermanage.backend.dataentry.service.DataEntryLinkService;
import com.intermanage.backend.dataentry.service.DataEntryService;
import com.intermanage.backend.document.entity.DocumentLine;
import com.intermanage.backend.document.service.DeliveryKsefCorrectionService;
import com.intermanage.backend.ksef.component.KsefInvoiceReader;

/**
 * Podsumowanie weryfikacji po artykule: zakup z WZ kontra bon (faktura wprowadzona do systemu sklepu) i zwrot dopisany
 * na WZ kontra korekta faktury od dostawcy. Korekt nic nie odlicza automatycznie, ani od faktury, ani od bonu (korekty
 * PK i WZ przypięte do przyjęcia tu się nie liczą): każda liczba jest w swojej kolumnie. Pozycje faktur
 * łączą się z artykułami tak samo jak we wprowadzaniu danych, razem z przypięciami kodów dostawcy, więc przypięcie
 * zrobione raz działa w obu miejscach. Bez wspólnej transakcji: faktura, której teraz nie da się pobrać z KSeF, trafia
 * do {@code unavailable} zamiast przerywać podsumowanie. Korekty mają ilości ze znakiem, a wiersz "przed korektą"
 * się odejmuje, więc suma pozycji to zawsze zmiana wprowadzona przez dokument.
 *
 * <p>Dostawca, który rozlicza zwroty na WZ albo na fakturze (ustawienie przy dostawcy), nie wystawia za nie korekty:
 * wtedy zwrot odlicza się od zakupu z WZ, a do tej faktury dochodzą zwroty, które poprzednia przeniosła na następną
 * (np. sobota u Sofiana). Poprzednia to weryfikacja tego dostawcy z najpóźniejszym WZ przed pierwszym WZ tej.
 */
@Service
public class BakeryComparisonService {

    private static final int PRICE_SCALE = 4;
    private static final int VALUE_SCALE = 2;
    /** Tyle dni przed pierwszym WZ szukamy WZ poprzedniej faktury, których zwrot przechodzi na tę. */
    private static final int CARRY_DAYS = 14;

    private final BakeryCheckRepository checks;
    private final BakeryWzRepository wzs;
    private final BakeryCheckService service;
    private final DataEntryService dataEntry;
    private final DeliveryKsefCorrectionService ksefCorrections;
    private final BakeryReturnRuleService returnRules;
    private final TransactionTemplate transaction;

    public BakeryComparisonService(BakeryCheckRepository checks, BakeryWzRepository wzs, BakeryCheckService service,
            DataEntryService dataEntry, DeliveryKsefCorrectionService ksefCorrections,
            BakeryReturnRuleService returnRules, PlatformTransactionManager transactionManager) {
        this.checks = checks;
        this.wzs = wzs;
        this.service = service;
        this.dataEntry = dataEntry;
        this.ksefCorrections = ksefCorrections;
        this.returnRules = returnRules;
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setReadOnly(true);
    }

    /** Sumy jednego artykułu ze wszystkich dokumentów. */
    private static final class Article {
        String itm8;
        String ean;
        String name;
        String linkCode;
        String invoiceUnit;
        BigDecimal wz = BigDecimal.ZERO;
        BigDecimal returned = BigDecimal.ZERO;
        /** Zwrot z WZ rozliczanych korektą: porównuje się go z korektą. */
        BigDecimal correctionReturn = BigDecimal.ZERO;
        /** Zwrot odliczony na tej fakturze (z poprzedniej też): odlicza się go od zakupu z WZ. */
        BigDecimal settledReturn = BigDecimal.ZERO;
        BigDecimal previousReturn = BigDecimal.ZERO;
        BigDecimal nextReturn = BigDecimal.ZERO;
        BigDecimal invoiceQuantity = BigDecimal.ZERO;
        BigDecimal correctionQuantity = BigDecimal.ZERO;
        BigDecimal invoiceValue = BigDecimal.ZERO;
        BigDecimal correctionValue = BigDecimal.ZERO;
        BigDecimal bonQuantity = BigDecimal.ZERO;
        BigDecimal bonValue = BigDecimal.ZERO;
        /** Cena z ostatniej pozycji faktury, gdy ilość na fakturze wyszła 0 i nie ma z czego jej policzyć. */
        BigDecimal lastPrice;

        void describe(String itm8, String ean, String name) {
            this.itm8 = this.itm8 != null ? this.itm8 : itm8;
            this.ean = this.ean != null ? this.ean : ean;
            this.name = this.name != null ? this.name : name;
        }

        BigDecimal wzPurchase() {
            return wz.subtract(settledReturn);
        }
    }

    /**
     * Jak rozliczano zwroty w tej weryfikacji: {@code settled} = któryś zwrot odlicza faktura (też przeniesiony
     * z poprzedniej), {@code correction} = któryś WZ czeka na korektę.
     */
    private record Returns(boolean settled, boolean correction) {
    }

    private record Snapshot(Map<String, Article> articles, List<BakeryInvoice> invoices, boolean hasBon, String sellerNip,
            String sellerName, long pendingCorrections, Returns returns) {
    }

    public BakeryComparison compare(UUID storeId, UUID id) {
        Snapshot snapshot = Objects.requireNonNull(transaction.execute(status -> snapshot(storeId, id)));
        Map<String, Article> articles = snapshot.articles();
        List<BakeryComparison.Unavailable> unavailable = new ArrayList<>();
        for (BakeryInvoice invoice : snapshot.invoices()) {
            try {
                dataEntry.invoiceLines(storeId, invoice.id()).forEach(line -> addInvoiceLine(articles, line, invoice));
            } catch (ApiException e) {
                unavailable.add(new BakeryComparison.Unavailable(invoice.invoiceNumber(), e.getMessage()));
            }
        }
        boolean hasInvoice = snapshot.invoices().size() > unavailable.size();
        Returns returns = snapshot.returns();
        List<BakeryComparison.Row> rows = articles.entrySet().stream()
                .map(entry -> row(entry.getKey(), entry.getValue(), hasInvoice, snapshot.hasBon(), returns))
                .sorted(Comparator.comparing((BakeryComparison.Row row) -> row.status() == BakeryComparison.Status.OK)
                        .thenComparing(row -> zero(row.differenceValue()).abs()
                                .add(zero(row.returnDifferenceValue()).abs()), Comparator.reverseOrder())
                        .thenComparing(BakeryComparison.Row::name, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        return new BakeryComparison(rows, totals(rows, articles), unavailable,
                snapshot.pendingCorrections(), snapshot.hasBon(), snapshot.sellerNip(), snapshot.sellerName(),
                returns.settled(), returns.correction());
    }

    private Snapshot snapshot(UUID storeId, UUID id) {
        BakeryCheck check = checks.findByIdAndStoreId(id, storeId).filter(found -> !found.isDeleted())
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono weryfikacji"));
        BakeryReturnSettings settings = returnRules.of(check.getSupplier().getId());
        Map<String, Article> articles = new LinkedHashMap<>();
        List<BakeryWz> own = wzs.findWithLines(List.of(id));
        boolean settled = false;
        boolean correction = false;
        for (BakeryWz wz : own) {
            BakeryReturnSettlement settlement = BakeryReturnRuleService.settlement(settings, wz);
            settled |= settlement != BakeryReturnSettlement.CORRECTION;
            correction |= settlement == BakeryReturnSettlement.CORRECTION;
            for (BakeryWzLine line : wz.getLines()) {
                if (line.getQuantity() != null || line.getReturnQuantity() != null) {
                    Article article = article(articles, line);
                    BigDecimal returned = zero(line.getReturnQuantity());
                    article.wz = article.wz.add(zero(line.getQuantity()));
                    article.returned = article.returned.add(returned);
                    switch (settlement) {
                        case CORRECTION -> article.correctionReturn = article.correctionReturn.add(returned);
                        case CURRENT -> article.settledReturn = article.settledReturn.add(returned);
                        case NEXT -> article.nextReturn = article.nextReturn.add(returned);
                    }
                }
            }
        }
        for (BakeryWz wz : carriedIn(storeId, check, own, settings)) {
            settled = true;
            for (BakeryWzLine line : wz.getLines()) {
                if (nonZero(line.getReturnQuantity())) {
                    Article article = article(articles, line);
                    article.previousReturn = article.previousReturn.add(line.getReturnQuantity());
                    article.settledReturn = article.settledReturn.add(line.getReturnQuantity());
                }
            }
        }
        List<BakeryCheckDocument> bons = checks.findDocuments(List.of(id));
        for (BakeryCheckDocument bon : bons) {
            for (DocumentLine line : service.enteredLines(storeId, bon.getDocument())) {
                Article article = article(articles, key(line.getItm8()));
                article.describe(line.getItm8(), line.getEan(), line.getName());
                article.bonQuantity = article.bonQuantity.add(zero(line.getQuantity()));
                article.bonValue = article.bonValue.add(zero(line.getPurchaseValue()));
            }
        }
        String sellerNip = DataEntryLinkService.digits(check.getSupplier().getNip());
        return new Snapshot(articles, service.get(storeId, id).invoices(), !bons.isEmpty(), sellerNip,
                check.getSupplier().getName(), ksefCorrections.pendingCorrections(storeId, sellerNip),
                new Returns(settled, correction || own.isEmpty()));
    }

    /**
     * WZ poprzedniej faktury, których zwrot przechodzi na tę: z weryfikacji tego dostawcy z najpóźniejszym WZ przed
     * pierwszym WZ tej weryfikacji (do {@link #CARRY_DAYS} dni wstecz). Bez dat WZ nie ma czego szukać.
     */
    private List<BakeryWz> carriedIn(UUID storeId, BakeryCheck check, List<BakeryWz> own,
            BakeryReturnSettings settings) {
        LocalDate first = own.stream().map(BakeryWz::getDeliveryDate).filter(Objects::nonNull)
                .min(Comparator.naturalOrder()).orElse(null);
        if (first == null) {
            return List.of();
        }
        List<BakeryWz> earlier = wzs.findOfSupplierBetween(storeId, check.getSupplier().getId(), check.getId(),
                first.minusDays(CARRY_DAYS), first);
        UUID previous = earlier.stream().max(Comparator.comparing(BakeryWz::getDeliveryDate))
                .map(wz -> wz.getCheck().getId()).orElse(null);
        return earlier.stream().filter(wz -> wz.getCheck().getId().equals(previous))
                .filter(wz -> BakeryReturnRuleService.settlement(settings, wz) == BakeryReturnSettlement.NEXT).toList();
    }

    private static Article article(Map<String, Article> articles, BakeryWzLine line) {
        Article article = article(articles, key(line.getProduct().getItm8()));
        article.describe(line.getProduct().getItm8(), line.getProduct().getEan(), line.getProduct().getName());
        return article;
    }

    private static void addInvoiceLine(Map<String, Article> articles, DataEntryService.InvoiceLine line,
            BakeryInvoice invoice) {
        KsefInvoiceReader.Line source = line.source();
        if (source.deposit()) {
            return;
        }
        DataEntryLine row = line.row();
        CatalogProduct product = row.product();
        boolean known = product != null && product.itm8() != null;
        String code = row.ean() != null ? row.ean() : row.fallbackCode();
        String key = known ? key(product.itm8()) : "kod:" + (code != null ? code : row.invoiceName());
        Article article = article(articles, key);
        if (known) {
            article.describe(product.itm8(), product.catalogEan(), product.name());
        } else {
            article.describe(null, row.ean(), row.invoiceName());
            article.linkCode = code;
            article.invoiceUnit = row.invoiceUnit();
        }
        BigDecimal quantity = zero(source.quantity());
        BigDecimal signedQuantity = source.beforeCorrection() ? quantity.negate() : quantity;
        if (invoice.correction()) {
            article.correctionQuantity = article.correctionQuantity.add(signedQuantity);
            article.correctionValue = article.correctionValue.add(source.signedNet());
        } else {
            article.invoiceQuantity = article.invoiceQuantity.add(signedQuantity);
            article.invoiceValue = article.invoiceValue.add(source.signedNet());
        }
        if (row.unitNet() != null) {
            article.lastPrice = row.unitNet();
        }
    }

    private static BakeryComparison.Row row(String key, Article article, boolean hasInvoice, boolean hasBon,
            Returns returns) {
        BigDecimal price = price(article);
        BigDecimal purchase = hasBon ? article.bonQuantity : article.invoiceQuantity;
        BigDecimal wzPurchase = article.wzPurchase();
        BigDecimal difference = hasInvoice || hasBon ? wzPurchase.subtract(purchase) : null;
        BigDecimal returnDifference = hasInvoice && returns.correction()
                ? article.correctionReturn.add(article.correctionQuantity) : null;
        boolean settled = returns.settled();
        return new BakeryComparison.Row(key, article.itm8, article.ean, article.name, article.wz, article.returned,
                returns.correction() ? article.correctionReturn : null, settled ? article.settledReturn : null, settled ? article.previousReturn : null,
                settled ? article.nextReturn : null, wzPurchase, hasBon ? article.bonQuantity : null,
                hasBon ? article.bonValue : null,
                hasInvoice ? article.invoiceQuantity : null, hasInvoice ? article.invoiceValue : null,
                hasInvoice ? article.correctionQuantity : null, price, difference, value(difference, price),
                returnDifference, value(returnDifference, price), status(article, hasInvoice, hasBon, returns),
                article.linkCode, article.invoiceUnit);
    }

    private static BakeryComparison.Status status(Article article, boolean hasInvoice, boolean hasBon,
            Returns returns) {
        if (article.itm8 == null) {
            return BakeryComparison.Status.NO_ARTICLE;
        }
        BigDecimal purchase = hasBon ? article.bonQuantity : article.invoiceQuantity;
        if ((hasInvoice || hasBon) && article.wzPurchase().compareTo(purchase) != 0) {
            return BakeryComparison.Status.WZ;
        }
        if (hasInvoice && returns.correction()
                && article.correctionReturn.add(article.correctionQuantity).signum() != 0) {
            return BakeryComparison.Status.RETURN;
        }
        return hasInvoice && hasBon && article.bonQuantity.compareTo(article.invoiceQuantity) != 0
                ? BakeryComparison.Status.BON : BakeryComparison.Status.OK;
    }

    /** Cena netto: z faktury, przy ilości 0 z ostatniej pozycji, bez faktury z bonu. */
    private static BigDecimal price(Article article) {
        if (article.invoiceQuantity.signum() != 0) {
            return article.invoiceValue.divide(article.invoiceQuantity, PRICE_SCALE, RoundingMode.HALF_UP);
        }
        if (article.lastPrice != null) {
            return article.lastPrice;
        }
        return article.bonQuantity.signum() != 0
                ? article.bonValue.divide(article.bonQuantity, PRICE_SCALE, RoundingMode.HALF_UP) : null;
    }

    private static BigDecimal value(BigDecimal quantity, BigDecimal price) {
        return quantity != null && price != null
                ? quantity.multiply(price).setScale(VALUE_SCALE, RoundingMode.HALF_UP) : null;
    }

    private static BakeryComparison.Totals totals(List<BakeryComparison.Row> rows, Map<String, Article> articles) {
        BigDecimal wzValue = BigDecimal.ZERO;
        BigDecimal returnValue = BigDecimal.ZERO;
        BigDecimal settledReturnValue = BigDecimal.ZERO;
        BigDecimal previousReturnValue = BigDecimal.ZERO;
        BigDecimal nextReturnValue = BigDecimal.ZERO;
        BigDecimal difference = BigDecimal.ZERO;
        BigDecimal returnDifference = BigDecimal.ZERO;
        for (BakeryComparison.Row row : rows) {
            Article article = articles.get(row.key());
            if (row.price() != null) {
                wzValue = wzValue.add(row.wzPurchase().multiply(row.price()));
                returnValue = returnValue.add(article.correctionReturn.multiply(row.price()));
                settledReturnValue = settledReturnValue.add(article.settledReturn.multiply(row.price()));
                previousReturnValue = previousReturnValue.add(article.previousReturn.multiply(row.price()));
                nextReturnValue = nextReturnValue.add(article.nextReturn.multiply(row.price()));
            }
            difference = difference.add(zero(row.differenceValue()));
            returnDifference = returnDifference.add(zero(row.returnDifferenceValue()));
        }
        BigDecimal invoice = articles.values().stream().map(article -> article.invoiceValue)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal correction = articles.values().stream().map(article -> article.correctionValue)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal bon = articles.values().stream().map(article -> article.bonValue)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        int differences = (int) rows.stream().filter(row -> row.status() != BakeryComparison.Status.OK).count();
        return new BakeryComparison.Totals(wzValue.setScale(VALUE_SCALE, RoundingMode.HALF_UP),
                returnValue.setScale(VALUE_SCALE, RoundingMode.HALF_UP),
                settledReturnValue.setScale(VALUE_SCALE, RoundingMode.HALF_UP),
                previousReturnValue.setScale(VALUE_SCALE, RoundingMode.HALF_UP),
                nextReturnValue.setScale(VALUE_SCALE, RoundingMode.HALF_UP), bon, invoice, correction, difference,
                returnDifference, differences);
    }

    private static Article article(Map<String, Article> articles, String key) {
        return articles.computeIfAbsent(key, ignored -> new Article());
    }

    /** ITM8 bez zer wiodących: kartoteka ma 13 znaków, a raporty bywają krótsze. */
    private static String key(String itm8) {
        return itm8.replaceFirst("^0+", "");
    }

    private static boolean nonZero(BigDecimal value) {
        return value != null && value.signum() != 0;
    }

    private static BigDecimal zero(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }
}
