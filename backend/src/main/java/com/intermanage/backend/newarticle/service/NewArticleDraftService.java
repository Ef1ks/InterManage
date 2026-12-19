package com.intermanage.backend.newarticle.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.intermanage.backend.assistant.component.AssistantQueries;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.component.ArticleName;
import com.intermanage.backend.dataentry.component.Measure;
import com.intermanage.backend.dataentry.dto.CatalogProduct;
import com.intermanage.backend.dataentry.dto.DataEntryLine;
import com.intermanage.backend.dataentry.dto.SuggestionRequest;
import com.intermanage.backend.dataentry.dto.SuggestionResponse;
import com.intermanage.backend.dataentry.service.DataEntryLinkService;
import com.intermanage.backend.dataentry.service.DataEntryService;
import com.intermanage.backend.dataentry.service.DataEntrySuggestionService;
import com.intermanage.backend.deliprice.entity.PriceCalculation;
import com.intermanage.backend.document.repository.DocumentLineRepository;
import com.intermanage.backend.intake.component.DepositCheck;
import com.intermanage.backend.intake.service.DeliveryEntryService;
import com.intermanage.backend.ksef.dto.KsefInvoiceSummary;
import com.intermanage.backend.ksef.service.KsefInvoiceService;
import com.intermanage.backend.newarticle.dto.NewArticleDraft;
import com.intermanage.backend.newarticle.dto.NewArticleDraftRequest;
import com.intermanage.backend.newarticle.repository.NewArticleRepository;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
import com.intermanage.backend.product.repository.DepositKindRepository;
import com.intermanage.backend.product.service.ProductCodeLinkService;
import com.intermanage.backend.promotion.dto.PromotionInvoices;
import com.intermanage.backend.promotion.service.PromotionInvoiceService;
import com.intermanage.backend.store.dto.StoreSummary;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.repository.SupplierRepository;

/**
 * Formularz nowej kartoteki: nazwa, marka, miara i podrodzina zawsze z tych samych zasad co nowy artykuł we
 * Wprowadzaniu danych ({@link DataEntrySuggestionService}), dostawca, cena zakupu i VAT z ostatniej faktury KSeF z tym
 * EAN-em. Kartoteka innego sklepu osoby tylko uzupełnia to, czego brakuje (gramatura, kolejna propozycja podrodziny, VAT,
 * cena zakupu), bo jej nazwy bywają niezgodne z zasadami. Zlecenia nie zapisuje; każdą wartość sprawdza i poprawia osoba.
 */
@Service
public class NewArticleDraftService {

    private static final Logger log = LoggerFactory.getLogger(NewArticleDraftService.class);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d.MM.yyyy");
    /** Ile najnowszych faktur z tym kodem otwieramy, szukając pozycji. */
    private static final int INVOICES = 3;
    /** Ile artykułów z podobnym kodem pytamy o dostawcę. */
    private static final int SIMILAR = 3;
    private static final int NAME_LENGTH = 30;
    /** Nazwa dostawcy w kartotece jest ucinana do 30 znaków. */
    private static final int CATALOG_NAME_CUT = 30;

    private record InvoiceMatch(KsefInvoiceSummary invoice, DataEntryLine line) {
    }

    /** {@code cardVisible}: osoba widzi w tamtym sklepie kartę artykułu, więc też cenę zakupu. */
    private record OtherStore(StoreSummary store, CatalogProduct product, boolean cardVisible) {
    }

    /** Opis towaru do formularza; {@code suggested}: nazwa od AI, inaczej złożona bez niej. */
    private record Description(String name, String brand, String unit, BigDecimal netContent, String subfamily,
            List<String> proposals, boolean deposit, boolean suggested) {
    }

    private final NewArticleService newArticles;
    private final NewArticleCalculationService calculations;
    private final NewArticleRepository repository;
    private final PromotionInvoiceService invoiceSearch;
    private final KsefInvoiceService invoices;
    private final DataEntryService dataEntry;
    private final DataEntrySuggestionService suggestions;
    private final AssistantQueries queries;
    private final ProductCodeLinkService codeLinks;
    private final DocumentLineRepository documentLines;
    private final SupplierRepository suppliers;
    private final NomenclatureRepository nomenclatures;
    private final DepositKindRepository depositKinds;
    private final DeliveryEntryService deliveryEntry;

