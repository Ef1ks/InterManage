package com.intermanage.backend.newarticle.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.intermanage.backend.assistant.component.AssistantQueries;
import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.component.ArticleName;
import com.intermanage.backend.dataentry.component.LooseGoods;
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
import com.intermanage.backend.intake.component.DeliveryEntryAssistant;
import com.intermanage.backend.intake.component.DepositCheck;
import com.intermanage.backend.intake.component.SubfamilyResolver;
import com.intermanage.backend.intake.component.WeighedGoods;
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
 * Formularz nowej kartoteki, wypełniany tymi samymi regułami co nowy artykuł w przyjęciu dostaw: nazwa, marka i miara z
 * {@link DataEntrySuggestionService}, a cena sztuki z kartonu, niepewna podrodzina i cena sprzedaży z
 * {@link DeliveryEntryService}. Dostawca, cena zakupu i VAT są z ostatniej faktury KSeF z tym EAN-em, a gdy faktura nie
 * ma kodów, z pozycji dobranej po nazwie. Kartoteka innego sklepu osoby uzupełnia to, czego brakuje (gramatura,
 * podrodzina, dostawca, VAT, cena zakupu), ale nie nazwę, bo te bywają niezgodne z zasadami. Zlecenia nie zapisuje:
 * osoba sprawdza przede wszystkim {@code checks}.
 */
@Service
public class NewArticleDraftService {

    private static final Logger log = LoggerFactory.getLogger(NewArticleDraftService.class);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d.MM.yyyy");
    /** Ile najnowszych faktur z tym kodem otwieramy, szukając pozycji. */
    private static final int INVOICES = 3;
    /** Ile najnowszych faktur i pozycji przeglądamy, gdy szukamy po nazwie. */
    private static final int INVOICES_BY_NAME = 5;
    private static final int LINES_BY_NAME = 40;
    /** Nazwy na fakturach są skracane, więc szukamy początku słowa. */
    private static final int WORD_START = 5;
    /** Ile pozycji tej samej faktury z kartoteką pokazujemy modelowi jako wzór nazw. */
    private static final int EXAMPLES = 20;
    private static final String BASE_REBILL_CODE = "16538";
    /** Ile artykułów z podobnym kodem pytamy o dostawcę. */
    private static final int SIMILAR = 3;
    private static final int NAME_LENGTH = 30;
    /** Nazwa dostawcy w kartotece jest ucinana do 30 znaków. */
    private static final int CATALOG_NAME_CUT = 30;

    /** {@code lines}: cała faktura (kaucje i wzory nazw); {@code byName}: pozycję dobrało AI po nazwie, nie kod. */
    private record InvoiceMatch(KsefInvoiceSummary invoice, DataEntryService.InvoiceLine source,
            List<DataEntryService.InvoiceLine> lines, boolean byName) {

        DataEntryLine line() {
            return source.row();
        }
    }

    /** {@code cardVisible}: osoba widzi w tamtym sklepie kartę artykułu, więc też cenę zakupu. */
    private record OtherStore(StoreSummary store, CatalogProduct product, boolean cardVisible) {
    }

