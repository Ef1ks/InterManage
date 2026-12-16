package com.intermanage.backend.promotion.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.common.component.LatinText;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.dataentry.dto.CatalogProduct;
import com.intermanage.backend.dataentry.dto.DataEntryLine;
import com.intermanage.backend.dataentry.service.DataEntryService;
import com.intermanage.backend.document.repository.DocumentSearch;
import com.intermanage.backend.ksef.component.InvoiceItemText;
import com.intermanage.backend.ksef.entity.KsefInvoiceItemText;
import com.intermanage.backend.ksef.repository.KsefConnectionRepository;
import com.intermanage.backend.ksef.repository.KsefInvoiceItemTextRepository;
import com.intermanage.backend.ksef.repository.KsefInvoiceSearch;
import com.intermanage.backend.ksef.service.KsefInvoiceService;
import com.intermanage.backend.ksef.service.KsefSupplierAccessService;
import com.intermanage.backend.promotion.dto.PromotionInvoiceArticle;
import com.intermanage.backend.promotion.dto.PromotionInvoices;
import com.intermanage.backend.promotion.repository.PromotionSetupRepository;
import com.intermanage.backend.promotion.repository.PromotionSetupRepository.AveragePurchase;

/**
 * Artykuły do promocji z faktury KSeF. To tylko źródło artykułów: statusy z wprowadzania danych (wczytana, nie moja)
 * nie zawężają listy i wybranie faktury żadnego nie ustawia.
 */
@Service
public class PromotionInvoiceService {

    /** Ile faktur pokazuje okno: szuka się konkretnej, a nie przegląda wszystkie. */
    static final int LIMIT = 15;
    private static final int MATCHED_ITEMS = 3;
    /** Średnia cena zakupu z tylu ostatnich miesięcy. */
    static final int AVERAGE_MONTHS = 12;
    private static final int PRICE_SCALE = 4;

    private final KsefInvoiceService invoices;
    private final KsefSupplierAccessService supplierAccess;
    private final KsefConnectionRepository connections;
    private final KsefInvoiceItemTextRepository itemTexts;
    private final DataEntryService dataEntry;
    private final PromotionSetupRepository repository;

    public PromotionInvoiceService(KsefInvoiceService invoices, KsefSupplierAccessService supplierAccess,
            KsefConnectionRepository connections, KsefInvoiceItemTextRepository itemTexts, DataEntryService dataEntry,
            PromotionSetupRepository repository) {
        this.invoices = invoices;
        this.supplierAccess = supplierAccess;
        this.connections = connections;
        this.itemTexts = itemTexts;
        this.dataEntry = dataEntry;
        this.repository = repository;
    }

    /**
     * Faktury sklepu (bez korekt) pasujące do każdego słowa: dostawca, NIP, numer, kwota netto albo brutto, nazwa albo
     * kod pozycji. Bez zapytania najnowsze, bez pominiętych dostawców; szukanie obejmuje też pominiętych.
     */
    @Transactional(readOnly = true)
    public PromotionInvoices search(UUID storeId, UUID viewerId, String query) {
        String text = amount(query);
        KsefInvoiceSearch.Filter filter = new KsefInvoiceSearch.Filter(text, null, null,
                KsefInvoiceSearch.Entered.ALL, KsefInvoiceSearch.Kind.INVOICES, KsefInvoiceSearch.MINE,
                !text.isEmpty()).withItems();
        List<UUID> ids = supplierAccess.ids(viewerId, storeId, filter, null, LIMIT + 1);
        List<UUID> shown = ids.stream().limit(LIMIT).toList();
        List<String> words = DocumentSearch.words(LatinText.of(text));
        Map<UUID, String> texts = words.isEmpty() ? Map.of()
                : itemTexts.findAllById(shown).stream().collect(
                        Collectors.toMap(KsefInvoiceItemText::getInvoiceId, KsefInvoiceItemText::getContent));
        List<PromotionInvoices.Item> items = invoices.summariesOf(storeId, shown).stream()
                .map(invoice -> new PromotionInvoices.Item(invoice.id(), invoice.invoiceNumber(), invoice.issueDate(),
                        invoice.sellerName() != null ? invoice.sellerName() : invoice.sellerNip(),
                        invoice.baseSupplierName(), invoice.netAmount(), invoice.grossAmount(),
                        InvoiceItemText.matching(texts.getOrDefault(invoice.id(), ""), words, MATCHED_ITEMS)))
                .toList();
        return new PromotionInvoices(items, ids.size() > LIMIT, connections.existsById(storeId),
                !supplierAccess.seesAllSuppliers(storeId, viewerId));
    }