    public NewArticleDraftService(NewArticleService newArticles, NewArticleCalculationService calculations,
            NewArticleRepository repository, PromotionInvoiceService invoiceSearch, KsefInvoiceService invoices, DataEntryService dataEntry,
            DataEntrySuggestionService suggestions, AssistantQueries queries, ProductCodeLinkService codeLinks,
            DocumentLineRepository documentLines, SupplierRepository suppliers, NomenclatureRepository nomenclatures,
            DepositKindRepository depositKinds, DeliveryEntryService deliveryEntry) {
        this.newArticles = newArticles;
        this.calculations = calculations;
        this.repository = repository;
        this.invoiceSearch = invoiceSearch;
        this.invoices = invoices;
        this.dataEntry = dataEntry;
        this.suggestions = suggestions;
        this.queries = queries;
        this.codeLinks = codeLinks;
        this.documentLines = documentLines;
        this.suppliers = suppliers;
        this.nomenclatures = nomenclatures;
        this.depositKinds = depositKinds;
        this.deliveryEntry = deliveryEntry;
    }

    public NewArticleDraft draft(UUID storeId, AppUserPrincipal principal, NewArticleDraftRequest request) {
        if (request.calculationId() != null) {
            return calculationDraft(storeId, principal.getId(), request.calculationId());
        }
        String ean = packageCode(request.ean());
        if (ean != null) {
            newArticles.requireNew(storeId, ean);
        }
        InvoiceMatch invoice = ean == null ? null : invoice(storeId, principal.getId(), ean);
        OtherStore other = ean == null ? null : otherStore(storeId, principal, ean);
        String text = Stream.of(request.brand(), request.name(), request.size()).filter(Objects::nonNull)
                .map(String::strip).filter(part -> !part.isEmpty()).collect(Collectors.joining(" "));
        Description about = describe(storeId, ean, text, request, invoice, other, principal.getId());

        List<String> notes = new ArrayList<>();
        if (other != null) {
            notes.add("Sklep " + other.store().number() + " " + other.store().name() + " ma ten towar: "
                    + other.product().name() + (other.product().salePrice() == null ? ""
                            : ", cena " + zloty(other.product().salePrice())));
        }
        if (!about.suggested()) {
            notes.add("AI nie podało nazwy, sprawdź nazwę, markę i podrodzinę");
        }
        Supplier supplier = null;
        BigDecimal purchase = null;
        BigDecimal vat = null;
        if (invoice != null) {
            DataEntryLine line = invoice.line();
            supplier = supplierOf(storeId, invoice.invoice().sellerNip());
            vat = line.vatPercent();
            String source = "Faktura " + invoice.invoice().invoiceNumber() + " z " + day(invoice.invoice().issueDate());
            if (line.unitNet() != null && DeliveryEntryService.pieceOrKg(line.invoiceUnit())) {
                purchase = line.unitNet();
                notes.add(source + ": " + zloty(purchase) + " netto");
            } else if (line.unitNet() != null) {
                notes.add(source + ": " + zloty(line.unitNet()) + " netto za " + line.invoiceUnit()
                        + ". Przelicz cenę zakupu na sztukę");
            }
        } else if (other != null && other.cardVisible() && other.product().purchasePrice() != null
                && other.product().purchasePrice().signum() > 0) {
            purchase = other.product().purchasePrice();
            notes.add("Cena zakupu ze sklepu " + other.store().number());
        }
        if (supplier == null && ean != null) {
            supplier = supplierOfSimilar(storeId, ean);
            if (supplier != null) {
                notes.add("Dostawca z podobnych artykułów: " + supplier.getName());
            }
        }
        if (vat == null && other != null) {
            vat = other.product().catalogVat();
        }
        if (vat == null && about.subfamily() != null) {
            vat = vatPercent(repository.findUsualVatCode(storeId, about.subfamily()));
        }
        if (vat != null && !NewArticleService.VAT_RATES.contains(vat.intValue())) {
            vat = null;
        }

        // Rodzaj opakowania zgadujemy tylko przy kaucji: „puszka” bywa też z groszkiem.
        Short depositCode = !about.deposit() ? null : DepositCheck.guess(text,
                depositKinds.findAllByStore(storeId).stream().map(kind -> new DepositCheck.Kind(kind.getCode(),
                        kind.getName(), kind.getValue())).toList());
        UUID supplierId = supplier == null ? null : supplier.getId();
        return new NewArticleDraft(ean,
                ArticleName.fit(Measure.plain(ArticleName.withoutDots(about.name())), Measure.parse(about.name()),
                        NAME_LENGTH),
                about.brand(), about.unit(), about.netContent(), about.subfamily(), about.proposals(), vat, purchase,
                price(storeId, supplierId, about.subfamily(), purchase, vat), supplierId, about.deposit(), depositCode,
                request.weighed(), false, notes);
    }

