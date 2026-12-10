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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.document.repository.DocumentRepository;
import com.intermanage.backend.ksef.component.KsefInvoiceReader;
import com.intermanage.backend.ksef.entity.KsefInvoice;
import com.intermanage.backend.ksef.repository.KsefInvoiceRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.repository.SupplierRepository;
import com.intermanage.backend.supplierreturn.dto.SupplierReturnDtos;
import com.intermanage.backend.supplierreturn.entity.SupplierReturn;
import com.intermanage.backend.supplierreturn.entity.SupplierReturnDocument;
import com.intermanage.backend.supplierreturn.entity.SupplierReturnEvent;
import com.intermanage.backend.supplierreturn.entity.SupplierReturnInvoice;
import com.intermanage.backend.supplierreturn.entity.SupplierReturnLine;
import com.intermanage.backend.supplierreturn.entity.SupplierReturnStatus;
import com.intermanage.backend.supplierreturn.repository.SupplierReturnDocumentRepository;
import com.intermanage.backend.supplierreturn.repository.SupplierReturnEventRepository;
import com.intermanage.backend.supplierreturn.repository.SupplierReturnInvoiceRepository;
import com.intermanage.backend.supplierreturn.repository.SupplierReturnLineRepository;
import com.intermanage.backend.supplierreturn.repository.SupplierReturnRepository;

/**
 * Zwroty do dostawcy (Zakupy). Lista powstaje z list kolektora (protokół „Zwrot do dostawcy”) albo z tabeli Protokołów,
 * a potem prowadzi się ją statusami i dokumentami: bony dostawy, z którymi towar przyjechał (PZ, kilka, gdy artykuły
 * przyszły różnymi dostawami), bony korekt z raportu dokumentów (WZ albo PK, też kilka) i korekty z KSeF (też kilka,
 * gdy dostawca rozlicza zwrot kilkoma fakturami korygującymi). Przy każdym
 * dokumencie widać, które artykuły zwrotu na nim są. Korekty aplikacja próbuje podpiąć sama po artykułach (ITM8, EAN):
 * gdy jedna korekta dostawcy po dniu zwrotu ma co najmniej połowę artykułów zwrotu i żadna inna nie ma ich tyle samo.
 * Podpięta korekta rozlicza otwarty zwrot. Wszystko zapisuje historia zwrotu.
 */
@Service
public class SupplierReturnService {

    private static final int LIST_LIMIT = 300;
    /** Otwartych zwrotów sprawdzanych przy każdym wejściu na listę (korekty przychodzą z importami dokumentów i KSeF). */
    private static final int AUTO_MATCH_LIMIT = 30;
    private static final Duration CORRECTION_BEFORE = Duration.ofDays(14);
    private static final Duration DELIVERY_BEFORE = Duration.ofDays(365);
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

    public SupplierReturnService(SupplierReturnRepository returns, SupplierReturnLineRepository lines,
            SupplierReturnEventRepository events, SupplierReturnDocumentRepository attached,
            SupplierReturnInvoiceRepository attachedInvoices, CollectorListService collectorLists, DocumentRepository documents, KsefInvoiceRepository invoices,
            KsefInvoiceReader reader, SupplierRepository suppliers, StoreRepository stores, AppUserRepository users) {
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
    }

    // ---------------------------------------------------------------- lista