    /** Opis towaru do formularza; {@code suggested}: nazwa od AI, inaczej złożona bez niej. */
    private record Description(String name, String brand, String unit, BigDecimal netContent, String subfamily,
            List<SuggestionResponse.Proposal> proposals, boolean deposit, boolean suggested, String source) {

        List<String> codes() {
            return proposals.stream().map(SuggestionResponse.Proposal::code).toList();
        }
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
    private final DeliveryEntryAssistant entryAssistant;
    private final DataEntryLinkService links;

    public NewArticleDraftService(NewArticleService newArticles, NewArticleCalculationService calculations,
            NewArticleRepository repository, PromotionInvoiceService invoiceSearch, KsefInvoiceService invoices, DataEntryService dataEntry,
            DataEntrySuggestionService suggestions, AssistantQueries queries, ProductCodeLinkService codeLinks,
            DocumentLineRepository documentLines, SupplierRepository suppliers, NomenclatureRepository nomenclatures,
            DepositKindRepository depositKinds, DeliveryEntryService deliveryEntry,
            DeliveryEntryAssistant entryAssistant, DataEntryLinkService links) {
        this.entryAssistant = entryAssistant;
        this.links = links;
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
        OtherStore other = ean == null ? null : otherStore(storeId, principal, ean);
        String text = Stream.of(request.brand(), request.name(), request.size()).filter(Objects::nonNull)
                .map(String::strip).filter(part -> !part.isEmpty()).collect(Collectors.joining(" "));
        InvoiceMatch found = ean == null ? null : invoice(storeId, principal.getId(), ean);
        InvoiceMatch invoice = found != null ? found : invoiceByName(storeId, principal.getId(), ean, text, request);
        Description about = describe(storeId, ean, text, request, invoice, other, principal.getId());

        List<String> notes = new ArrayList<>();
        List<String> checks = new ArrayList<>();
        if (other != null) {
            notes.add("Sklep " + other.store().number() + " " + other.store().name() + " ma ten towar: "
                    + other.product().name() + (other.product().salePrice() == null ? ""
                            : ", cena " + zloty(other.product().salePrice())));
        }
        if (!about.suggested()) {
            checks.add("AI nie podało nazwy: sprawdź nazwę i markę");
        } else if (guessedBrand(about.brand(), text, invoice, other)) {
            checks.add("Markę " + about.brand().strip() + " AI wybrało z podobnych artykułów: sprawdź");
        }
        Supplier supplier = null;
        BigDecimal purchase = null;
        BigDecimal vat = null;
        if (invoice != null) {
            DataEntryLine line = invoice.line();
            supplier = supplierOf(storeId, invoice.invoice().sellerNip());
            vat = line.vatPercent();
            String source = "Faktura " + invoice.invoice().invoiceNumber() + " z " + day(invoice.invoice().issueDate());
            if (invoice.byName()) {
                checks.add(source + ": pozycję „" + line.invoiceName() + "” dobrało AI po nazwie, sprawdź, czy to ten towar");
            }
            purchase = purchase(storeId, ean, invoice, request.weighed(), source, notes, checks);
        }
        if (purchase == null && invoice == null && other != null && other.cardVisible()
                && other.product().purchasePrice() != null && other.product().purchasePrice().signum() > 0) {
            purchase = other.product().purchasePrice();
            checks.add("Cena zakupu ze sklepu " + other.store().number() + ": sprawdź, czy u nas jest taka sama");
        }
        if (supplier == null && other != null && other.cardVisible()) {
            supplier = supplierFrom(storeId, other);
            if (supplier != null) {
                notes.add("Dostawca jak w sklepie " + other.store().number() + ": " + supplier.getName());
            }
        }
        if (supplier == null && ean != null) {
            supplier = supplierOfSimilar(storeId, ean);
            if (supplier != null) {
                checks.add("Dostawca z podobnych artykułów: " + supplier.getName() + ", sprawdź");
            }
        }

        String unit = about.unit();
        BigDecimal netContent = about.netContent();
        String subfamily = subfamily(storeId, ean, request.weighed(), about, invoice, other, purchase, checks);
        String name = about.name();
        // Towar na luz: nazwa bez gramatury, a z faktury w kg sprzedaje się kilogram.
        String invoiceUnit = invoice == null ? null : invoice.line().invoiceUnit();
        if (request.weighed() || LooseGoods.matches(subfamily, invoiceUnit, name, about.source())) {
            name = LooseGoods.withoutMeasure(name);
            if (LooseGoods.invoicedPerKg(invoiceUnit)) {
                unit = Measure.KG;
                netContent = BigDecimal.ONE;
            }
        }
        if (vat == null && other != null) {
            vat = other.product().catalogVat();
        }
        if (vat == null && subfamily != null) {
            vat = vatPercent(repository.findUsualVatCode(storeId, subfamily));
            if (vat != null) {
                checks.add("VAT " + vat.toPlainString() + "% jak u większości artykułów podrodziny: sprawdź");
            }
        }
        if (vat != null && !NewArticleService.VAT_RATES.contains(vat.intValue())) {
            checks.add("Stawki VAT " + vat.stripTrailingZeros().toPlainString()
                    + "% nie da się ustawić makrem, wybierz 5, 8 albo 23%");
            vat = null;
        }

        // Rodzaj opakowania zgadujemy tylko przy kaucji: „puszka” bywa też z groszkiem.
        Short depositCode = about.deposit() ? depositCode(storeId, text + " " + about.source(), invoice) : null;
        UUID supplierId = supplier == null ? null : supplier.getId();
        DeliveryEntryService.NewArticleSale sale = subfamily == null || purchase == null || vat == null ? null
                : deliveryEntry.newArticleSale(storeId, supplierId, subfamily, purchase, vat, about.source());
        BigDecimal salePrice = sale == null ? null : sale.price();
        if (sale != null) {
            checks.addAll(sale.checks());
            if (sale.price() != null && sale.source() != null) {
                notes.add("Cena sprzedaży: " + sale.source());
            }
        }
        if (salePrice == null && other != null && other.product().salePrice() != null) {
            salePrice = other.product().salePrice();
            checks.add("Cena sprzedaży ze sklepu " + other.store().number() + ": sprawdź");
        }
        notes.addAll(checks);
        return new NewArticleDraft(ean,
                ArticleName.fit(Measure.plain(ArticleName.withoutDots(name)), Measure.parse(name), NAME_LENGTH),
                about.brand(), unit, netContent, subfamily, about.codes(), vat, purchase, salePrice, supplierId,
                about.deposit(), depositCode, request.weighed(), false, notes, checks, about.source());
    }

    /** Cena zakupu sztuki albo kilograma z pozycji faktury; {@code null}, gdy nie da się jej przeliczyć. */
    private BigDecimal purchase(UUID storeId, String ean, InvoiceMatch invoice, boolean weighed, String source,
            List<String> notes, List<String> checks) {
        DataEntryLine line = invoice.line();
        if (line.unitNet() == null) {
            return null;
        }
        if (weighed) {
            // Ser w bloku „2,5 kg” za sztukę: cena kilograma z wagi w nazwie.
            Measure measure = LooseGoods.invoicedPerKg(line.invoiceUnit()) ? null : Measure.parse(line.invoiceName());
            if (LooseGoods.invoicedPerKg(line.invoiceUnit())) {
                notes.add(source + ": " + zloty(line.unitNet()) + " netto za kg");
                return line.unitNet();
            }
            if (measure == null || !Measure.KG.equals(measure.unit()) || measure.netContent().signum() <= 0) {
                checks.add(source + ": " + zloty(line.unitNet()) + " netto za " + unitName(line.invoiceUnit())
                        + ", a wagi nie ma w nazwie. Wpisz cenę zakupu kilograma");
                return null;
            }
            BigDecimal perKg = line.unitNet().divide(measure.netContent(), 4, RoundingMode.HALF_UP);
            checks.add(source + ": " + zloty(line.unitNet()) + " netto za " + unitName(line.invoiceUnit())
                    + " z wagą " + measure.label() + " to " + zloty(perKg) + " za kg, sprawdź");
            return perKg;
        }
        DeliveryEntryService.NewArticlePurchase found = deliveryEntry.newArticlePurchase(storeId,
                invoice.invoice().sellerNip(), ean, invoice.source());
        checks.addAll(found.checks());
        if (found.unitNet() != null) {
            notes.add(source + ": " + (found.pack() == null || found.pack() == 1 ? ""
                    : zloty(line.unitNet()) + " netto za " + unitName(line.invoiceUnit()) + " po " + found.pack()
                            + " szt. (" + found.packSource() + "), czyli ")
                    + zloty(found.unitNet()) + " netto za sztukę");
        }
        return found.unitNet();
    }

    /**
     * Podrodzina: pewna z AI, towar z lady w swoim rejonie, drugie zapytanie jak w przyjęciu dostaw, potem ta sama co w
     * innym sklepie, a na końcu jedyna propozycja. Każda poza pewną jest do sprawdzenia.
     */
    private String subfamily(UUID storeId, String ean, boolean weighed, Description about, InvoiceMatch invoice,
            OtherStore other, BigDecimal purchase, List<String> checks) {
        String region = weighed ? WeighedGoods.region(about.source()) : null;
        if (region != null) {
            String counter = DeliveryEntryService.weighedSubfamily(region, about.subfamily(), about.codes(),
                    links.suggestions(storeId, about.source(), null));
            if (counter != null) {
                if (!counter.equals(about.subfamily())) {
                    checks.add("Podrodzina " + counter + " z lady tradycyjnej: sprawdź");
                }
                return counter;
            }
        }
        if (about.subfamily() != null) {
            return about.subfamily();
        }
        DeliveryEntryAssistant.SubfamilyChoice choice = deliveryEntry.newArticleSubfamily(storeId,
                invoice == null ? null : invoice.invoice().sellerName(),
                invoice == null ? null : invoice.invoice().sellerNip(),
                new SubfamilyResolver.Item(1, about.source(), ean, invoice == null ? null : invoice.line().invoiceUnit(),
                        purchase, about.name(), about.brand(), about.proposals()));
        if (choice != null) {
            checks.add("Podrodzinę " + choice.code() + " wybrało AI z " + about.proposals().size() + " propozycji"
                    + (choice.reason() == null || choice.reason().isBlank() ? "" : " (" + choice.reason() + ")")
                    + ": sprawdź");
            return choice.code();
        }
        if (other != null && subfamilyExists(storeId, other.product().subfamilyCode())) {
            checks.add("Podrodzina " + other.product().subfamilyCode() + " jak w sklepie " + other.store().number()
                    + ": sprawdź");
            return other.product().subfamilyCode();
        }
        if (about.proposals().size() == 1) {
            checks.add("Podrodzina " + about.codes().getFirst() + " to jedyna propozycja AI: sprawdź");
            return about.codes().getFirst();
        }
        return null;
    }

    /** Rodzaj kaucji z nazwy, a bez niego z kwoty na fakturze, gdy jest na niej jedna i pasuje do jednego rodzaju. */
    private Short depositCode(UUID storeId, String text, InvoiceMatch invoice) {
        List<DepositCheck.Kind> kinds = depositKinds.findAllByStore(storeId).stream()
                .map(kind -> new DepositCheck.Kind(kind.getCode(), kind.getName(), kind.getValue())).toList();
        Short guessed = DepositCheck.guess(text, kinds);
        if (guessed != null || invoice == null) {
            return guessed;
        }
        List<BigDecimal> charged = invoice.lines().stream()
                .filter(line -> line.source() != null && line.source().deposit() && line.row().unitNet() != null)
                .map(line -> line.row().unitNet().abs().stripTrailingZeros()).distinct().toList();
        if (charged.size() != 1) {
            return null;
        }
        List<DepositCheck.Kind> matching = kinds.stream()
                .filter(kind -> kind.value() != null && kind.value().compareTo(charged.getFirst()) == 0).toList();
        return matching.size() == 1 ? matching.getFirst().code() : null;
    }

    private static String unitName(String unit) {
        return unit == null || unit.isBlank() ? "sztukę" : unit.strip();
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
                about.codes().stream().filter(NewArticleCalculationService::isFinished).toList(), vat, purchase,
                calculation.getSalePrice(), supplier == null ? null : supplier.getId(), false, null, true, byPiece, notes, List.of(),
                text);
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
    public BigDecimal price(UUID storeId, UUID supplierId, String subfamily, BigDecimal unitNet, BigDecimal vat,
            String name) {
        return subfamily == null || unitNet == null || vat == null ? null
                : deliveryEntry.newArticleSale(storeId, supplierId, subfamily, unitNet, vat, name).price();
    }

    /** Opis jak we Wprowadzaniu danych; kartoteka innego sklepu dokłada tylko to, czego brakuje. */
    private Description describe(UUID storeId, String ean, String text, NewArticleDraftRequest request,
            InvoiceMatch invoice, OtherStore other, UUID userId) {
        CatalogProduct known = other == null ? null : other.product();
        DataEntryLine line = invoice == null ? null : invoice.line();
        String source = sourceName(text, request, line, known);
        List<SuggestionRequest.Example> examples = invoice == null ? List.of() : invoice.lines().stream()
                .map(DataEntryService.InvoiceLine::row)
                .filter(row -> row.product() != null && notBlank(row.invoiceName()) && notBlank(row.product().name()))
                .limit(EXAMPLES).map(row -> new SuggestionRequest.Example(row.invoiceName(), row.product().name(),
                        row.product().brand())).toList();
        SuggestionRequest asked = new SuggestionRequest(invoice == null ? null : invoice.invoice().id(),
                invoice == null ? null : invoice.invoice().sellerNip(),
                invoice == null ? null : invoice.invoice().sellerName(), examples,
                List.of(new SuggestionRequest.Item("1", ean, source,
                        request.weighed() ? Measure.KG : line == null ? null : line.invoiceUnit(),
                        line == null ? null : line.quantity(), line == null ? null : line.unitNet())));
        SuggestionResponse response = suggestions.suggest(storeId, asked, userId);
        // Model czasem nie odpowie: jeszcze raz, jak przy fakturze dostawy.
        if (!response.modelUsed() && entryAssistant.available()) {
            response = suggestions.suggest(storeId, asked, userId);
        }
        SuggestionResponse.Suggestion answer = response.items().getFirst();

        // Towar na wagę sprzedaje się na kilogramy, bez względu na miarę z opakowania.
        Measure measure = request.weighed() ? null : Measure.of(answer.unit(), answer.netContent());
        String brand = Stream.of(answer.brand(), request.brand(), known == null ? null : known.brand())
                .filter(found -> found != null && !found.isBlank()).findFirst().orElse(null);
        // Bez AI nazwa z faktury albo z opakowania, oczyszczona tak samo (bez marki i kaucji, miara na końcu).
        String name = answer.name() != null ? answer.name()
                : ArticleName.clean(source, brand, measure == null ? Measure.piece() : measure);
        List<SuggestionResponse.Proposal> proposals = new ArrayList<>(
                answer.proposals() == null ? List.of() : answer.proposals());
        if (known != null && subfamilyExists(storeId, known.subfamilyCode())
                && proposals.stream().noneMatch(proposal -> proposal.code().equals(known.subfamilyCode()))) {
            proposals.add(new SuggestionResponse.Proposal(known.subfamilyCode(),
                    List.of(SuggestionResponse.Source.NAMES)));
        }
        return new Description(name, brand,
                request.weighed() ? Measure.KG : measure == null ? Measure.PIECE : measure.unit(),
                measure == null ? BigDecimal.ONE : measure.netContent(), answer.subfamilyCode(), proposals,
                request.deposit() || ArticleName.mentionsDeposit(text) || answer.deposit(), answer.name() != null,
                source);
    }

    private static boolean notBlank(String text) {
        return text != null && !text.isBlank();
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
                List<DataEntryService.InvoiceLine> lines = dataEntry.invoiceLines(storeId, item.id());
                DataEntryService.InvoiceLine line = lines.stream()
                        .filter(found -> found.source() == null || !found.source().deposit())
                        .filter(found -> found.row().ean() != null && key(found.row().ean()).equals(key))
                        .findFirst().orElse(null);
                if (line != null) {
                    return new InvoiceMatch(invoices.summary(storeId, item.id()), line, lines, false);
                }
            }
        } catch (ApiException e) {
            log.info("Nowy artykuł {} bez danych z faktury: {}", ean, e.getMessage());
        }
        return null;
    }

    /**
     * Pozycja faktury bez kodu: wielu dostawców nie podaje EAN-ów. Z najnowszych faktur z marką albo nazwą towaru model
     * wybiera tę samą pozycję (jak „Nowy EAN istniejącego towaru” w przyjęciu dostaw) albo żadną.
     */
    private InvoiceMatch invoiceByName(UUID storeId, UUID userId, String ean, String text,
            NewArticleDraftRequest request) {
        if (!entryAssistant.available()) {
            return null;
        }
        String brand = request.brand() == null ? "" : request.brand().strip();
        String word = Stream.of(request.name().split("[^\\p{L}]+")).filter(part -> part.length() >= 3)
                .max(java.util.Comparator.comparingInt(String::length))
                .map(part -> part.substring(0, Math.min(WORD_START, part.length()))).orElse("");
        List<String> queries = Stream.of((brand + " " + word).strip(), brand, word).filter(query -> query.length() >= 3)
                .distinct().toList();
        try {
            for (String query : queries) {
                List<InvoiceMatch> lines = linesWithoutArticle(storeId, userId, query);
                if (lines.isEmpty()) {
                    continue;
                }
                List<DeliveryEntryAssistant.Candidate> candidates = new ArrayList<>();
                for (int i = 0; i < lines.size(); i++) {
                    candidates.add(new DeliveryEntryAssistant.Candidate(String.valueOf(i),
                            lines.get(i).line().invoiceName(), null, lines.get(i).line().unitNet()));
                }
                String picked = entryAssistant.sameProducts(List.of(new DeliveryEntryAssistant.LinkQuestion(1, text, ean,
                        null, null, candidates))).get(1);
                return picked == null ? null : lines.get(Integer.parseInt(picked));
            }
        } catch (RuntimeException e) {
            log.warn("Nowy artykuł „{}” bez faktury po nazwie", text, e);
        }
        return null;
    }

    /** Pozycje bez artykułu i bez własnego EAN-u z najnowszych faktur pasujących do hasła, każda nazwa raz. */
    private List<InvoiceMatch> linesWithoutArticle(UUID storeId, UUID userId, String query) {
        List<InvoiceMatch> result = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (PromotionInvoices.Item item : invoiceSearch.search(storeId, userId, query).invoices().stream()
                .limit(INVOICES_BY_NAME).toList()) {
            List<DataEntryService.InvoiceLine> lines = dataEntry.invoiceLines(storeId, item.id());
            KsefInvoiceSummary summary = invoices.summary(storeId, item.id());
            for (DataEntryService.InvoiceLine line : lines) {
                DataEntryLine row = line.row();
                if (row.product() == null && !officialCode(row.ean()) && notBlank(row.invoiceName())
                        && row.unitNet() != null && row.unitNet().signum() > 0
                        && (line.source() == null || !line.source().deposit()) && result.size() < LINES_BY_NAME
                        && names.add(Measure.plain(row.invoiceName()))) {
                    result.add(new InvoiceMatch(summary, line, lines, true));
                }
            }
        }
        return result;
    }

    /** Marka, której nie ma w słowach osoby, na fakturze ani w innym sklepie: model wziął ją z podobnych artykułów. */
    private static boolean guessedBrand(String brand, String text, InvoiceMatch invoice, OtherStore other) {
        if (brand == null || letters(brand).isEmpty()) {
            return false;
        }
        return Stream.of(text, invoice == null ? null : invoice.line().invoiceName(),
                        other == null ? null : other.product().brand())
                .filter(Objects::nonNull).noneMatch(known -> letters(known).contains(letters(brand)));
    }

    /** Same litery i cyfry bez znaków diakrytycznych, żeby „Piątnica” i „PIATNICA” były tym samym. */
    private static String letters(String value) {
        return java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(java.util.Locale.ROOT).replace('ł', 'l').replaceAll("[^a-z0-9]", "");
    }

    /** Poprawny kod z opakowania; błędny kod z faktury nie wskazuje towaru, tak jak jego brak. */
    private static boolean officialCode(String ean) {
        try {
            return packageCode(ean) != null;
        } catch (ApiException e) {
            return false;
        }
    }

    private OtherStore otherStore(UUID storeId, AppUserPrincipal principal, String ean) {
        for (StoreSummary store : queries.otherStores(principal.getId(), storeId)) {
            CatalogProduct product = dataEntry.lookup(store.id(), List.of(ean)).stream()
                    .filter(found -> !found.draft() && found.inLastReport()).findFirst().orElse(null);
            if (product != null) {
                AppUserPrincipal there = principal.forStore(store.id());
                return new OtherStore(store, product, there.isOwner() || Access.ARTICLE_STATS_CATEGORIES.stream().anyMatch(there::has));
            }
        }
        return null;
    }

    private boolean subfamilyExists(UUID storeId, String code) {
        return code != null && code.length() == 6
                && !nomenclatures.findByStoreIdAndCodeIn(storeId, List.of(code)).isEmpty();
    }

    /** Dostawca z NIP-em sprzedawcy; baza ma ich kilku, a jej refaktury idą na 16538. */
    private Supplier supplierOf(UUID storeId, String nip) {
        List<Supplier> found = nip == null ? List.of() : suppliers.findByNip(storeId, nip.replaceAll("\\D", "")).stream()
                .filter(supplier -> supplier.getCode() != null).toList();
        return found.stream().filter(supplier -> BASE_REBILL_CODE.equals(key(supplier.getCode()))).findFirst()
                .orElse(found.isEmpty() ? null : found.getFirst());
    }

    /** Ostatni dostawca tego towaru w innym sklepie osoby, znaleziony u nas po NIP-ie albo nazwie. */
    private Supplier supplierFrom(UUID storeId, OtherStore other) {
        if (other.product().itm8() == null) {
            return null;
        }
        UUID there = other.store().id();
        return documentLines.findLastArticleSuppliers(there, other.product().itm8(), 1).stream().findFirst()
                .map(last -> {
                    String nip = suppliers.findImported(there).stream()
                            .filter(supplier -> key(supplier.getCode()).equals(key(last.getSupplierCode())))
                            .map(Supplier::getNip).filter(NewArticleDraftService::notBlank).findFirst().orElse(null);
                    Supplier own = supplierOf(storeId, nip);
                    return own != null ? own : supplierNamed(storeId, last.getSupplierName());
                }).orElse(null);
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