    /**
     * Nowy wyrób z kalkulatora cen: nazwa i podrodzina z tych samych zasad, a cena zakupu (koszt 1 kg albo sztuki), sprzedaży i VAT
     * z kalkulacji. Dostawca i marka jak najczęściej przy wyrobach, które mają już kalkulację.
     */
    private NewArticleDraft calculationDraft(UUID storeId, UUID userId, UUID calculationId) {
        PriceCalculation calculation = calculations.requireNew(storeId, calculationId);
        String text = calculation.getName();
        Description about = describe(storeId, null, text,
                new NewArticleDraftRequest(null, text, null, null, true, false, calculationId), null, null, userId);
        List<String> notes = new ArrayList<>();
        if (!about.suggested()) {
            notes.add("AI nie podało nazwy, sprawdź nazwę i podrodzinę");
        }
        boolean byPiece = calculation.getPieceCount() != null;
        BigDecimal cost = calculation.getUnitCost();
        BigDecimal purchase = cost == null || cost.signum() <= 0 ? null : cost;
        if (purchase != null) {
            notes.add("Cena zakupu to koszt " + (byPiece ? "sztuki" : "1 kg") + " z kalkulacji: " + zloty(purchase));
        }
        if (calculation.getMissingPriceCount() > 0) {
            notes.add("Nie wszystkie składniki mają cenę, więc koszt jest zaniżony");
        }
        BigDecimal vat = BigDecimal.valueOf(calculation.getVatRate());
        if (!NewArticleService.VAT_RATES.contains(vat.intValue())) {
            vat = null;
            notes.add("Stawki VAT z kalkulacji nie da się ustawić makrem, wybierz 5, 8 albo 23%");
        }
        List<NewArticleRepository.UsualMaker> makers = repository.findUsualMakers(storeId);
        String brand = about.brand() != null ? about.brand() : makers.stream()
                .map(NewArticleRepository.UsualMaker::getBrand).filter(found -> found != null && !found.isBlank())
                .findFirst().orElse(null);
        Supplier supplier = makers.isEmpty() ? null : supplierNamed(storeId, makers.getFirst().getSupplier());
        if (supplier != null) {
            notes.add("Dostawca jak przy innych wyrobach z kalkulacjami: " + supplier.getName());
        }
        String subfamily = NewArticleCalculationService.isFinished(about.subfamily()) ? about.subfamily() : null;
        return new NewArticleDraft(null,
                ArticleName.fit(Measure.plain(ArticleName.withoutDots(about.name())), Measure.parse(about.name()),
                        NAME_LENGTH),
                brand, byPiece ? Measure.PIECE : Measure.KG, BigDecimal.ONE, subfamily,
                about.proposals().stream().filter(NewArticleCalculationService::isFinished).toList(), vat, purchase,
                calculation.getSalePrice(), supplier == null ? null : supplier.getId(), false, null, true, byPiece, notes);
    }