    /** Zwroty sklepu od najnowszego; otwarte bez korekty najpierw próbują podpiąć ją same. */
    @Transactional
    public List<SupplierReturnDtos.Summary> list(UUID storeId) {
        List<SupplierReturn> found = returns.findLatest(storeId, Limit.of(LIST_LIMIT));
        Map<UUID, List<SupplierReturnLine>> linesOf = linesOf(found);
        Map<UUID, Links> linksOf = linksOf(found.stream().map(SupplierReturn::getId).toList());
        found.stream().filter(item -> needsCorrection(item, linksOf.get(item.getId()))).limit(AUTO_MATCH_LIMIT)
                .forEach(item -> autoMatch(item, linesOf.getOrDefault(item.getId(), List.of()),
                        linksOf.get(item.getId())));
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
        if (needsCorrection(item, linked)) {
            autoMatch(item, found, linked);
        }
        return details(item, found, linked);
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
        Links linked = new Links(new ArrayList<>(), new ArrayList<>());
        autoMatch(item, saved, linked);
        return details(item, saved, linked);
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

    /**
     * Podpina bon: bon dostawy (PZ), z którą przyjechała część towaru (bez dostawcy zwrot bierze dostawcę z bonu), albo
     * bon korekty (WZ, PK), który rozlicza otwarty zwrot. Bonów może być kilka; bon korekty tylko przy jednym zwrocie.
     */
    @Transactional
    public SupplierReturnDtos.Details attach(UUID storeId, UUID id, SupplierReturnDtos.AttachRequest request,
            UUID actorId) {
        SupplierReturn item = find(storeId, id);
        if (request.id() == null) {
            throw ApiException.badRequest("Wybierz bon");
        }
        Links linked = linksOf(item);
        if (linked.documents().stream().anyMatch(link -> link.getDocument().getId().equals(request.id()))) {
            return details(item, returns.findLines(List.of(id)), linked);
        }
        Document document = document(storeId, request.id(), Set.of(DocumentType.PZ, DocumentType.WZ,
                DocumentType.PK));
        AppUser actor = users.getReferenceById(actorId);
        if (document.getType() == DocumentType.PZ) {
            link(item, document, SupplierReturnDocument.Role.DELIVERY, actor, linked.documents());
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
            link(item, document, SupplierReturnDocument.Role.CORRECTION, actor, linked.documents());
            event(item, "CORRECTION", "Bon korekty " + bon(document), actor);
            settle(item, actor);
        }
        return details(item, returns.findLines(List.of(id)), linked);
    }

    /** Odpina bon; zostaje wpis w historii, a w aplikacji toast „Przywróć”, który podpina go z powrotem. */
    @Transactional
    public SupplierReturnDtos.Details detach(UUID storeId, UUID id, UUID documentId, UUID actorId) {
        SupplierReturn item = find(storeId, id);
        Links linked = linksOf(item);
        linked.documents().stream().filter(link -> link.getDocument().getId().equals(documentId)).findFirst()
                .ifPresent(link -> {
                    boolean delivery = link.getRole() == SupplierReturnDocument.Role.DELIVERY;
                    event(item, delivery ? "DELIVERY_REMOVED" : "CORRECTION_REMOVED",
                            (delivery ? "Odpięto bon dostawy " : "Odpięto bon korekty ") + bon(link.getDocument()),
                            users.getReferenceById(actorId));
                    attached.delete(link);
                    linked.documents().remove(link);
                    item.touch();
                });
        return details(item, returns.findLines(List.of(id)), linked);
    }

    private void link(SupplierReturn item, Document document, SupplierReturnDocument.Role role, AppUser actor,
            List<SupplierReturnDocument> linked) {
        linked.add(attached.save(new SupplierReturnDocument(item.getId(), document, role, actor)));
        item.touch();
    }

    /** Podpina korektę z KSeF, która rozlicza otwarty zwrot. Korekt może być kilka; każda tylko przy jednym zwrocie. */
    @Transactional
    public SupplierReturnDtos.Details attachInvoice(UUID storeId, UUID id, SupplierReturnDtos.AttachRequest request,
            UUID actorId) {
        SupplierReturn item = find(storeId, id);
        if (request.id() == null) {
            throw ApiException.badRequest("Wybierz korektę");
        }
        Links linked = linksOf(item);
        if (linked.invoices().stream().anyMatch(link -> link.getInvoice().getId().equals(request.id()))) {
            return details(item, returns.findLines(List.of(id)), linked);
        }
        if (attachedInvoices.findTaken(storeId, id).contains(request.id())) {
            throw ApiException.conflict("Ta korekta jest już przy innym zwrocie");
        }
        Store store = store(storeId);
        KsefInvoice invoice = invoices.findById(request.id())
                .filter(found -> found.isCorrection() && store.getNip() != null && store.getNip().equals(found.getNip()))
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono korekty z KSeF"));
        AppUser actor = users.getReferenceById(actorId);
        linkInvoice(item, invoice, actor, linked.invoices());
        event(item, "INVOICE", "Korekta z KSeF " + invoice.getInvoiceNumber(), actor);
        settle(item, actor);
        return details(item, returns.findLines(List.of(id)), linked);
    }

    /** Odpina korektę z KSeF; zostaje wpis w historii, a w aplikacji toast „Przywróć”. */
    @Transactional
    public SupplierReturnDtos.Details detachInvoice(UUID storeId, UUID id, UUID invoiceId, UUID actorId) {
        SupplierReturn item = find(storeId, id);
        Links linked = linksOf(item);
        linked.invoices().stream().filter(link -> link.getInvoice().getId().equals(invoiceId)).findFirst()
                .ifPresent(link -> {
                    event(item, "INVOICE_REMOVED", "Odpięto korektę " + link.getInvoice().getInvoiceNumber(),
                            users.getReferenceById(actorId));
                    attachedInvoices.delete(link);
                    linked.invoices().remove(link);
                    item.touch();
                });
        return details(item, returns.findLines(List.of(id)), linked);
    }

    private void linkInvoice(SupplierReturn item, KsefInvoice invoice, AppUser actor,
            List<SupplierReturnInvoice> linked) {
        linked.add(attachedInvoices.save(new SupplierReturnInvoice(item.getId(), invoice, actor)));
        item.touch();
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
        List<SupplierReturnDocument> linked = links.documents();
        Set<UUID> linkedIds = linked.stream().map(link -> link.getDocument().getId()).collect(Collectors.toSet());
        Codes codes = codes(found);
        String supplierCode = item.getSupplier() == null ? null : item.getSupplier().getCode();
        LocalDateTime created = LocalDateTime.ofInstant(item.getCreatedAt(), ZONE);
        List<SupplierReturnDtos.DocumentRef> deliveries = new ArrayList<>(returns.findDocumentCandidates(storeId,
                List.of(DocumentType.PZ.name()), created.minus(DELIVERY_BEFORE), supplierCode, codes.itm8s(),
                codes.eans()).stream().map(SupplierReturnService::ref).toList());
        Set<UUID> taken = new HashSet<>(attached.findTakenCorrections(storeId, id));
        List<SupplierReturnDtos.DocumentRef> corrections = new ArrayList<>(correctionCandidates(storeId, item, codes)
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
        List<SupplierReturnDtos.InvoiceCandidate> invoiceList = new ArrayList<>(invoiceCandidates(storeId, item)
                .stream().filter(candidate -> !takenInvoices.contains(candidate.getId()))
                .map(candidate -> invoiceCandidate(candidate.getId(), candidate.getInvoiceNumber(),
                        candidate.getIssueDate(), candidate.getNetAmount(), candidate.getXml(), found, invoiceIds))
                .toList());
        for (SupplierReturnInvoice link : links.invoices()) {
            KsefInvoice invoice = link.getInvoice();
            if (invoiceList.stream().noneMatch(candidate -> candidate.invoice().id().equals(invoice.getId()))) {
                invoiceList.add(invoiceCandidate(invoice.getId(), invoice.getInvoiceNumber(), invoice.getIssueDate(),
                        invoice.getNetAmount(), returns.findInvoiceXml(invoice.getId()).stream().findFirst()
                                .orElse(null), found, invoiceIds));
            }
        }
        invoiceList = invoiceList.stream().sorted((a, b) -> Long.compare(b.common() == null ? -1 : b.common(),
                        a.common() == null ? -1 : a.common()))
                .toList();
        List<SupplierReturnDtos.CandidateLine> lineList = new ArrayList<>();
        for (int index = 0; index < found.size(); index++) {
            SupplierReturnLine line = found.get(index);
            lineList.add(new SupplierReturnDtos.CandidateLine(index, line.getItm8(), line.getEan(), line.getName(),
                    line.getQuantity()));
        }
        return new SupplierReturnDtos.Candidates(found.size(), lineList, candidates(deliveries, rows, linkedIds),
                candidates(corrections, rows, linkedIds), invoiceList);
    }

    private SupplierReturnDtos.InvoiceCandidate invoiceCandidate(UUID id, String number, LocalDate issueDate,
            BigDecimal netAmount, byte[] xml, List<SupplierReturnLine> found, Set<UUID> attachedIds) {
        List<SupplierReturnDtos.RowAmount> matched = invoiceAmounts(xml, found);
        return new SupplierReturnDtos.InvoiceCandidate(new SupplierReturnDtos.InvoiceRef(id, number, issueDate,
                netAmount), matched == null ? null : (long) matched.size(),
                matched == null ? List.of() : matched.stream().map(SupplierReturnDtos.RowAmount::row).toList(),
                matched == null ? List.of() : matched, attachedIds.contains(id));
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

    /** Wiersze zwrotu (od zera), których artykuł jest na dokumencie: ten sam ITM8 albo EAN bez zer wiodących. */
    private Map<UUID, List<Integer>> matchedRows(List<SupplierReturnLine> found, Collection<UUID> documentIds) {
        Map<UUID, List<Integer>> result = new HashMap<>();
        matchedAmounts(found, documentIds).forEach((id, amounts) -> result.put(id,
                amounts.stream().map(SupplierReturnDtos.RowAmount::row).toList()));
        return result;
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

    /** Wiersze zwrotu, których EAN jest na korekcie z KSeF; {@code null}, gdy XML-a nie ma albo się nie czyta. */
    private List<Integer> invoiceRows(byte[] xml, List<SupplierReturnLine> found) {
        List<SupplierReturnDtos.RowAmount> amounts = invoiceAmounts(xml, found);
        return amounts == null ? null : amounts.stream().map(SupplierReturnDtos.RowAmount::row).toList();
    }

    /**
     * Artykuły zwrotu na korekcie z KSeF (GTIN albo indeks pozycji = EAN bez zer wiodących): ilość to suma pozycji
     * „po korekcie” minus „przed korektą”, cena netto z pozycji po korekcie; {@code null}, gdy XML-a nie ma albo się
     * nie czyta.
     */
    private List<SupplierReturnDtos.RowAmount> invoiceAmounts(byte[] xml, List<SupplierReturnLine> found) {
        if (xml == null) {
            return null;
        }
        List<KsefInvoiceReader.LineCodes> lines;
        try {
            lines = reader.lineCodes(xml);
        } catch (RuntimeException exception) {
            return null;
        }
        List<SupplierReturnDtos.RowAmount> rows = new ArrayList<>();
        for (int index = 0; index < found.size(); index++) {
            String ean = strippedEan(found.get(index).getEan());
            if (ean == null) {
                continue;
            }
            BigDecimal quantity = null;
            BigDecimal price = null;
            BigDecimal priceBefore = null;
            boolean matched = false;
            for (KsefInvoiceReader.LineCodes line : lines) {
                if (ean.equals(code(line.gtin())) || ean.equals(code(line.index()))) {
                    matched = true;
                    BigDecimal value = line.quantity();
                    quantity = add(quantity, value != null && line.beforeCorrection() ? value.negate() : value);
                    if (line.beforeCorrection()) {
                        priceBefore = priceBefore != null ? priceBefore : line.unitNet();
                    } else {
                        price = price != null ? price : line.unitNet();
                    }
                }
            }
            if (matched) {
                rows.add(new SupplierReturnDtos.RowAmount(index, quantity, price != null ? price : priceBefore));
            }
        }
        return rows;
    }

    private static BigDecimal add(BigDecimal sum, BigDecimal value) {
        return value == null ? sum : sum == null ? value : sum.add(value);
    }

    /** Kod pozycji KSeF jak w {@link #addCode}: 6-14 cyfr bez zer wiodących, inaczej {@code null}. */
    private static String code(String value) {
        return value != null && value.strip().matches("\\d{6,14}") ? value.strip().replaceFirst("^0+", "") : null;
    }

    private static String strippedEan(String ean) {
        return ean == null || ean.isBlank() ? null : ean.replaceFirst("^0+", "");
    }

    private boolean needsCorrection(SupplierReturn item, Links linked) {
        return item.getStatus().open() && item.getSupplier() != null
                && (!hasRole(linked.documents(), SupplierReturnDocument.Role.CORRECTION)
                        || linked.invoices().isEmpty());
    }

    private static boolean hasRole(List<SupplierReturnDocument> linked, SupplierReturnDocument.Role role) {
        return linked.stream().anyMatch(link -> link.getRole() == role);
    }

    /**
     * Automatyczne podpięcie korekty: bon korekty dostawcy i korekta z KSeF (każda, gdy zwrot nie ma jeszcze żadnej),
     * tylko gdy jedna wyraźnie najlepsza ma co najmniej połowę artykułów zwrotu. Kolejne korekty podpina się ręcznie.
     */
    private void autoMatch(SupplierReturn item, List<SupplierReturnLine> found, Links linked) {
        if (item.getSupplier() == null || found.isEmpty()) {
            return;
        }
        Codes codes = codes(found);
        long needed = Math.max(1, (found.size() + 1) / 2);
        boolean matched = false;
        if (!hasRole(linked.documents(), SupplierReturnDocument.Role.CORRECTION)) {
            Set<UUID> taken = new HashSet<>(attached.findTakenCorrections(item.getStoreId(), item.getId()));
            List<SupplierReturnRepository.DocumentCandidate> candidates = correctionCandidates(item.getStoreId(), item,
                    codes).stream().filter(candidate -> !taken.contains(candidate.getId())).toList();
            if (!candidates.isEmpty() && candidates.getFirst().getCommon() >= needed
                    && (candidates.size() == 1 || candidates.get(1).getCommon() < candidates.getFirst().getCommon())) {
                Document document = documents.findById(candidates.getFirst().getId()).orElseThrow();
                link(item, document, SupplierReturnDocument.Role.CORRECTION, null, linked.documents());
                event(item, "CORRECTION", "Bon korekty " + bon(document) + " podpięty automatycznie (wspólnych "
                        + "artykułów: " + candidates.getFirst().getCommon() + " z " + found.size() + ")", null);
                matched = true;
            }
        }
        if (linked.invoices().isEmpty()) {
            Set<UUID> taken = new HashSet<>(attachedInvoices.findTaken(item.getStoreId(), item.getId()));
            List<Scored> scored = invoiceCandidates(item.getStoreId(), item).stream()
                    .filter(candidate -> !taken.contains(candidate.getId()) && candidate.getXml() != null)
                    .map(candidate -> new Scored(candidate.getId(), common(candidate.getXml(), codes)))
                    .filter(score -> score.common() != null)
                    .sorted((a, b) -> Long.compare(b.common(), a.common())).toList();
            if (!scored.isEmpty() && scored.getFirst().common() >= needed
                    && (scored.size() == 1 || scored.get(1).common() < scored.getFirst().common())) {
                KsefInvoice invoice = invoices.findById(scored.getFirst().id()).orElseThrow();
                linkInvoice(item, invoice, null, linked.invoices());
                event(item, "INVOICE", "Korekta z KSeF " + invoice.getInvoiceNumber()
                        + " podpięta automatycznie (wspólnych artykułów: " + scored.getFirst().common() + " z "
                        + found.size() + ")", null);
                matched = true;
            }
        }
        if (matched) {
            settle(item, null);
        }
    }

    private record Scored(UUID id, Long common) {
    }

    /** Podpięta korekta rozlicza otwarty zwrot. */
    private void settle(SupplierReturn item, AppUser actor) {
        if (item.getStatus().open()) {
            event(item, "STATUS", item.getStatus().label() + " → " + SupplierReturnStatus.CORRECTED.label()
                    + " (podpięta korekta)", actor);
            item.setStatus(SupplierReturnStatus.CORRECTED);
        }
    }

    private List<SupplierReturnRepository.DocumentCandidate> correctionCandidates(UUID storeId, SupplierReturn item,
            Codes codes) {
        String supplierCode = item.getSupplier() == null ? null : item.getSupplier().getCode();
        if (supplierCode == null) {
            return List.of();
        }
        LocalDateTime created = LocalDateTime.ofInstant(item.getCreatedAt(), ZONE);
        return returns.findDocumentCandidates(storeId, List.of(DocumentType.WZ.name(), DocumentType.PK.name()),
                created.minus(CORRECTION_BEFORE), supplierCode, codes.itm8s(), codes.eans());
    }

    private List<SupplierReturnRepository.InvoiceCandidate> invoiceCandidates(UUID storeId, SupplierReturn item) {
        Store store = store(storeId);
        String sellerNip = item.getSupplier() == null ? null : item.getSupplier().getNip();
        if (store.getNip() == null || sellerNip == null || sellerNip.isBlank()) {
            return List.of();
        }
        LocalDate since = LocalDate.ofInstant(item.getCreatedAt(), ZONE).minusDays(CORRECTION_BEFORE.toDays());
        return returns.findInvoiceCandidates(store.getNip(), sellerNip.replaceAll("\\D", ""), since);
    }

    /** Ile artykułów zwrotu jest na korekcie z KSeF (GTIN albo indeks pozycji = EAN bez zer wiodących). */
    private Long common(byte[] xml, Codes codes) {
        Set<String> onInvoice = invoiceCodes(xml);
        return onInvoice == null ? null : codes.eans().stream().filter(onInvoice::contains).count();
    }

    /** Kody pozycji korekty z KSeF (GTIN, indeks) bez zer wiodących; {@code null}, gdy XML-a nie ma albo się nie czyta. */
    private Set<String> invoiceCodes(byte[] xml) {
        if (xml == null) {
            return null;
        }
        try {
            Set<String> onInvoice = new HashSet<>();
            for (KsefInvoiceReader.LineCodes line : reader.lineCodes(xml)) {
                addCode(onInvoice, line.gtin());
                addCode(onInvoice, line.index());
            }
            return onInvoice;
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static void addCode(Set<String> codes, String value) {
        if (value != null && value.strip().matches("\\d{6,14}")) {
            codes.add(value.strip().replaceFirst("^0+", ""));
        }
    }

    private record Codes(List<String> itm8s, List<String> eans) {
    }

    /** Kody zwrotu do zapytań; pusta lista dostaje kod, którego nie ma, bo {@code in ()} nie przejdzie. */
    private static Codes codes(Collection<SupplierReturnLine> found) {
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
        return details(item, returns.findLines(List.of(item.getId())), linksOf(item));
    }

    /** Szczegóły z tym, które artykuły są na każdym podpiętym bonie i na każdej korekcie z KSeF. */
    private SupplierReturnDtos.Details details(SupplierReturn item, List<SupplierReturnLine> found, Links links) {
        List<SupplierReturnDocument> linked = links.documents();
        CollectorListDetails items = collectorLists.detailsOfItems(item.getStoreId(), found.stream()
                .map(line -> new CollectorListService.Item(line.getItm8(), line.getEan(), line.getName(),
                        line.getBrand(), line.getQuantity()))
                .toList());
        List<SupplierReturnDtos.Event> history = returns.findEvents(item.getId()).stream()
                .map(event -> new SupplierReturnDtos.Event(event.getKind(), event.getDetail(), event.getCreatedAt(),
                        event.getCreatedBy() == null ? null : event.getCreatedBy().getDisplayName(),
                        event.getCreatedBy() == null))
                .toList();
        Map<UUID, List<Integer>> rows = matchedRows(found, linked.stream().map(link -> link.getDocument().getId())
                .toList());
        List<SupplierReturnDtos.DocumentMatch> matches = new ArrayList<>(linked.stream()
                .map(link -> new SupplierReturnDtos.DocumentMatch(link.getDocument().getId(),
                        rows.getOrDefault(link.getDocument().getId(), List.of())))
                .toList());
        for (SupplierReturnInvoice link : links.invoices()) {
            UUID invoiceId = link.getInvoice().getId();
            List<Integer> invoiceRows = invoiceRows(returns.findInvoiceXml(invoiceId).stream().findFirst()
                    .orElse(null), found);
            matches.add(new SupplierReturnDtos.DocumentMatch(invoiceId, invoiceRows == null ? List.of() : invoiceRows));
        }
        return new SupplierReturnDtos.Details(summary(item, found, links), items, matches, history);
    }

    private SupplierReturnDtos.Summary summary(SupplierReturn item, List<SupplierReturnLine> found, Links links) {
        Supplier supplier = item.getSupplier();
        List<SupplierReturnDocument> linked = links.documents();
        return new SupplierReturnDtos.Summary(item.getId(), item.getStatus(), item.getSource(),
                supplier == null ? null : new SupplierReturnDtos.SupplierRef(supplier.getId(), supplier.getCode(),
                        supplier.getName(), supplier.getNip()),
                item.getNote(), item.getCreatedAt(),
                item.getCreatedBy() == null ? null : item.getCreatedBy().getDisplayName(), item.getUpdatedAt(),
                found.size(), found.stream().map(SupplierReturnLine::getQuantity).reduce(BigDecimal.ZERO,
                        BigDecimal::add).stripTrailingZeros(),
                refs(linked, SupplierReturnDocument.Role.DELIVERY), refs(linked, SupplierReturnDocument.Role.CORRECTION),
                links.invoices().stream().map(SupplierReturnInvoice::getInvoice)
                        .map(invoice -> new SupplierReturnDtos.InvoiceRef(invoice.getId(), invoice.getInvoiceNumber(),
                                invoice.getIssueDate(), invoice.getNetAmount()))
                        .toList());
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

    /** Podpięte bony i korekty z KSeF zwrotu; listy do dopisywania przy podpinaniu i odpinaniu. */
    private record Links(List<SupplierReturnDocument> documents, List<SupplierReturnInvoice> invoices) {
    }

    private Links linksOf(SupplierReturn item) {
        return linksOf(List.of(item.getId())).get(item.getId());
    }

    /** Bony i korekty z KSeF zwrotów; każdy zwrot dostaje własne listy do dopisywania (także puste). */
    private Map<UUID, Links> linksOf(List<UUID> returnIds) {
        Map<UUID, Links> result = new HashMap<>();
        returnIds.forEach(returnId -> result.put(returnId, new Links(new ArrayList<>(), new ArrayList<>())));
        if (!returnIds.isEmpty()) {
            attached.findByReturns(returnIds).forEach(link -> result.get(link.getReturnId()).documents().add(link));
            attachedInvoices.findByReturns(returnIds)
                    .forEach(link -> result.get(link.getReturnId()).invoices().add(link));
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
        SupplierReturnDtos.Details details = details(item, returns.findLines(List.of(id)), links);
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
                details.items(), printedBy, List.of("Wydał ze sklepu", "Odebrał za dostawcę"), columns);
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
                details(item, returns.findLines(List.of(id)), links).items());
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
