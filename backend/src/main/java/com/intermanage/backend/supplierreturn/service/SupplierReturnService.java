package com.intermanage.backend.supplierreturn.service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.collector.component.CollectorListPdf;
import com.intermanage.backend.collector.dto.CollectorListDetails;
import com.intermanage.backend.collector.entity.CollectorListOutput;
import com.intermanage.backend.collector.service.CollectorListService;
import com.intermanage.backend.common.component.XlsxWriter;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.component.DeliveryInvoiceMatch;
import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.document.entity.DocumentKsefInvoice;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.document.repository.DocumentKsefInvoiceRepository;
import com.intermanage.backend.document.repository.DocumentRepository;
import com.intermanage.backend.document.service.DeliveryCorrectionService;
import com.intermanage.backend.document.service.DocumentKsefLinkService;
import com.intermanage.backend.ksef.component.KsefInvoiceReader;
import com.intermanage.backend.ksef.entity.KsefInvoice;
import com.intermanage.backend.ksef.repository.KsefConnectionRepository;
import com.intermanage.backend.ksef.repository.KsefInvoiceRepository;
import com.intermanage.backend.ksef.service.KsefInvoiceService;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.repository.SupplierRepository;
import com.intermanage.backend.supplier.service.SupplierNipChangeService;
import com.intermanage.backend.supplierreturn.component.CorrectionPositions;
import com.intermanage.backend.supplierreturn.dto.SupplierReturnDtos;
import com.intermanage.backend.supplierreturn.entity.SupplierReturn;
import com.intermanage.backend.supplierreturn.entity.SupplierReturnDocument;
import com.intermanage.backend.supplierreturn.entity.SupplierReturnEvent;
import com.intermanage.backend.supplierreturn.entity.SupplierReturnInvoice;
import com.intermanage.backend.supplierreturn.entity.SupplierReturnInvoiceLine;
import com.intermanage.backend.supplierreturn.entity.SupplierReturnLine;
import com.intermanage.backend.supplierreturn.entity.SupplierReturnStatus;
import com.intermanage.backend.supplierreturn.repository.SupplierReturnDocumentRepository;
import com.intermanage.backend.supplierreturn.repository.SupplierReturnEventRepository;
import com.intermanage.backend.supplierreturn.repository.SupplierReturnInvoiceLineRepository;
import com.intermanage.backend.supplierreturn.repository.SupplierReturnInvoiceRepository;
import com.intermanage.backend.supplierreturn.repository.SupplierReturnLineRepository;
import com.intermanage.backend.supplierreturn.repository.SupplierReturnRepository;

/**
 * Zwroty do dostawcy (Zakupy). Lista powstaje z list kolektora (protokół „Zwrot do dostawcy”) albo z tabeli Protokołów,
 * a potem prowadzi się ją statusami i dokumentami: bony dostawy, z którymi towar przyjechał (PZ, kilka, gdy artykuły
 * przyszły różnymi dostawami), bony korekt z raportu dokumentów (WZ albo PK, też kilka) i korekty z KSeF (też kilka,
 * gdy dostawca rozlicza zwrot kilkoma fakturami korygującymi). Przy każdym
 * dokumencie widać, które artykuły zwrotu na nim są.
 *
 * <p>Zwrot rozlicza korekta z KSeF, bo to ona potwierdza oddanie pieniędzy, a bon korekty powstaje na jej podstawie:
 * „Rozliczony korektą” dopiero, gdy każdy artykuł ma na korektach z KSeF całą ilość, wcześniej „Częściowo rozliczony”
 * ({@link #settlement}). Bony korekt liczą się tylko wtedy, gdy korekty z KSeF nie da się znaleźć (dostawca bez NIP-u
 * albo sklep bez połączenia z KSeF). Pierwszą korektę aplikacja podpina sama, gdy jedna wyraźnie najlepsza ma co
 * najmniej połowę artykułów, a kolejne, gdy mieszczą się w brakujących ilościach. Do podpiętej korekty dochodzą bony,
 * których dotyczy ({@link #attachRelated}). Wszystko zapisuje historia zwrotu.
 */
@Service
public class SupplierReturnService {

    private static final int LIST_LIMIT = 300;
    /** Otwartych zwrotów sprawdzanych przy każdym wejściu na listę (korekty przychodzą z importami dokumentów i KSeF). */
    private static final int AUTO_MATCH_LIMIT = 30;
    private static final Duration CORRECTION_BEFORE = Duration.ofDays(14);
    private static final Duration DELIVERY_BEFORE = Duration.ofDays(365);
    /** Najnowszych bonów na każdy artykuł zwrotu na liście do podpięcia. */
    private static final int DOCUMENTS_PER_ARTICLE = 20;
    private static final BigDecimal MAX_QUANTITY = new BigDecimal("99999");
    private static final ZoneId ZONE = ZoneId.of("Europe/Warsaw");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter MADE = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    private final SupplierReturnRepository returns;
    private final SupplierReturnLineRepository lines;
    private final SupplierReturnEventRepository events;
    private final SupplierReturnDocumentRepository attached;
    private final SupplierReturnInvoiceRepository attachedInvoices;
    private final CollectorListService collectorLists;
    private final DocumentRepository documents;
    private final KsefInvoiceRepository invoices;
    private final KsefInvoiceReader reader;
    private final SupplierRepository suppliers;
    private final StoreRepository stores;
    private final AppUserRepository users;
    private final SupplierReturnInvoiceLineRepository invoiceLines;
    private final SupplierNipChangeService nipChanges;
    private final KsefConnectionRepository ksefConnections;
    private final KsefInvoiceService ksefInvoices;
    private final DocumentKsefInvoiceRepository documentInvoices;
    private final DocumentKsefLinkService documentLinks;
    private final DeliveryCorrectionService deliveryCorrections;

    public SupplierReturnService(SupplierReturnRepository returns, SupplierReturnLineRepository lines,
            SupplierReturnEventRepository events, SupplierReturnDocumentRepository attached,
            SupplierReturnInvoiceRepository attachedInvoices, CollectorListService collectorLists,
            DocumentRepository documents, KsefInvoiceRepository invoices,
            KsefInvoiceReader reader, SupplierRepository suppliers, StoreRepository stores, AppUserRepository users,
            SupplierReturnInvoiceLineRepository invoiceLines, SupplierNipChangeService nipChanges,
            KsefConnectionRepository ksefConnections, KsefInvoiceService ksefInvoices,
            DocumentKsefInvoiceRepository documentInvoices, DocumentKsefLinkService documentLinks,
            DeliveryCorrectionService deliveryCorrections) {
        this.returns = returns;
        this.lines = lines;
        this.events = events;
        this.attached = attached;
        this.attachedInvoices = attachedInvoices;
        this.collectorLists = collectorLists;
        this.documents = documents;
        this.invoices = invoices;
        this.reader = reader;
        this.suppliers = suppliers;
        this.stores = stores;
        this.users = users;
        this.invoiceLines = invoiceLines;
        this.nipChanges = nipChanges;
        this.ksefConnections = ksefConnections;
        this.ksefInvoices = ksefInvoices;
        this.documentInvoices = documentInvoices;
        this.documentLinks = documentLinks;
        this.deliveryCorrections = deliveryCorrections;
    }

    // ---------------------------------------------------------------- lista

    /** Zwroty sklepu od najnowszego; otwarte bez korekty najpierw próbują podpiąć ją same. */
    @Transactional
    public List<SupplierReturnDtos.Summary> list(UUID storeId) {
        List<SupplierReturn> found = returns.findLatest(storeId, Limit.of(LIST_LIMIT));
        Map<UUID, List<SupplierReturnLine>> linesOf = linesOf(found);
        Map<UUID, Links> linksOf = linksOf(found.stream().map(SupplierReturn::getId).toList());
        Search search = new Search(storeId);
        found.stream().filter(this::needsRefresh).limit(AUTO_MATCH_LIMIT).forEach(item -> refresh(item,
                linesOf.getOrDefault(item.getId(), List.of()), linksOf.get(item.getId()), search));
        return found.stream().map(item -> summary(item, linesOf.getOrDefault(item.getId(), List.of()),
                linksOf.get(item.getId()))).toList();
    }

    @Transactional(readOnly = true)
    public long countOpen(UUID storeId) {
        return returns.countOpen(storeId);
    }

    @Transactional
    public SupplierReturnDtos.Details details(UUID storeId, UUID id) {
        SupplierReturn item = find(storeId, id);
        List<SupplierReturnLine> found = returns.findLines(List.of(id));
        Links linked = linksOf(item);
        Search search = new Search(storeId);
        if (needsRefresh(item)) {
            refresh(item, found, linked, search);
        }
        return details(item, found, linked, search);
    }

    // ---------------------------------------------------------------- tworzenie

    @Transactional
    public SupplierReturnDtos.Details fromCollector(UUID storeId, SupplierReturnDtos.FromCollectorRequest request,
            UUID actorId) {
        CollectorListDetails details = collectorLists.details(storeId, request.listIds());
        List<SupplierReturnDtos.Line> items = details.rows().stream().filter(row -> row.quantity().signum() > 0)
                .map(row -> new SupplierReturnDtos.Line(row.itm8(), row.ean(), row.name(), row.brand(), row.quantity()))
                .toList();
        SupplierReturnDtos.Details created = create(storeId, SupplierReturn.Source.COLLECTOR, items, null,
                request.note(), actorId);
        collectorLists.markSaved(storeId, CollectorListOutput.SUPPLIER_RETURN, request.listIds(),
                "Zwrot do dostawcy", actorId);
        return created;
    }