    /** Dostawca z numerem o nazwie z kartoteki, która bywa ucięta; niejednoznaczny zostaje do wyboru. */
    private Supplier supplierNamed(UUID storeId, String catalogName) {
        String name = DataEntryLinkService.code(catalogName);
        List<Supplier> found = suppliers.findImported(storeId).stream().filter(supplier -> {
            String known = DataEntryLinkService.code(supplier.getName());
            return known.equals(name) || name.length() >= CATALOG_NAME_CUT && known.startsWith(name);
        }).toList();
        return found.size() == 1 ? found.getFirst() : null;
    }

    /** Cena sugerowana brutto jak przy nowym artykule z faktury; bez kompletu danych albo marży {@code null}. */
    public BigDecimal price(UUID storeId, UUID supplierId, String subfamily, BigDecimal unitNet, BigDecimal vat) {
        return subfamily == null || unitNet == null || vat == null ? null
                : deliveryEntry.suggestedPrice(storeId, supplierId, subfamily, null, unitNet, vat);
    }

    /** Opis jak we Wprowadzaniu danych; kartoteka innego sklepu dokłada tylko to, czego brakuje. */
    private Description describe(UUID storeId, String ean, String text, NewArticleDraftRequest request,
            InvoiceMatch invoice, OtherStore other, UUID userId) {
        CatalogProduct known = other == null ? null : other.product();
        DataEntryLine line = invoice == null ? null : invoice.line();
        String source = sourceName(text, request, line, known);
        SuggestionResponse.Suggestion answer = suggestions.suggest(storeId, new SuggestionRequest(null,
                invoice == null ? null : invoice.invoice().sellerNip(),
                invoice == null ? null : invoice.invoice().sellerName(), List.of(),
                List.of(new SuggestionRequest.Item("1", ean, source,
                        request.weighed() ? Measure.KG : line == null ? null : line.invoiceUnit(),
                        line == null ? null : line.quantity(), line == null ? null : line.unitNet()))), userId)
                .items().getFirst();

        // Towar na wagę sprzedaje się na kilogramy, bez względu na miarę z opakowania.
        Measure measure = request.weighed() ? null : Measure.of(answer.unit(), answer.netContent());
        String brand = Stream.of(answer.brand(), request.brand(), known == null ? null : known.brand())
                .filter(found -> found != null && !found.isBlank()).findFirst().orElse(null);
        // Bez AI nazwa z faktury albo z opakowania, oczyszczona tak samo (bez marki i kaucji, miara na końcu).
        String name = answer.name() != null ? answer.name()
                : ArticleName.clean(source, brand, measure == null ? Measure.piece() : measure);
        List<String> proposals = Stream.concat(
                answer.proposals() == null ? Stream.<String>empty()
                        : answer.proposals().stream().map(SuggestionResponse.Proposal::code),
                known != null && subfamilyExists(storeId, known.subfamilyCode()) ? Stream.of(known.subfamilyCode())
                        : Stream.<String>empty()).distinct().toList();
        return new Description(name, brand,
                request.weighed() ? Measure.KG : measure == null ? Measure.PIECE : measure.unit(),
                measure == null ? BigDecimal.ONE : measure.netContent(), answer.subfamilyCode(), proposals,
                request.deposit() || ArticleName.mentionsDeposit(text) || answer.deposit(), answer.name() != null);
    }

    /**
     * Nazwa do opisania jak nazwa pozycji we Wprowadzaniu danych: z faktury, a bez niej z opakowania. Gdy nie ma w niej
     * gramatury, dokłada ją z rozmowy albo z kartoteki innego sklepu.
     */
    private static String sourceName(String text, NewArticleDraftRequest request, DataEntryLine line,
            CatalogProduct known) {
        String name = line != null && line.invoiceName() != null && !line.invoiceName().isBlank()
                ? line.invoiceName().strip() : text;
        if (request.weighed() || Measure.parse(name) != null) {
            return name;
        }
        if (Measure.parse(request.size()) != null) {
            return name + " " + request.size().strip();
        }
        Measure measure = known == null ? null : Measure.parse(known.name());
        // Waga 1 to najczęściej towar na wagę, a nie opakowanie.
        if (measure == null && known != null && known.netContent() != null
                && known.netContent().compareTo(BigDecimal.ONE) != 0) {
            measure = Measure.of(known.unit(), known.netContent());
        }
        return measure == null ? name : (name + " " + measure.label()).strip();
    }