    /** Kwota przepisana z faktury („1 234,56 zł”) jako jedno słowo „1234,56”; inny tekst bez zmian. */
    static String amount(String query) {
        if (query == null) {
            return "";
        }
        String text = query.replace(' ', ' ').replace(' ', ' ').strip();
        String number = text.replaceAll("(?iu)(?<=\\d)\\s*(zł|zl|pln)$", "");
        return number.matches("-?\\d{1,3}( \\d{3})*([.,]\\d{1,2})?") ? number.replace(" ", "")
                : number.matches("-?\\d+([.,]\\d{1,2})?") ? number : text;
    }

    /**
     * Artykuły faktury w jej kolejności, bez kaucji i pozycji na zero; kilka pozycji tego samego artykułu razem, z ceną
     * średnią ważoną ilością (bez gratisów).
     */
    @Transactional
    public List<PromotionInvoiceArticle> articles(UUID storeId, UUID viewerId, UUID invoiceId) {
        supplierAccess.requireReadable(viewerId, storeId, invoiceId);
        String invoiceNumber = invoices.summary(storeId, invoiceId).invoiceNumber();
        Map<String, List<DataEntryLine>> byArticle = new LinkedHashMap<>();
        List<DataEntryService.InvoiceLine> lines = dataEntry.invoiceLines(storeId, invoiceId);
        for (int i = 0; i < lines.size(); i++) {
            DataEntryLine row = lines.get(i).row();
            if (lines.get(i).source().deposit() || row.quantity() != null && row.quantity().signum() == 0) {
                continue;
            }
            String code = code(row.product());
            byArticle.computeIfAbsent(code != null ? code : "#" + i, key -> new ArrayList<>()).add(row);
        }
        List<String> itm8s = byArticle.values().stream().map(rows -> rows.getFirst().product())
                .filter(Objects::nonNull).map(CatalogProduct::itm8).filter(Objects::nonNull).distinct().toList();
        Map<String, AveragePurchase> averages = itm8s.isEmpty() ? Map.of()
                : repository.findAveragePurchases(storeId, itm8s,
                                LocalDate.now(StoreTime.ZONE).minusMonths(AVERAGE_MONTHS), invoiceNumber, invoiceId)
                        .stream().collect(Collectors.toMap(AveragePurchase::getItm8, Function.identity()));
        return byArticle.values().stream().map(rows -> article(rows, averages)).toList();
    }

    private static String code(CatalogProduct product) {
        return product == null ? null : product.catalogEan() != null ? product.catalogEan() : product.itm8();
    }

    private static PromotionInvoiceArticle article(List<DataEntryLine> rows, Map<String, AveragePurchase> averages) {
        DataEntryLine first = rows.getFirst();
        CatalogProduct product = first.product();
        AveragePurchase average = product != null && product.itm8() != null ? averages.get(product.itm8()) : null;
        BigDecimal quantity = rows.stream().map(DataEntryLine::quantity).filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new PromotionInvoiceArticle(code(product), product != null ? product.itm8() : null,
                product != null ? product.catalogEan() : first.ean(),
                product != null ? product.name() : first.invoiceName(), product != null ? product.brand() : null,
                first.invoiceName(), first.invoiceUnit(), quantity, price(rows),
                average != null ? average.getPrice().setScale(PRICE_SCALE, RoundingMode.HALF_UP) : null,
                average != null ? average.getDeliveries() : 0);
    }

    private static BigDecimal price(List<DataEntryLine> rows) {
        List<DataEntryLine> priced = rows.stream().filter(row -> row.unitNet() != null && row.unitNet().signum() > 0)
                .toList();
        if (priced.size() < 2 || priced.stream().anyMatch(row -> row.quantity() == null
                || row.quantity().signum() <= 0)) {
            return priced.isEmpty() ? null : priced.getFirst().unitNet();
        }
        BigDecimal value = priced.stream().map(row -> row.unitNet().multiply(row.quantity()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return value.divide(priced.stream().map(DataEntryLine::quantity).reduce(BigDecimal.ZERO, BigDecimal::add),
                PRICE_SCALE, RoundingMode.HALF_UP);
    }
}