    @Transactional
    public SupplierReturnDtos.Details fromProtocols(UUID storeId, SupplierReturnDtos.FromProtocolsRequest request,
            UUID actorId) {
        return create(storeId, SupplierReturn.Source.PROTOCOLS, request.lines(), request.supplierId(), request.note(),
                actorId);
    }

    private SupplierReturnDtos.Details create(UUID storeId, SupplierReturn.Source source,
            List<SupplierReturnDtos.Line> items, UUID supplierId, String note, UUID actorId) {
        List<SupplierReturnDtos.Line> usable = items.stream().filter(line -> line.quantity().signum() > 0).toList();
        if (usable.isEmpty()) {
            throw ApiException.badRequest("Zwrot nie ma artykułów z ilością");
        }
        Supplier supplier = supplierId != null ? supplier(storeId, supplierId) : suggestSupplier(storeId, usable);
        AppUser actor = users.getReferenceById(actorId);
        SupplierReturn item = returns.saveAndFlush(new SupplierReturn(storeId, source, supplier, blank(note), actor));
        int position = 1;
        List<SupplierReturnLine> saved = new ArrayList<>();
        for (SupplierReturnDtos.Line line : usable) {
            saved.add(lines.save(new SupplierReturnLine(item.getId(), position++, blank(line.itm8()),
                    blank(line.ean()), cut(line.name(), 200), line.brand() == null ? null : cut(line.brand(), 100),
                    line.quantity())));
        }
        event(item, "CREATED", (source == SupplierReturn.Source.COLLECTOR ? "Z kolektora" : "Z Protokołów")
                + ", artykułów: " + saved.size()
                + (supplier != null && supplierId == null ? ", dostawca z ostatnich dostaw: " + supplier.getName() : ""),
                actor);
        Links linked = new Links(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        Search search = new Search(storeId);
        autoMatch(item, saved, linked, search);
        return details(item, saved, linked, search);
    }

    /** Dostawca, od którego ostatnio przyjechała większość artykułów zwrotu (z przyjęć PZ). */
    private Supplier suggestSupplier(UUID storeId, List<SupplierReturnDtos.Line> items) {
        List<String> itm8s = items.stream().map(SupplierReturnDtos.Line::itm8).filter(itm8 -> itm8 != null
                && !itm8.isBlank()).distinct().toList();
        if (itm8s.isEmpty()) {
            return null;
        }
        return returns.findMostCommonLastSupplier(storeId, itm8s).stream().findFirst()
                .flatMap(code -> returns.findSupplierByCode(storeId, code).stream().findFirst())
                .flatMap(id -> suppliers.findInStore(storeId, id)).orElse(null);
    }

    // ---------------------------------------------------------------- zmiany

    @Transactional
    public SupplierReturnDtos.Details setStatus(UUID storeId, UUID id, SupplierReturnDtos.StatusRequest request,
            UUID actorId) {
        SupplierReturn item = find(storeId, id);
        if (item.getStatus() != request.status()) {
            String comment = blank(request.comment());
            event(item, "STATUS", item.getStatus().label() + " → " + request.status().label()
                    + (comment == null ? "" : ": " + comment), users.getReferenceById(actorId));
            item.setStatus(request.status());
        }
        return details(item);
    }

    @Transactional
    public SupplierReturnDtos.Details setSupplier(UUID storeId, UUID id, SupplierReturnDtos.SupplierRequest request,
            UUID actorId) {
        SupplierReturn item = find(storeId, id);
        Supplier supplier = request.supplierId() == null ? null : supplier(storeId, request.supplierId());
        item.setSupplier(supplier);
        event(item, "SUPPLIER", supplier == null ? "Bez dostawcy" : "Dostawca: " + supplier.getName(),
                users.getReferenceById(actorId));
        return details(item);
    }

    @Transactional
    public SupplierReturnDtos.Details setNote(UUID storeId, UUID id, SupplierReturnDtos.NoteRequest request) {
        SupplierReturn item = find(storeId, id);
        item.setNote(blank(request.note()));
        return details(item);
    }

    /** Poprawia ilość do oddania; 0 = artykułu nie oddajemy (zostaje na liście, da się przywrócić). */
    @Transactional
    public SupplierReturnDtos.Details setQuantity(UUID storeId, UUID id, UUID lineId,
            SupplierReturnDtos.QuantityRequest request, UUID actorId) {
        SupplierReturn item = find(storeId, id);
        List<SupplierReturnLine> found = returns.findLines(List.of(id));
        SupplierReturnLine line = found.stream().filter(candidate -> candidate.getId().equals(lineId)).findFirst()
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono artykułu zwrotu"));
        BigDecimal quantity = quantity(request.quantity());
        Links linked = linksOf(item);
        Search search = new Search(storeId);
        if (line.getQuantity().compareTo(quantity) != 0) {
            AppUser actor = users.getReferenceById(actorId);
            event(item, "QUANTITY", line.getName() + ": " + plain(line.getQuantity()) + " → "
                    + (quantity.signum() == 0 ? "nie oddajemy" : plain(quantity)), actor);
            line.setQuantity(quantity);
            item.touch();
            evaluate(item, settlement(item, found, linked, search), linked, actor);
        }
        return details(item, found, linked, search);
    }

    private static BigDecimal quantity(BigDecimal value) {
        if (value.signum() < 0 || value.compareTo(MAX_QUANTITY) > 0 || value.stripTrailingZeros().scale() > 3) {
            throw ApiException.badRequest("Podaj ilość od 0 do 99999, najwyżej 3 miejsca po przecinku");
        }
        return value;
    }

    /**
     * Podpina bon: bon dostawy (PZ), z którą przyjechała część towaru (bez dostawcy zwrot bierze dostawcę z bonu), albo
     * bon korekty (WZ, PK). Bonów może być kilka; bon korekty tylko przy jednym zwrocie. Z bonem korekty dochodzi
     * korekta z KSeF i bony dostaw, których dotyczy ({@link #attachRelated}).
     */
    @Transactional
    public SupplierReturnDtos.Details attach(UUID storeId, UUID id, SupplierReturnDtos.AttachRequest request,
            UUID actorId) {
        SupplierReturn item = find(storeId, id);
        if (request.id() == null) {
            throw ApiException.badRequest("Wybierz bon");
        }
        List<SupplierReturnLine> found = returns.findLines(List.of(id));
        Links linked = linksOf(item);
        Search search = new Search(storeId);
        if (linked.hasDocument(request.id())) {
            return details(item, found, linked, search);
        }
        Document document = document(storeId, request.id(), Set.of(DocumentType.PZ, DocumentType.WZ,
                DocumentType.PK));
        AppUser actor = users.getReferenceById(actorId);
        if (document.getType() == DocumentType.PZ) {
            link(item, document, SupplierReturnDocument.Role.DELIVERY, actor, linked);
            event(item, "DELIVERY", "Bon dostawy " + bon(document), actor);
            if (item.getSupplier() == null) {
                supplierOf(storeId, document).ifPresent(supplier -> {
                    item.setSupplier(supplier);
                    event(item, "SUPPLIER", "Dostawca z bonu: " + supplier.getName(), null);
                });
            }
        } else {
            if (attached.findTakenCorrections(storeId, id).contains(request.id())) {
                throw ApiException.conflict("Ten bon korekty jest już przy innym zwrocie");
            }
            link(item, document, SupplierReturnDocument.Role.CORRECTION, actor, linked);
            event(item, "CORRECTION", "Bon korekty " + bon(document), actor);
            attachRelated(item, found, linked);
            evaluate(item, settlement(item, found, linked, search), linked, actor);
        }
        return details(item, found, linked, search);
    }

    /** Odpina bon (znacznik); wpis w historii, a w aplikacji toast „Przywróć”, który podpina go z powrotem. */
    @Transactional
    public SupplierReturnDtos.Details detach(UUID storeId, UUID id, UUID documentId, UUID actorId) {
        SupplierReturn item = find(storeId, id);
        List<SupplierReturnLine> found = returns.findLines(List.of(id));
        Links linked = linksOf(item);
        Search search = new Search(storeId);
        linked.documents().stream().filter(link -> link.getDocument().getId().equals(documentId)).findFirst()
                .ifPresent(link -> {
                    AppUser actor = users.getReferenceById(actorId);
                    boolean delivery = link.getRole() == SupplierReturnDocument.Role.DELIVERY;
                    event(item, delivery ? "DELIVERY_REMOVED" : "CORRECTION_REMOVED",
                            (delivery ? "Odpięto bon dostawy " : "Odpięto bon korekty ") + bon(link.getDocument()),
                            actor);
                    link.remove(actor);
                    linked.documents().remove(link);
                    item.touch();
                    if (!delivery) {
                        evaluate(item, settlement(item, found, linked, search), linked, actor);
                    }
                });
        return details(item, found, linked, search);
    }

    private void link(SupplierReturn item, Document document, SupplierReturnDocument.Role role, AppUser actor,
            Links linked) {
        SupplierReturnDocument link = attached.findByReturnIdAndDocumentId(item.getId(), document.getId())
                .map(removed -> {
                    removed.restore(actor);
                    return removed;
                }).orElseGet(() -> attached.save(new SupplierReturnDocument(item.getId(), document, role, actor)));
        linked.documents().add(link);
        item.touch();
    }

    /**
     * Podpina korektę z KSeF, która rozlicza zwrot w ilościach, jakie na niej są. Korekt może być kilka; każda tylko
     * przy jednym zwrocie. Dochodzi jej bon korekty i bony dostaw, których dotyczy ({@link #attachRelated}).
     */
    @Transactional
    public SupplierReturnDtos.Details attachInvoice(UUID storeId, UUID id, SupplierReturnDtos.AttachRequest request,
            UUID actorId) {
        SupplierReturn item = find(storeId, id);
        if (request.id() == null) {
            throw ApiException.badRequest("Wybierz korektę");
        }
        List<SupplierReturnLine> found = returns.findLines(List.of(id));
        Links linked = linksOf(item);
        Search search = new Search(storeId);
        if (linked.hasInvoice(request.id())) {
            return details(item, found, linked, search);
        }
        if (attachedInvoices.findTaken(storeId, id).contains(request.id())) {
            throw ApiException.conflict("Ta korekta jest już przy innym zwrocie");
        }
        Store store = store(storeId);
        KsefInvoice invoice = invoices.findById(request.id())
                .filter(candidate -> candidate.isCorrection() && store.getNip() != null
                        && store.getNip().equals(candidate.getNip()))
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono korekty z KSeF"));
        AppUser actor = users.getReferenceById(actorId);
        linkInvoice(item, invoice, actor, linked);
        event(item, "INVOICE", "Korekta z KSeF " + invoice.getInvoiceNumber(), actor);
        attachRelated(item, found, linked);
        evaluate(item, settlement(item, found, linked, search), linked, actor);
        return details(item, found, linked, search);
    }

    /** Odpina korektę z KSeF (znacznik); wpis w historii, a w aplikacji toast „Przywróć”. */
    @Transactional
    public SupplierReturnDtos.Details detachInvoice(UUID storeId, UUID id, UUID invoiceId, UUID actorId) {
        SupplierReturn item = find(storeId, id);
        List<SupplierReturnLine> found = returns.findLines(List.of(id));
        Links linked = linksOf(item);
        Search search = new Search(storeId);
        linked.invoices().stream().filter(link -> link.getInvoice().getId().equals(invoiceId)).findFirst()
                .ifPresent(link -> {
                    AppUser actor = users.getReferenceById(actorId);
                    event(item, "INVOICE_REMOVED", "Odpięto korektę " + link.getInvoice().getInvoiceNumber(), actor);
                    link.remove(actor);
                    linked.invoices().remove(link);
                    item.touch();
                    evaluate(item, settlement(item, found, linked, search), linked, actor);
                });
        return details(item, found, linked, search);
    }

    private void linkInvoice(SupplierReturn item, KsefInvoice invoice, AppUser actor, Links linked) {
        SupplierReturnInvoice link = attachedInvoices.findByReturnIdAndInvoiceId(item.getId(), invoice.getId())
                .map(removed -> {
                    removed.restore(actor);
                    return removed;
                }).orElseGet(() -> attachedInvoices.save(new SupplierReturnInvoice(item.getId(), invoice, actor)));
        linked.invoices().add(link);
        item.touch();
    }

    // ---------------------------------------------------------------- pozycje korekty połączone ręcznie

    /** Pozycje podpiętej korekty z KSeF z artykułem zwrotu, do którego trafiają; XML bez kopii w bazie pobiera z KSeF. */
    @Transactional(noRollbackFor = ApiException.class)
    public List<SupplierReturnDtos.InvoicePosition> positions(UUID storeId, UUID id, UUID invoiceId) {
        SupplierReturn item = find(storeId, id);
        Links linked = linksOf(item);
        List<SupplierReturnLine> found = returns.findLines(List.of(id));
        Map<String, SupplierReturnInvoiceLine> manual = linked.manual(invoiceId);
        return attachedPositions(storeId, linked, invoiceId).stream().map(position -> {
            SupplierReturnInvoiceLine link = manual.get(position.key());
            List<Integer> targets = targets(position, found, link);
            return new SupplierReturnDtos.InvoicePosition(position.key(), position.name(), position.code(),
                    position.returned(), position.price(),
                    targets.isEmpty() ? null : found.get(targets.getFirst()).getId(), link != null,
                    link == null ? null : link.getQuantity());
        }).toList();
    }

    /**
     * Łączy pozycję korekty z artykułem zwrotu (dostawca podał inny kod albo żadnego), z ilością, gdy tej z faktury nie
     * ma albo jest w innej jednostce. Bez artykułu połączenie znika.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public SupplierReturnDtos.Details linkPosition(UUID storeId, UUID id, UUID invoiceId,
            SupplierReturnDtos.PositionRequest request, UUID actorId) {
        SupplierReturn item = find(storeId, id);
        Links linked = linksOf(item);
        List<SupplierReturnLine> found = returns.findLines(List.of(id));
        CorrectionPositions.Position position = attachedPositions(storeId, linked, invoiceId).stream()
                .filter(candidate -> candidate.key().equals(request.key())).findFirst()
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono pozycji korekty"));
        SupplierReturnLine line = request.lineId() == null ? null : found.stream()
                .filter(candidate -> candidate.getId().equals(request.lineId()) && candidate.active()).findFirst()
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono artykułu zwrotu"));
        BigDecimal quantity = line == null || request.quantity() == null ? null : quantity(request.quantity());
        if (line != null && quantity == null && position.returned() == null) {
            throw ApiException.badRequest("Korekta nie podaje ilości tej pozycji, wpisz ją");
        }
        AppUser actor = users.getReferenceById(actorId);
        String number = linked.invoices().stream().map(SupplierReturnInvoice::getInvoice)
                .filter(invoice -> invoice.getId().equals(invoiceId)).findFirst().orElseThrow().getInvoiceNumber();
        SupplierReturnInvoiceLine previous = linked.manual(invoiceId).get(position.key());
        if (previous != null) {
            previous.remove(actor);
            linked.manual().remove(previous);
            // Indeks pilnuje jednego czynnego połączenia pozycji, więc znacznik musi wejść przed nowym wpisem.
            invoiceLines.flush();
        }
        if (line != null) {
            linked.manual().add(invoiceLines.save(new SupplierReturnInvoiceLine(id, invoiceId, line.getId(),
                    position.key(), quantity, actor)));
        }
        if (line != null || previous != null) {
            event(item, "POSITION", cut("„" + position.name() + "” z korekty " + number, 250)
                    + (line == null ? ": rozłączono" : " = " + line.getName()
                            + (quantity == null ? "" : ", ilość " + plain(quantity))), actor);
            item.touch();
        }
        Search search = new Search(storeId);
        evaluate(item, settlement(item, found, linked, search), linked, actor);
        return details(item, found, linked, search);
    }

    private List<CorrectionPositions.Position> attachedPositions(UUID storeId, Links linked, UUID invoiceId) {
        if (!linked.hasInvoice(invoiceId)) {
            throw ApiException.notFound("Ta korekta nie jest podpięta do zwrotu");
        }
        byte[] xml = returns.findInvoiceXml(invoiceId).stream().findFirst()
                .orElseGet(() -> ksefInvoices.xml(storeId, invoiceId).content());
        List<CorrectionPositions.Position> positions = read(xml);
        if (positions == null) {
            throw ApiException.badRequest("Nie udało się odczytać pozycji korekty");
        }
        return positions;
    }

    @Transactional
    public void remove(UUID storeId, UUID id, UUID actorId) {
        SupplierReturn item = find(storeId, id);
        item.markDeleted(users.getReferenceById(actorId));
    }

    @Transactional
    public void restore(UUID storeId, UUID id) {
        returns.findById(id).filter(found -> found.getStoreId().equals(storeId) && found.getDeletedAt() != null)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono zwrotu"))
                .restore();
    }

    // ---------------------------------------------------------------- kandydaci i automat

    /**
     * Bony dostawy, bony korekt i korekty z KSeF do podpięcia. Przy każdym: które artykuły zwrotu na nim są i czy jest
     * już podpięty; podpięte bony są na liście zawsze (także starsze), żeby dało się je odpiąć.
     */
    @Transactional(readOnly = true)
    public SupplierReturnDtos.Candidates candidates(UUID storeId, UUID id) {
        SupplierReturn item = find(storeId, id);
        List<SupplierReturnLine> found = returns.findLines(List.of(id));
        Links links = linksOf(item);
        Search search = new Search(storeId);
        List<SupplierReturnDocument> linked = links.documents();
        Set<UUID> linkedIds = linked.stream().map(link -> link.getDocument().getId()).collect(Collectors.toSet());
        List<String> supplierCodes = search.codesOf(item.getSupplier());
        LocalDateTime created = LocalDateTime.ofInstant(item.getCreatedAt(), ZONE);
        List<SupplierReturnDtos.DocumentRef> deliveries = new ArrayList<>(documentCandidates(storeId,
                List.of(DocumentType.PZ), created.minus(DELIVERY_BEFORE), supplierCodes, codes(found)).stream()
                .map(SupplierReturnService::ref).toList());
        Set<UUID> taken = new HashSet<>(attached.findTakenCorrections(storeId, id));
        List<SupplierReturnDtos.DocumentRef> corrections = new ArrayList<>(correctionCandidates(item, codes(found), search)
                .stream().filter(candidate -> !taken.contains(candidate.getId()))
                .map(SupplierReturnService::ref).toList());
        for (SupplierReturnDocument link : linked) {
            List<SupplierReturnDtos.DocumentRef> target = link.getRole() == SupplierReturnDocument.Role.DELIVERY
                    ? deliveries : corrections;
            if (target.stream().noneMatch(ref -> ref.id().equals(link.getDocument().getId()))) {
                target.add(ref(link.getDocument()));
            }
        }
        Map<UUID, List<SupplierReturnDtos.RowAmount>> rows = matchedAmounts(found,
                Stream.concat(deliveries.stream(), corrections.stream()).map(SupplierReturnDtos.DocumentRef::id)
                        .toList());
        Set<UUID> invoiceIds = links.invoices().stream().map(link -> link.getInvoice().getId())
                .collect(Collectors.toSet());
        Set<UUID> takenInvoices = new HashSet<>(attachedInvoices.findTaken(storeId, id));
        List<SupplierReturnRepository.InvoiceCandidate> free = invoiceCandidates(item, search).stream()
                .filter(candidate -> !takenInvoices.contains(candidate.getId())).toList();
        search.load(Stream.concat(free.stream().map(SupplierReturnRepository.InvoiceCandidate::getId),
                invoiceIds.stream()).toList());
        List<SupplierReturnDtos.InvoiceCandidate> invoiceList = new ArrayList<>(free.stream()
                .map(candidate -> invoiceCandidate(new SupplierReturnDtos.InvoiceRef(candidate.getId(),
                        candidate.getInvoiceNumber(), candidate.getIssueDate(), candidate.getNetAmount()), found, links,
                        search)).toList());
        for (SupplierReturnInvoice link : links.invoices()) {
            if (invoiceList.stream().noneMatch(candidate -> candidate.invoice().id()
                    .equals(link.getInvoice().getId()))) {
                invoiceList.add(invoiceCandidate(ref(link.getInvoice()), found, links, search));
            }
        }
        invoiceList = invoiceList.stream().sorted((a, b) -> Long.compare(b.common() == null ? -1 : b.common(),
                        a.common() == null ? -1 : a.common()))
                .toList();
        List<SupplierReturnDtos.CandidateLine> lineList = new ArrayList<>();
        for (int index = 0; index < found.size(); index++) {
            SupplierReturnLine line = found.get(index);
            if (!line.active()) {
                continue;
            }
            lineList.add(new SupplierReturnDtos.CandidateLine(index, line.getItm8(), line.getEan(), line.getName(),
                    line.getQuantity()));
        }
        return new SupplierReturnDtos.Candidates(lineList.size(), lineList, candidates(deliveries, rows, linkedIds),
                candidates(corrections, rows, linkedIds), invoiceList);
    }

    private SupplierReturnDtos.InvoiceCandidate invoiceCandidate(SupplierReturnDtos.InvoiceRef invoice,
            List<SupplierReturnLine> found, Links links, Search search) {
        List<SupplierReturnDtos.RowAmount> matched = invoiceAmounts(search.positions(invoice.id()), found,
                links.manual(invoice.id()), new BigDecimal[found.size()]);
        return new SupplierReturnDtos.InvoiceCandidate(invoice, matched == null ? null : (long) matched.size(),
                matched == null ? List.of() : matched.stream().map(SupplierReturnDtos.RowAmount::row).toList(),
                matched == null ? List.of() : matched, links.hasInvoice(invoice.id()));
    }

    /** Najpierw z największą liczbą artykułów zwrotu, potem najnowsze. */
    private static List<SupplierReturnDtos.DocumentCandidate> candidates(List<SupplierReturnDtos.DocumentRef> refs,
            Map<UUID, List<SupplierReturnDtos.RowAmount>> rows, Set<UUID> linkedIds) {
        return refs.stream().map(ref -> {
            List<SupplierReturnDtos.RowAmount> matched = rows.getOrDefault(ref.id(), List.of());
            return new SupplierReturnDtos.DocumentCandidate(ref, matched.size(),
                    matched.stream().map(SupplierReturnDtos.RowAmount::row).toList(), matched,
                    linkedIds.contains(ref.id()));
        }).sorted(Comparator.comparingLong(SupplierReturnDtos.DocumentCandidate::common).reversed()
                .thenComparing(candidate -> candidate.document().documentDate(),
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
    }

    /**
     * Artykuły zwrotu na dokumentach (ten sam ITM8 albo EAN bez zer wiodących) z sumą ilości pozycji i ceną zakupu
     * pierwszej z nich, w kolejności wierszy zwrotu.
     */
    private Map<UUID, List<SupplierReturnDtos.RowAmount>> matchedAmounts(List<SupplierReturnLine> found,
            Collection<UUID> documentIds) {
        if (found.isEmpty() || documentIds.isEmpty()) {
            return Map.of();
        }
        Codes codes = codes(found);
        Map<UUID, List<SupplierReturnRepository.DocumentArticle>> byDocument = returns.findDocumentArticles(
                documentIds, codes.itm8s(), codes.eans()).stream()
                .collect(Collectors.groupingBy(SupplierReturnRepository.DocumentArticle::getDocumentId));
        Map<UUID, List<SupplierReturnDtos.RowAmount>> result = new HashMap<>();
        for (UUID documentId : documentIds) {
            List<SupplierReturnRepository.DocumentArticle> articles = byDocument.getOrDefault(documentId, List.of());
            List<SupplierReturnDtos.RowAmount> rows = new ArrayList<>();
            for (int index = 0; index < found.size(); index++) {
                SupplierReturnLine line = found.get(index);
                if (!line.active()) {
                    continue;
                }
                String ean = strippedEan(line.getEan());
                BigDecimal quantity = null;
                BigDecimal price = null;
                boolean matched = false;
                for (SupplierReturnRepository.DocumentArticle article : articles) {
                    boolean same = (line.getItm8() != null && line.getItm8().equals(article.getItm8()))
                            || (ean != null && ean.equals(article.getEan()));
                    if (same) {
                        matched = true;
                        quantity = add(quantity, article.getQuantity());
                        price = price != null ? price : article.getPurchasePrice();
                    }
                }
                if (matched) {
                    rows.add(new SupplierReturnDtos.RowAmount(index, quantity, price));
                }
            }
            result.put(documentId, rows);
        }
        return result;
    }

    /**
     * Artykuły zwrotu na korekcie z KSeF (pozycja połączona ręcznie albo z EAN-em w GTIN lub indeksie), z ilością ze
     * znakiem jak na bonie korekty (zwrot na minus) i ceną netto; {@code null}, gdy XML-a nie ma albo się nie czyta.
     * {@code assigned}: ile ilości wierszy zajęły już korekty (ten sam artykuł w kilku wierszach zwrotu dostaje ilość
     * po kolei, a nie w każdym całą).
     */
    private static List<SupplierReturnDtos.RowAmount> invoiceAmounts(List<CorrectionPositions.Position> positions,
            List<SupplierReturnLine> found, Map<String, SupplierReturnInvoiceLine> manual, BigDecimal[] assigned) {
        if (positions == null) {
            return null;
        }
        Map<Integer, SupplierReturnDtos.RowAmount> rows = new TreeMap<>();
        for (CorrectionPositions.Position position : positions) {
            SupplierReturnInvoiceLine link = manual.get(position.key());
            List<Integer> targets = targets(position, found, link);
            BigDecimal rest = link != null && link.getQuantity() != null ? link.getQuantity() : position.returned();
            for (int target = 0; target < targets.size(); target++) {
                int row = targets.get(target);
                BigDecimal taken = assigned[row] == null ? BigDecimal.ZERO : assigned[row];
                BigDecimal part = rest;
                if (rest != null && target < targets.size() - 1) {
                    part = rest.min(found.get(row).getQuantity().subtract(taken).max(BigDecimal.ZERO));
                }
                if (part != null) {
                    assigned[row] = taken.add(part);
                    rest = rest.subtract(part);
                }
                SupplierReturnDtos.RowAmount before = rows.get(row);
                rows.put(row, new SupplierReturnDtos.RowAmount(row,
                        add(before == null ? null : before.quantity(), part == null ? null : part.negate()),
                        before == null || before.price() == null ? position.price() : before.price()));
            }
        }
        return List.copyOf(rows.values());
    }

    /** Wiersze zwrotu, do których trafia pozycja korekty: połączony ręcznie albo z tym samym EAN-em. */
    private static List<Integer> targets(CorrectionPositions.Position position, List<SupplierReturnLine> found,
            SupplierReturnInvoiceLine link) {
        List<Integer> rows = new ArrayList<>();
        for (int index = 0; index < found.size(); index++) {
            SupplierReturnLine line = found.get(index);
            String ean = strippedEan(line.getEan());
            if (line.active() && (link != null ? line.getId().equals(link.getLineId())
                    : ean != null && position.codes().contains(ean))) {
                rows.add(index);
            }
        }
        return rows;
    }

    private List<CorrectionPositions.Position> read(byte[] xml) {
        try {
            return CorrectionPositions.of(reader.lineCodes(xml));
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static BigDecimal add(BigDecimal sum, BigDecimal value) {
        return value == null ? sum : sum == null ? value : sum.add(value);
    }

    private static String strippedEan(String ean) {
        return ean == null || ean.isBlank() ? null : ean.replaceFirst("^0+", "");
    }

    private boolean needsRefresh(SupplierReturn item) {
        return item.isRecheck() || item.getStatus().open();
    }

    /** Przy odczycie: nowe korekty i ich bony, a potem przeliczenie, gdy było na co czekać. */
    private void refresh(SupplierReturn item, List<SupplierReturnLine> found, Links linked, Search search) {
        if (item.getStatus().open()) {
            autoMatch(item, found, linked, search);
        }
        if (!item.isRecheck()) {
            return;
        }
        Settlement settlement = settlement(item, found, linked, search);
        // Rozliczony sprzed sprawdzania ilości wraca tylko wtedy, gdy z korekt widać, że czegoś brakuje.
        if (item.getStatus() == SupplierReturnStatus.CORRECTED && (settlement.unreadable()
                || settlement.rows().stream().allMatch(row -> !row.active()
                        || row.credited().max(row.onNotes()).compareTo(row.quantity()) >= 0))) {
            item.setRecheck(settlement.unreadable());
            return;
        }
        evaluate(item, settlement, linked, null);
    }

    private static boolean hasRole(List<SupplierReturnDocument> linked, SupplierReturnDocument.Role role) {
        return linked.stream().anyMatch(link -> link.getRole() == role);
    }

    /**
     * Automatyczne podpięcie bonów korekt i korekt z KSeF. Pierwsza: jedna wyraźnie najlepsza z co najmniej połową
     * artykułów zwrotu. Kolejne: takie, których wszystkie ilości mieszczą się w brakujących, a żadna inna korekta nie ma
     * tych samych artykułów. Na końcu dokumenty powiązane z podpiętymi ({@link #attachRelated}).
     */
    private void autoMatch(SupplierReturn item, List<SupplierReturnLine> found, Links linked, Search search) {
        long active = found.stream().filter(SupplierReturnLine::active).count();
        if (active == 0) {
            return;
        }
        boolean matched = attachRelated(item, found, linked);
        if (item.getSupplier() != null) {
            Settlement settlement = settlement(item, found, linked, search);
            List<Match> notes = List.of();
            if (settlement.rows().stream().anyMatch(row -> row.onNotes().compareTo(row.quantity()) < 0)) {
                Set<UUID> skipped = new HashSet<>(attached.findTakenCorrections(item.getStoreId(), item.getId()));
                skipped.addAll(attached.findRemoved(item.getId()));
                List<UUID> ids = correctionCandidates(item, codes(found), search).stream()
                        .map(SupplierReturnRepository.DocumentCandidate::getId)
                        .filter(id -> !skipped.contains(id) && !linked.hasDocument(id)).toList();
                Map<UUID, List<SupplierReturnDtos.RowAmount>> amounts = matchedAmounts(found, ids);
                notes = choose(ids.stream().map(id -> new Match(id, returned(amounts.get(id)))).toList(), active,
                        hasRole(linked.documents(), SupplierReturnDocument.Role.CORRECTION)
                                ? settlement.rows().stream().map(row -> row.quantity().subtract(row.onNotes())).toList()
                                : null);
            }
            for (Match match : notes) {
                Document document = documents.findById(match.id()).orElseThrow();
                link(item, document, SupplierReturnDocument.Role.CORRECTION, null, linked);
                event(item, "CORRECTION", "Bon korekty " + bon(document) + " podpięty automatycznie (wspólnych "
                        + "artykułów: " + match.rows().size() + " z " + active + ")", null);
                matched = true;
            }
            // Bon korekty mógł przynieść swoją korektę z KSeF, więc braki liczą się po nim.
            if (!notes.isEmpty()) {
                attachRelated(item, found, linked);
                settlement = settlement(item, found, linked, search);
            }
            List<Match> credits = List.of();
            if (settlement.rows().stream().anyMatch(row -> row.credited().compareTo(row.quantity()) < 0)) {
                Set<UUID> skipped = new HashSet<>(attachedInvoices.findTaken(item.getStoreId(), item.getId()));
                skipped.addAll(attachedInvoices.findRemoved(item.getId()));
                List<UUID> ids = invoiceCandidates(item, search).stream()
                        .map(SupplierReturnRepository.InvoiceCandidate::getId)
                        .filter(id -> !skipped.contains(id) && !linked.hasInvoice(id)).toList();
                search.load(ids);
                credits = choose(ids.stream().filter(id -> search.positions(id) != null)
                        .map(id -> new Match(id, returned(invoiceAmounts(search.positions(id), found, Map.of(),
                                new BigDecimal[found.size()])))).toList(), active,
                        linked.invoices().isEmpty() ? null : settlement.rows().stream()
                                .map(row -> row.quantity().subtract(row.credited())).toList());
            }
            for (Match match : credits) {
                KsefInvoice invoice = invoices.findById(match.id()).orElseThrow();
                linkInvoice(item, invoice, null, linked);
                event(item, "INVOICE", "Korekta z KSeF " + invoice.getInvoiceNumber()
                        + " podpięta automatycznie (wspólnych artykułów: " + match.rows().size() + " z " + active + ")",
                        null);
                matched = true;
            }
            if (!credits.isEmpty()) {
                attachRelated(item, found, linked);
            }
        }
        if (matched) {
            evaluate(item, settlement(item, found, linked, search), linked, null);
        }
    }

    /** Korekta z artykułami zwrotu, które rozlicza: wiersz → ilość oddana ({@code null}: korekta jej nie podaje). */
    private record Match(UUID id, Map<Integer, BigDecimal> rows) {
    }

    /** Wiersze, w których dokument oddaje towar (na minusie); sama zmiana ceny się nie liczy. */
    private static Map<Integer, BigDecimal> returned(List<SupplierReturnDtos.RowAmount> amounts) {
        Map<Integer, BigDecimal> rows = new HashMap<>();
        for (SupplierReturnDtos.RowAmount amount : amounts == null ? List.<SupplierReturnDtos.RowAmount>of() : amounts) {
            if (amount.quantity() == null || amount.quantity().signum() < 0) {
                rows.put(amount.row(), amount.quantity() == null ? null : amount.quantity().negate());
            }
        }
        return rows;
    }

    /** Korekty do podpięcia bez pytania; {@code missing} = brakujące ilości wierszy, {@code null} = nie ma jeszcze żadnej. */
    private static List<Match> choose(List<Match> candidates, long active, List<BigDecimal> missing) {
        List<Match> usable = candidates.stream().filter(match -> !match.rows().isEmpty())
                .sorted(Comparator.comparingInt((Match match) -> match.rows().size()).reversed()).toList();
        if (usable.isEmpty()) {
            return List.of();
        }
        if (missing == null) {
            int best = usable.getFirst().rows().size();
            return best >= Math.max(1, (active + 1) / 2)
                    && (usable.size() == 1 || usable.get(1).rows().size() < best) ? List.of(usable.getFirst())
                            : List.of();
        }
        List<Match> fitting = usable.stream().filter(match -> match.rows().entrySet().stream()
                .allMatch(row -> row.getValue() != null && row.getValue().compareTo(missing.get(row.getKey())) <= 0))
                .toList();
        return fitting.stream().filter(match -> fitting.stream().noneMatch(other -> other != match
                && other.rows().keySet().stream().anyMatch(match.rows()::containsKey))).toList();
    }

    /**
     * Dokłada dokumenty powiązane z podpiętymi korektami: bon korekty tej samej korekty z KSeF i odwrotnie (połączone w
     * Dokumentach) oraz bony dostaw, których korekta dotyczy, o ile jest na nich artykuł zwrotu. Odpiętych ręcznie i
     * podpiętych do innego zwrotu nie rusza.
     */
    private boolean attachRelated(SupplierReturn item, List<SupplierReturnLine> found, Links linked) {
        if (linked.invoices().isEmpty() && !hasRole(linked.documents(), SupplierReturnDocument.Role.CORRECTION)) {
            return false;
        }
        UUID storeId = item.getStoreId();
        boolean matched = false;
        Set<UUID> removedDocuments = new HashSet<>(attached.findRemoved(item.getId()));
        if (!linked.invoices().isEmpty()) {
            Set<UUID> taken = new HashSet<>(attached.findTakenCorrections(storeId, item.getId()));
            for (DocumentKsefInvoice pair : documentInvoices.findActiveByInvoiceIds(storeId, linked.invoices().stream()
                    .map(link -> link.getInvoice().getId()).toList())) {
                Document document = pair.getDocument();
                if (document.getType() == DocumentType.WZ && !linked.hasDocument(document.getId())
                        && !removedDocuments.contains(document.getId()) && !taken.contains(document.getId())) {
                    link(item, document, SupplierReturnDocument.Role.CORRECTION, null, linked);
                    event(item, "CORRECTION", "Bon korekty " + bon(document)
                            + " podpięty automatycznie (do tej korekty z KSeF)", null);
                    matched = true;
                }
            }
        }
        List<Document> notes = linked.documents().stream()
                .filter(link -> link.getRole() == SupplierReturnDocument.Role.CORRECTION)
                .map(SupplierReturnDocument::getDocument).toList();
        if (!notes.isEmpty()) {
            Set<UUID> skipped = new HashSet<>(attachedInvoices.findTaken(storeId, item.getId()));
            skipped.addAll(attachedInvoices.findRemoved(item.getId()));
            for (DocumentKsefInvoice pair : documentInvoices.findActiveByDocumentIds(notes.stream()
                    .map(Document::getId).toList())) {
                KsefInvoice invoice = pair.getInvoice();
                if (invoice.isCorrection() && !linked.hasInvoice(invoice.getId())
                        && !skipped.contains(invoice.getId())) {
                    linkInvoice(item, invoice, null, linked);
                    event(item, "INVOICE", "Korekta z KSeF " + invoice.getInvoiceNumber()
                            + " podpięta automatycznie (do tego bonu korekty)", null);
                    matched = true;
                }
            }
        }
        Map<UUID, Document> deliveries = new LinkedHashMap<>();
        linked.invoices().forEach(link -> documentLinks.correctedDeliveries(storeId, link.getInvoice())
                .forEach(document -> deliveries.put(document.getId(), document)));
        deliveryCorrections.deliveriesOf(notes).values().stream()
                .filter(document -> document.getType() == DocumentType.PZ)
                .forEach(document -> deliveries.put(document.getId(), document));
        deliveries.keySet().removeIf(id -> linked.hasDocument(id) || removedDocuments.contains(id));
        Map<UUID, List<SupplierReturnDtos.RowAmount>> amounts = matchedAmounts(found, deliveries.keySet());
        for (Document document : deliveries.values()) {
            if (!amounts.getOrDefault(document.getId(), List.of()).isEmpty()) {
                link(item, document, SupplierReturnDocument.Role.DELIVERY, null, linked);
                event(item, "DELIVERY", "Bon dostawy " + bon(document)
                        + " podpięty automatycznie (dotyczy go korekta)", null);
                matched = true;
            }
        }
        return matched;
    }

    // ---------------------------------------------------------------- rozliczenie ilości

    /** Wiersz zwrotu: do oddania, na korektach z KSeF i na bonach korekt (ilości oddane, bez znaku). */
    private record RowSettlement(BigDecimal quantity, BigDecimal credited, BigDecimal onNotes, BigDecimal counted) {

        boolean active() {
            return quantity.signum() > 0;
        }

        boolean settled() {
            return counted.compareTo(quantity) >= 0;
        }

        BigDecimal missing() {
            return quantity.subtract(counted).max(BigDecimal.ZERO);
        }
    }

    /**
     * {@code amounts}: artykuły na każdej podpiętej korekcie (bez wpisu przy korekcie z KSeF bez XML-a),
     * {@code unreadable}: któraś korekta z KSeF nie ma jeszcze pobranego XML-a.
     */
    private record Settlement(List<RowSettlement> rows, Map<UUID, List<SupplierReturnDtos.RowAmount>> amounts,
            boolean unreadable, boolean ksefRequired) {

        boolean settled() {
            return rows.stream().anyMatch(RowSettlement::active) && rows.stream()
                    .allMatch(row -> !row.active() || row.settled());
        }

        long settledCount() {
            return rows.stream().filter(row -> row.active() && row.settled()).count();
        }
    }

    /**
     * Ile z każdego artykułu dostawca już rozliczył. Liczą się korekty z KSeF (potwierdzają oddanie pieniędzy); bony
     * korekt powstają na ich podstawie, więc są tylko do wglądu, chyba że korekty z KSeF nie da się tu znaleźć.
     */
    private Settlement settlement(SupplierReturn item, List<SupplierReturnLine> found, Links links, Search search) {
        BigDecimal[] credited = new BigDecimal[found.size()];
        BigDecimal[] onNotes = new BigDecimal[found.size()];
        Map<UUID, List<SupplierReturnDtos.RowAmount>> amounts = new HashMap<>();
        boolean unreadable = false;
        search.load(links.invoices().stream().map(link -> link.getInvoice().getId()).toList());
        for (SupplierReturnInvoice link : links.invoices()) {
            UUID invoiceId = link.getInvoice().getId();
            List<SupplierReturnDtos.RowAmount> matched = invoiceAmounts(search.positions(invoiceId), found,
                    links.manual(invoiceId), credited);
            if (matched == null) {
                unreadable = true;
            } else {
                amounts.put(invoiceId, matched);
            }
        }
        List<UUID> notes = links.documents().stream()
                .filter(link -> link.getRole() == SupplierReturnDocument.Role.CORRECTION)
                .map(link -> link.getDocument().getId()).toList();
        Map<UUID, List<SupplierReturnDtos.RowAmount>> noteAmounts = matchedAmounts(found, notes);
        noteAmounts.values().forEach(rows -> rows.stream().filter(row -> row.quantity() != null)
                .forEach(row -> onNotes[row.row()] = add(onNotes[row.row()], row.quantity().negate())));
        spread(found, onNotes);
        amounts.putAll(noteAmounts);
        boolean ksefRequired = !links.invoices().isEmpty() || search.findsInvoices(item.getSupplier());
        List<RowSettlement> rows = new ArrayList<>();
        for (int index = 0; index < found.size(); index++) {
            BigDecimal credit = positive(credited[index]);
            BigDecimal note = positive(onNotes[index]);
            rows.add(new RowSettlement(found.get(index).getQuantity(), credit, note, ksefRequired ? credit : note));
        }
        return new Settlement(rows, amounts, unreadable, ksefRequired);
    }

    /** Ten sam artykuł w kilku wierszach zwrotu: ilość z bonów po kolei, a nie w każdym wierszu cała. */
    private static void spread(List<SupplierReturnLine> found, BigDecimal[] amounts) {
        Map<String, List<Integer>> same = new HashMap<>();
        for (int index = 0; index < found.size(); index++) {
            SupplierReturnLine line = found.get(index);
            if (line.active() && amounts[index] != null) {
                same.computeIfAbsent(line.getItm8() != null ? line.getItm8() : "ean:" + strippedEan(line.getEan()),
                        key -> new ArrayList<>()).add(index);
            }
        }
        for (List<Integer> rows : same.values()) {
            BigDecimal rest = amounts[rows.getFirst()];
            for (int row : rows.subList(0, rows.size() - 1)) {
                amounts[row] = rest.min(found.get(row).getQuantity());
                rest = rest.subtract(amounts[row]);
            }
            amounts[rows.getLast()] = rest;
        }
    }

    private static BigDecimal positive(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value.max(BigDecimal.ZERO);
    }

    /**
     * Ustawia stan z ilości na korektach. Nie rusza odrzuconego ani rozliczonego ręcznie; po odpięciu wszystkich korekt
     * wraca stan sprzed rozliczania.
     */
    private void evaluate(SupplierReturn item, Settlement settlement, Links links, AppUser actor) {
        SupplierReturnStatus status = item.getStatus();
        if (status == SupplierReturnStatus.REJECTED
                || (status == SupplierReturnStatus.CORRECTED && !item.isStatusAutomatic())) {
            return;
        }
        item.setRecheck(settlement.unreadable());
        String reason;
        if (links.invoices().isEmpty() && !hasRole(links.documents(), SupplierReturnDocument.Role.CORRECTION)) {
            if (!item.isStatusAutomatic()) {
                return;
            }
            item.unsettle();
            reason = "nie ma już korekt";
        } else {
            SupplierReturnStatus target = settlement.settled() ? SupplierReturnStatus.CORRECTED
                    : SupplierReturnStatus.PARTIAL;
            if (target == status) {
                return;
            }
            item.settle(target);
            reason = "rozliczone artykuły: " + settlement.settledCount() + " z "
                    + settlement.rows().stream().filter(RowSettlement::active).count();
        }
        if (item.getStatus() != status) {
            event(item, "STATUS", status.label() + " → " + item.getStatus().label() + " (" + reason + ")", actor);
        }
    }

    private List<SupplierReturnRepository.DocumentCandidate> correctionCandidates(SupplierReturn item, Codes codes,
            Search search) {
        List<String> supplierCodes = search.codesOf(item.getSupplier());
        if (supplierCodes.isEmpty()) {
            return List.of();
        }
        return documentCandidates(item.getStoreId(), List.of(DocumentType.WZ, DocumentType.PK),
                LocalDateTime.ofInstant(item.getCreatedAt(), ZONE).minus(CORRECTION_BEFORE), supplierCodes, codes);
    }

    /** Dokumenty z artykułami zwrotu od dostawcy; bez kodów dostawcy od wszystkich. */
    private List<SupplierReturnRepository.DocumentCandidate> documentCandidates(UUID storeId, List<DocumentType> types,
            LocalDateTime since, List<String> supplierCodes, Codes codes) {
        return returns.findDocumentCandidates(storeId, types.stream().map(DocumentType::name).toList(), since,
                supplierCodes.isEmpty(), supplierCodes.isEmpty() ? List.of("-") : supplierCodes, codes.itm8s(),
                codes.eans(), DOCUMENTS_PER_ARTICLE);
    }

    private List<SupplierReturnRepository.InvoiceCandidate> invoiceCandidates(SupplierReturn item, Search search) {
        Set<String> sellerNips = search.nipsOf(item.getSupplier());
        if (search.storeNip() == null || sellerNips.isEmpty()) {
            return List.of();
        }
        return returns.findInvoiceCandidates(search.storeNip(), sellerNips,
                LocalDate.ofInstant(item.getCreatedAt(), ZONE).minusDays(CORRECTION_BEFORE.toDays()));
    }

    /**
     * Dane sklepu potrzebne w jednym żądaniu dla wielu zwrotów, czytane raz: NIP, połączone NIP-y i kody dostawców oraz
     * pozycje korekt z KSeF.
     */
    private final class Search {

        private final UUID storeId;
        private final Map<UUID, List<CorrectionPositions.Position>> positions = new HashMap<>();
        private Optional<String> storeNip;
        private Map<String, Set<String>> linkedNips;
        private Boolean connected;

        private Search(UUID storeId) {
            this.storeId = storeId;
        }

        String storeNip() {
            if (storeNip == null) {
                storeNip = Optional.ofNullable(store(storeId).getNip());
            }
            return storeNip.orElse(null);
        }

        /** NIP dostawcy i jego NIP-y sprzed zmiany firmy; puste przy braku NIP-u i NIP-ie zastępczym. */
        Set<String> nipsOf(Supplier supplier) {
            String nip = supplier == null || supplier.getNip() == null ? ""
                    : supplier.getNip().replaceAll("\\D", "");
            if (!DeliveryInvoiceMatch.realNip(nip)) {
                return Set.of();
            }
            if (linkedNips == null) {
                linkedNips = nipChanges.linkedNips(storeId);
            }
            Set<String> nips = new HashSet<>(linkedNips.getOrDefault(nip, Set.of()));
            nips.add(nip);
            return nips;
        }

        /** Kody dostawcy bez zer wiodących: ta sama firma potrafi mieć w systemie sklepu kilka kodów. */
        List<String> codesOf(Supplier supplier) {
            Set<String> codes = new HashSet<>();
            if (supplier != null && supplier.getCode() != null) {
                codes.add(supplier.getCode());
            }
            Set<String> nips = nipsOf(supplier);
            if (!nips.isEmpty()) {
                codes.addAll(suppliers.findCodesByNips(storeId, nips));
            }
            return codes.stream().map(code -> code.replaceFirst("^0+", "")).distinct().toList();
        }

        /** Korekty tego dostawcy przychodzą do sklepu z KSeF (firma sklepu jest połączona, dostawca ma NIP). */
        boolean findsInvoices(Supplier supplier) {
            if (connected == null) {
                connected = storeNip() != null && !ksefConnections.findStoreIdsByNip(storeNip()).isEmpty();
            }
            return connected && !nipsOf(supplier).isEmpty();
        }

        void load(Collection<UUID> invoiceIds) {
            List<UUID> missing = invoiceIds.stream().filter(id -> !positions.containsKey(id)).distinct().toList();
            if (missing.isEmpty()) {
                return;
            }
            missing.forEach(id -> positions.put(id, null));
            returns.findInvoiceXmls(missing).forEach(xml -> positions.put(xml.getId(), read(xml.getContent())));
        }

        /** Artykuły korekty; {@code null}, gdy XML-a nie ma w bazie albo się nie czyta. */
        List<CorrectionPositions.Position> positions(UUID invoiceId) {
            load(List.of(invoiceId));
            return positions.get(invoiceId);
        }
    }

    private record Codes(List<String> itm8s, List<String> eans) {
    }

    /** Kody zwrotu do zapytań; pusta lista dostaje kod, którego nie ma, bo {@code in ()} nie przejdzie. */
    private static Codes codes(Collection<SupplierReturnLine> lines) {
        List<SupplierReturnLine> found = lines.stream().filter(SupplierReturnLine::active).toList();
        List<String> itm8s = found.stream().map(SupplierReturnLine::getItm8).filter(itm8 -> itm8 != null)
                .distinct().collect(Collectors.toCollection(ArrayList::new));
        List<String> eans = found.stream().map(SupplierReturnLine::getEan).filter(ean -> ean != null && !ean.isBlank())
                .map(ean -> ean.replaceFirst("^0+", "")).distinct().collect(Collectors.toCollection(ArrayList::new));
        if (itm8s.isEmpty()) {
            itm8s.add("-");
        }
        if (eans.isEmpty()) {
            eans.add("-");
        }
        return new Codes(itm8s, eans);
    }

    // ---------------------------------------------------------------- pomocnicze

    private Optional<Supplier> supplierOf(UUID storeId, Document document) {
        if (document.getSupplierCode() == null) {
            return Optional.empty();
        }
        return returns.findSupplierByCode(storeId, document.getSupplierCode().replaceFirst("^0+", "")).stream()
                .findFirst().flatMap(id -> suppliers.findInStore(storeId, id));
    }

    private SupplierReturnDtos.Details details(SupplierReturn item) {
        return details(item, returns.findLines(List.of(item.getId())), linksOf(item), new Search(item.getStoreId()));
    }

    /** Szczegóły z tym, które artykuły są na każdym podpiętym dokumencie i ile z nich dostawca rozliczył. */
    private SupplierReturnDtos.Details details(SupplierReturn item, List<SupplierReturnLine> found, Links links,
            Search search) {
        List<SupplierReturnDocument> linked = links.documents();
        List<SupplierReturnDtos.Event> history = returns.findEvents(item.getId()).stream()
                .map(event -> new SupplierReturnDtos.Event(event.getKind(), event.getDetail(), event.getCreatedAt(),
                        event.getCreatedBy() == null ? null : event.getCreatedBy().getDisplayName(),
                        event.getCreatedBy() == null))
                .toList();
        Settlement settlement = settlement(item, found, links, search);
        Map<UUID, List<SupplierReturnDtos.RowAmount>> amounts = new HashMap<>(settlement.amounts());
        amounts.putAll(matchedAmounts(found, linked.stream()
                .filter(link -> link.getRole() == SupplierReturnDocument.Role.DELIVERY)
                .map(link -> link.getDocument().getId()).toList()));
        List<SupplierReturnDtos.DocumentMatch> matches = new ArrayList<>(linked.stream()
                .map(link -> match(link.getDocument().getId(), amounts, 0)).toList());
        for (SupplierReturnInvoice link : links.invoices()) {
            UUID invoiceId = link.getInvoice().getId();
            List<CorrectionPositions.Position> positions = search.positions(invoiceId);
            Map<String, SupplierReturnInvoiceLine> manual = links.manual(invoiceId);
            matches.add(match(invoiceId, amounts, positions == null ? 0 : (int) positions.stream()
                    .filter(position -> position.returned() == null || position.returned().signum() > 0)
                    .filter(position -> targets(position, found, manual.get(position.key())).isEmpty()).count()));
        }
        List<SupplierReturnDtos.LineState> states = new ArrayList<>();
        for (int index = 0; index < found.size(); index++) {
            SupplierReturnLine line = found.get(index);
            RowSettlement row = settlement.rows().get(index);
            states.add(new SupplierReturnDtos.LineState(line.getId(), line.getQuantity(), line.getOriginalQuantity(),
                    row.credited(), row.onNotes(), row.missing(), row.active() && row.settled()));
        }
        return new SupplierReturnDtos.Details(summary(item, found, links), items(item, found), states,
                settlement.ksefRequired(), matches, history);
    }

    private static SupplierReturnDtos.DocumentMatch match(UUID id,
            Map<UUID, List<SupplierReturnDtos.RowAmount>> amounts, int unlinkedPositions) {
        List<SupplierReturnDtos.RowAmount> found = amounts.get(id);
        return new SupplierReturnDtos.DocumentMatch(id, found == null ? List.of()
                : found.stream().map(SupplierReturnDtos.RowAmount::row).toList(), found == null ? List.of() : found,
                found != null, unlinkedPositions);
    }

    private CollectorListDetails items(SupplierReturn item, List<SupplierReturnLine> found) {
        return collectorLists.detailsOfItems(item.getStoreId(), found.stream()
                .map(line -> new CollectorListService.Item(line.getItm8(), line.getEan(), line.getName(),
                        line.getBrand(), line.getQuantity()))
                .toList());
    }

    private SupplierReturnDtos.Summary summary(SupplierReturn item, List<SupplierReturnLine> found, Links links) {
        Supplier supplier = item.getSupplier();
        List<SupplierReturnDocument> linked = links.documents();
        return new SupplierReturnDtos.Summary(item.getId(), item.getStatus(), item.getSource(),
                supplier == null ? null : new SupplierReturnDtos.SupplierRef(supplier.getId(), supplier.getCode(),
                        supplier.getName(), supplier.getNip()),
                item.getNote(), item.getCreatedAt(),
                item.getCreatedBy() == null ? null : item.getCreatedBy().getDisplayName(), item.getUpdatedAt(),
                (int) found.stream().filter(SupplierReturnLine::active).count(),
                found.stream().map(SupplierReturnLine::getQuantity).reduce(BigDecimal.ZERO,
                        BigDecimal::add).stripTrailingZeros(),
                refs(linked, SupplierReturnDocument.Role.DELIVERY), refs(linked, SupplierReturnDocument.Role.CORRECTION),
                links.invoices().stream().map(link -> ref(link.getInvoice())).toList());
    }

    private static SupplierReturnDtos.InvoiceRef ref(KsefInvoice invoice) {
        return new SupplierReturnDtos.InvoiceRef(invoice.getId(), invoice.getInvoiceNumber(), invoice.getIssueDate(),
                invoice.getNetAmount());
    }

    private static List<SupplierReturnDtos.DocumentRef> refs(List<SupplierReturnDocument> linked,
            SupplierReturnDocument.Role role) {
        return linked.stream().filter(link -> link.getRole() == role).map(link -> ref(link.getDocument())).toList();
    }

    private static SupplierReturnDtos.DocumentRef ref(Document document) {
        return new SupplierReturnDtos.DocumentRef(document.getId(), document.getType(), document.getNumber(),
                document.bonNumber(), document.getDocumentDate(), document.getSupplierDocumentNumber(),
                document.getPurchaseValue());
    }

    private static SupplierReturnDtos.DocumentRef ref(SupplierReturnRepository.DocumentCandidate found) {
        DocumentType type = DocumentType.valueOf(found.getType());
        String number = found.getNumber();
        String bon = type == DocumentType.PZ && number.endsWith("00") && number.length() > 2
                ? number.substring(0, number.length() - 2) : number;
        return new SupplierReturnDtos.DocumentRef(found.getId(), type, number, bon, found.getDocumentDate(),
                found.getSupplierDocumentNumber(), found.getPurchaseValue());
    }

    private Map<UUID, List<SupplierReturnLine>> linesOf(List<SupplierReturn> found) {
        if (found.isEmpty()) {
            return Map.of();
        }
        return returns.findLines(found.stream().map(SupplierReturn::getId).toList()).stream()
                .collect(Collectors.groupingBy(SupplierReturnLine::getReturnId));
    }

    /**
     * Podpięte bony, korekty z KSeF i ręczne połączenia ich pozycji; listy do dopisywania przy podpinaniu i odpinaniu.
     */
    private record Links(List<SupplierReturnDocument> documents, List<SupplierReturnInvoice> invoices,
            List<SupplierReturnInvoiceLine> manual) {

        boolean hasDocument(UUID documentId) {
            return documents.stream().anyMatch(link -> link.getDocument().getId().equals(documentId));
        }

        boolean hasInvoice(UUID invoiceId) {
            return invoices.stream().anyMatch(link -> link.getInvoice().getId().equals(invoiceId));
        }

        Map<String, SupplierReturnInvoiceLine> manual(UUID invoiceId) {
            return manual.stream().filter(link -> link.getInvoiceId().equals(invoiceId))
                    .collect(Collectors.toMap(SupplierReturnInvoiceLine::getPositionKey, link -> link));
        }
    }

    private Links linksOf(SupplierReturn item) {
        return linksOf(List.of(item.getId())).get(item.getId());
    }

    /** Bony i korekty z KSeF zwrotów; każdy zwrot dostaje własne listy do dopisywania (także puste). */
    private Map<UUID, Links> linksOf(List<UUID> returnIds) {
        Map<UUID, Links> result = new HashMap<>();
        returnIds.forEach(returnId -> result.put(returnId, new Links(new ArrayList<>(), new ArrayList<>(),
                new ArrayList<>())));
        if (!returnIds.isEmpty()) {
            attached.findByReturns(returnIds).forEach(link -> result.get(link.getReturnId()).documents().add(link));
            attachedInvoices.findByReturns(returnIds)
                    .forEach(link -> result.get(link.getReturnId()).invoices().add(link));
            invoiceLines.findActive(returnIds).forEach(link -> result.get(link.getReturnId()).manual().add(link));
        }
        return result;
    }

    private void event(SupplierReturn item, String kind, String detail, AppUser actor) {
        events.save(new SupplierReturnEvent(item.getId(), kind, detail, actor));
    }

    private Document document(UUID storeId, UUID id, Set<DocumentType> types) {
        return documents.findById(id)
                .filter(found -> found.getStore().getId().equals(storeId) && types.contains(found.getType()))
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono dokumentu"));
    }

    private static String bon(Document document) {
        String date = document.getDocumentDate() == null ? "" : " z " + DAY.format(document.getDocumentDate());
        return (document.getType() == DocumentType.PZ ? document.bonNumber() : document.getNumber()) + date;
    }

    private Supplier supplier(UUID storeId, UUID id) {
        return suppliers.findInStore(storeId, id).orElseThrow(() -> ApiException.notFound("Nie znaleziono dostawcy"));
    }

    private Store store(UUID storeId) {
        return stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
    }

    private SupplierReturn find(UUID storeId, UUID id) {
        return returns.findById(id).filter(found -> found.getStoreId().equals(storeId) && found.getDeletedAt() == null)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono zwrotu"));
    }

    /** „5” zamiast „5.000”, z przecinkiem. */
    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString().replace('.', ',');
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static String cut(String value, int max) {
        String text = value == null ? "" : value.strip();
        return text.length() > max ? text.substring(0, max) : text;
    }

    // ---------------------------------------------------------------- wydruk i Excel

    /** Wydruk zwrotu i Excel: ten sam podgląd co listy z kolektora. */
    @Transactional(readOnly = true)
    public byte[] pdf(UUID storeId, UUID id, String printedBy, Collection<CollectorListPdf.Column> columns) {
        SupplierReturn item = find(storeId, id);
        Links links = linksOf(item);
        List<SupplierReturnDocument> linked = links.documents();
        String supplier = item.getSupplier() == null ? "dostawca nieustalony"
                : "dostawca: " + item.getSupplier().getName()
                        + (item.getSupplier().getCode() == null ? "" : " (" + item.getSupplier().getCode() + ")");
        List<String> bons = deliveryBons(linked);
        String delivery = bons.isEmpty() ? null
                : (bons.size() == 1 ? "Bon dostawy " : "Bony dostawy ") + String.join(", ", bons);
        return collectorLists.pdfOf(storeId, "Zwrot do dostawcy",
                supplier + " · sporządzono " + made(item),
                (delivery == null ? "" : delivery + " · ") + "Stan: " + item.getStatus().label()
                        + (item.getNote() == null ? "" : " · " + item.getNote()),
                items(item, active(id)), printedBy, List.of("Wydał ze sklepu", "Odebrał za dostawcę"), columns);
    }

    @Transactional(readOnly = true)
    public byte[] xlsx(UUID storeId, UUID id) {
        SupplierReturn item = find(storeId, id);
        Links links = linksOf(item);
        List<SupplierReturnDocument> linked = links.documents();
        List<XlsxWriter.Row> intro = new ArrayList<>();
        intro.add(XlsxWriter.Row.of(XlsxWriter.Cell.bold("Zwrot do dostawcy")));
        intro.add(XlsxWriter.Row.of("Dostawca", item.getSupplier() == null ? "nieustalony"
                : item.getSupplier().getName() + (item.getSupplier().getCode() == null ? ""
                        : " (" + item.getSupplier().getCode() + ")")));
        intro.add(XlsxWriter.Row.of("Sporządzono", made(item)));
        intro.add(XlsxWriter.Row.of("Stan", item.getStatus().label()));
        List<String> bons = deliveryBons(linked);
        if (!bons.isEmpty()) {
            intro.add(XlsxWriter.Row.of(bons.size() == 1 ? "Bon dostawy" : "Bony dostawy", String.join(", ", bons)));
        }
        if (item.getNote() != null) {
            intro.add(XlsxWriter.Row.of("Notatka", item.getNote()));
        }
        return collectorLists.xlsxOf("Zwrot do dostawcy", intro,
                items(item, active(id)));
    }

    /** Artykuły do wydruku i Excela: bez tych, których już nie oddajemy. */
    private List<SupplierReturnLine> active(UUID id) {
        return returns.findLines(List.of(id)).stream().filter(SupplierReturnLine::active).toList();
    }

    /** „9993 z 20.11.2026” dla każdego bonu dostawy. */
    private static List<String> deliveryBons(List<SupplierReturnDocument> linked) {
        return linked.stream().filter(link -> link.getRole() == SupplierReturnDocument.Role.DELIVERY)
                .map(link -> bon(link.getDocument())).toList();
    }

    /** „27.11.2026 09:41, Anna Nowak” do wydruku i Excela. */
    private static String made(SupplierReturn item) {
        return MADE.format(item.getCreatedAt().atZone(ZONE))
                + (item.getCreatedBy() == null ? "" : ", " + item.getCreatedBy().getDisplayName());
    }
}