    /** Kod z opakowania; kod wagi lub sklepu nie wskazuje towaru, więc się nie liczy. */
    private static String packageCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String ean = ProductCodeLinkService.normalize(raw);
        return ProductCodeLinkService.isOfficial(ean) ? ean : null;
    }

    /** Najnowsza faktura sklepu z tym kodem; sklep bez KSeF albo nieczytelna faktura to po prostu brak podpowiedzi. */
    private InvoiceMatch invoice(UUID storeId, UUID userId, String ean) {
        String key = key(ean);
        try {
            for (PromotionInvoices.Item item : invoiceSearch.search(storeId, userId, key).invoices().stream()
                    .limit(INVOICES).toList()) {
                DataEntryLine line = dataEntry.invoiceLines(storeId, item.id()).stream()
                        .filter(found -> found.source() == null || !found.source().deposit())
                        .map(DataEntryService.InvoiceLine::row)
                        .filter(row -> row.ean() != null && key(row.ean()).equals(key))
                        .findFirst().orElse(null);
                if (line != null) {
                    return new InvoiceMatch(invoices.summary(storeId, item.id()), line);
                }
            }
        } catch (ApiException e) {
            log.info("Nowy artykuł {} bez danych z faktury: {}", ean, e.getMessage());
        }
        return null;
    }

    private OtherStore otherStore(UUID storeId, AppUserPrincipal principal, String ean) {
        for (StoreSummary store : queries.otherStores(principal.getId(), storeId)) {
            CatalogProduct product = dataEntry.lookup(store.id(), List.of(ean)).stream()
                    .filter(found -> !found.draft() && found.inLastReport()).findFirst().orElse(null);
            if (product != null) {
                AppUserPrincipal there = principal.forStore(store.id());
                return new OtherStore(store, product, there.isOwner() || there.has("SALES:VIEW")
                        || there.has("INVENTORY:VIEW") || there.has("DATA_ENTRY:VIEW"));
            }
        }
        return null;
    }

    private boolean subfamilyExists(UUID storeId, String code) {
        return code != null && code.length() == 6
                && !nomenclatures.findByStoreIdAndCodeIn(storeId, List.of(code)).isEmpty();
    }

    private Supplier supplierOf(UUID storeId, String nip) {
        return nip == null ? null : suppliers.findByNip(storeId, nip.replaceAll("\\D", "")).stream()
                .filter(supplier -> supplier.getCode() != null).findFirst().orElse(null);
    }

    /** Ostatni dostawca artykułu z najbardziej podobnym kodem (ten sam producent). */
    private Supplier supplierOfSimilar(UUID storeId, String ean) {
        String code = codeLinks.similar(storeId, ean).stream().limit(SIMILAR)
                .flatMap(article -> documentLines.findLastArticleSuppliers(storeId, article.itm8(), 1).stream())
                .map(supplier -> key(supplier.getSupplierCode())).filter(found -> !found.isEmpty())
                .findFirst().orElse(null);
        return code == null ? null : suppliers.findImported(storeId).stream()
                .filter(supplier -> key(supplier.getCode()).equals(code)).findFirst().orElse(null);
    }

    /** Stawka z kodu VAT kartoteki. */
    private static BigDecimal vatPercent(Short code) {
        return code == null ? null : switch (code) {
            case 1 -> BigDecimal.valueOf(23);
            case 2 -> BigDecimal.valueOf(8);
            case 6 -> BigDecimal.valueOf(5);
            default -> null;
        };
    }

    private static String key(String code) {
        return code == null ? "" : code.strip().replaceFirst("^0+", "");
    }

    private static String zloty(BigDecimal value) {
        BigDecimal plain = value.stripTrailingZeros();
        return (plain.scale() < 2 ? plain.setScale(2) : plain).toPlainString().replace('.', ',') + " zł";
    }

    private static String day(LocalDate date) {
        return date == null ? "?" : DAY.format(date);
    }
}
