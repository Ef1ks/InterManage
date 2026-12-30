package com.intermanage.backend.plucard.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.agent.service.PendingLabelsMacroService;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.component.MacroSteps;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.component.LabelFile;
import com.intermanage.backend.plucard.component.PluCardMacro;
import com.intermanage.backend.plucard.component.PluSections;
import com.intermanage.backend.plucard.component.PluText;
import com.intermanage.backend.plucard.dto.ArticlePlu;
import com.intermanage.backend.plucard.dto.PluCardArticle;
import com.intermanage.backend.plucard.dto.PluCodeCreateRequest;
import com.intermanage.backend.plucard.dto.PluCodeResponse;
import com.intermanage.backend.plucard.entity.PluCardField;
import com.intermanage.backend.plucard.entity.PluCodeRequest;
import com.intermanage.backend.plucard.entity.PluProductType;
import com.intermanage.backend.plucard.mapper.PluCodeMapper;
import com.intermanage.backend.plucard.repository.PluCardRequestRepository;
import com.intermanage.backend.plucard.repository.PluCodeRequestRepository;
import com.intermanage.backend.product.component.PendingProduct;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.entity.ProductCodeLink;
import com.intermanage.backend.product.entity.ProductDraft;
import com.intermanage.backend.product.repository.ProductCodeLinkRepository;
import com.intermanage.backend.product.repository.ProductDraftRepository;
import com.intermanage.backend.product.repository.ProductImportRepository;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.product.service.ProductCodeLinkMacroService;
import com.intermanage.backend.product.service.ProductCodeLinkService;
import com.intermanage.backend.store.component.DefaultFolders;
import com.intermanage.backend.store.service.StoreFileQueueService;

/**
 * Kod PLU dla artykułu na prośbę z asystenta AI („dodaj kod PLU”). PLU powstaje na kodzie 24 artykułu; artykuł bez
 * kodu 24 dostaje najpierw pierwszy wolny kod 24 przez makro dopięcia kodów ({@code CODE_LINK}), a dopiero po
 * dopięciu ({@link ProductCodeLinkService.Settled}) rusza makro Karty PLU ({@link PluCardMacro}, rodzaj
 * {@code PLU_CARD}): kod PLU wagi z sekcji, teksty Karty PLU z odczytu etykiety, „KOD: &lt;PLU&gt;” i format etykiety.
 * Kod PLU odczytany przez makro wraca do kafelka pod odpowiedzią, a tam osoba decyduje, czy utworzyć cenówki.
 *
 * <p>Kilka artykułów z jednego „Tak” ({@code batchId}) idzie razem: jedno makro dopina ich kody 24, potem jedno makro
 * zakłada PLU po kolei, a oczekujące etykiety i ceny na kasy idą raz, na końcu. Makro PLU czeka, aż rozliczą się
 * wszystkie kody 24 grupy; artykuł, którego kod się nie dopiął, nie zatrzymuje reszty.
 */
@Service
public class PluCodeService {

    private static final Logger log = LoggerFactory.getLogger(PluCodeService.class);
    static final String TOPIC = "plu-codes";
    private static final int ITM8_LENGTH = 13;
    private static final Set<AgentMacroStatus> QUEUED = Set.of(AgentMacroStatus.QUEUED, AgentMacroStatus.OFFERED);

    private final PluCodeRequestRepository requests;
    private final PluCardRequestRepository cardRequests;
    private final ProductRepository products;
    private final ProductImportRepository imports;
    private final ScaleCodeService scaleCodes;
    private final ProductCodeLinkRepository links;
    private final ProductCodeLinkMacroService codeLinkMacros;
    private final AgentMacroService macros;
    private final AgentMacroJobRepository jobs;
    private final PendingLabelsMacroService pendingLabels;
    private final AppUserRepository users;
    private final PluCodeMapper mapper;
    private final LiveEvents live;
    private final TransactionTemplate transaction;
    private final PluSections sections;
    private final StoreFileQueueService fileQueue;
    private final ProductDraftRepository drafts;
    private final ProductCodeLinkService codeLinks;

    public PluCodeService(PluCodeRequestRepository requests, ProductRepository products,
            ProductImportRepository imports, ScaleCodeService scaleCodes, ProductCodeLinkRepository links,
            ProductCodeLinkMacroService codeLinkMacros, AgentMacroService macros, AgentMacroJobRepository jobs,
            PendingLabelsMacroService pendingLabels, AppUserRepository users, PluCodeMapper mapper, LiveEvents live,
            TransactionTemplate transaction, PluSections sections, StoreFileQueueService fileQueue,
            ProductDraftRepository drafts, ProductCodeLinkService codeLinks,
            PluCardRequestRepository cardRequests) {
        this.cardRequests = cardRequests;
        this.drafts = drafts;
        this.codeLinks = codeLinks;
        this.requests = requests;
        this.products = products;
        this.imports = imports;
        this.scaleCodes = scaleCodes;
        this.links = links;
        this.codeLinkMacros = codeLinkMacros;
        this.macros = macros;
        this.jobs = jobs;
        this.pendingLabels = pendingLabels;
        this.users = users;
        this.mapper = mapper;
        this.live = live;
        this.transaction = transaction;
        this.sections = sections;
        this.fileQueue = fileQueue;
    }

    /** Kod 24 artykułu: z kartoteki albo już dopięty przez makro; {@code null} = trzeba dopiąć wolny. */
    public String scaleCode(UUID storeId, Product product) {
        String code = scaleCodes.storeCode(storeId, product);
        if (code != null) {
            return thirteen(code);
        }
        ProductCodeLink ordered = scaleCodes.orderedStoreCode(storeId, product.getItm8());
        return ordered != null && ordered.getDoneAt() != null ? ordered.getEan() : null;
    }

    /** Sekcja wagi, w której powstanie kod PLU artykułu. */
    public String section(Product product) {
        return sections.of(product).number();
    }

    /** „Tak, załóż” dla jednego artykułu. */
    public PluCodeResponse create(UUID storeId, PluCodeCreateRequest body, UUID userId) {
        return createAll(storeId, List.of(body), userId).getFirst();
    }

    /**
     * Jedno „Tak” na wszystkie artykuły z odpowiedzi asystenta: wszystkie zlecenia albo żadne, jedno makro dopięcia
     * wolnych kodów 24 i jedno makro Karty PLU. Makro, które nie ruszy (np. wyłączone makra z przeglądarki), zostawia
     * zlecenia z powodem do „Ponów”.
     */
    public List<PluCodeResponse> createAll(UUID storeId, List<PluCodeCreateRequest> items, UUID userId) {
        UUID batchId = UUID.randomUUID();
        Set<UUID> codes = new HashSet<>();
        List<UUID> ids = transaction.execute(status -> {
            lock(storeId);
            return items.stream().map(body -> {
                PluCodeRequest request = order(storeId, batchId, body, userId);
                if (request.getCodeLinkId() != null) {
                    codes.add(request.getCodeLinkId());
                }
                return request.getId();
            }).toList();
        });
        if (!codes.isEmpty()) {
            codeLinkMacros.start(storeId, userId, codes);
        }
        advance(storeId, List.of(batchId));
        live.publish(storeId, TOPIC, Map.of());
        return ids.stream().map(id -> get(storeId, id)).toList();
    }

    private PluCodeRequest order(UUID storeId, UUID batchId, PluCodeCreateRequest body, UUID userId) {
        Product product = article(storeId, body.itm8());
        if (body.proposalId() != null && requests.findByProposals(storeId, List.of(body.proposalId())).stream()
                .anyMatch(other -> other.getCancelledAt() == null)) {
            throw ApiException.conflict("Ten kod PLU jest już zlecony");
        }
        for (PluCodeRequest other : requests.findActiveByItm8(storeId, product.getItm8())) {
            String state = status(other, job(other));
            if (!state.equals("DONE") && !state.equals("FAILED")) {
                throw ApiException.conflict("Kod PLU dla artykułu " + product.getName() + " jest już zakładany");
            }
        }
        String scale = scaleCode(storeId, product);
        boolean remove = Boolean.TRUE.equals(body.remove());
        Set<PluCardField> clear = body.clear() == null ? Set.of() : body.clear();
        if (remove && (scale == null || article(storeId, product).pluCode() == null)) {
            throw ApiException.conflict("Artykuł " + product.getName() + " nie ma kodu PLU do usunięcia");
        }
        if (!clear.isEmpty() && (scale == null || article(storeId, product).pluCode() == null)) {
            throw ApiException.conflict("Artykuł " + product.getName() + " nie ma kodu PLU, więc nie ma Karty PLU "
                    + "do wyczyszczenia");
        }
        boolean replace = !remove && Boolean.TRUE.equals(body.replace());
        if (replace && scale == null) {
            throw ApiException.conflict("Artykuł " + product.getName() + " nie ma kodu 24 z kodem PLU do usunięcia");
        }
        // Artykuł ma już kod PLU: zmieniają się tylko teksty i termin Karty PLU, bez jednostki i typu (wyrób na sztuki
        // ma PLU typu 1, którego makro na wagę by nie zostawiło).
        boolean textsOnly = !remove && !replace && scale != null && article(storeId, product).pluCode() != null;
        if (textsOnly && clear.isEmpty() && blank(body.composition()) == null && blank(body.producer()) == null
                && blank(body.storage()) == null && body.shelfLifeDays() == null) {
            // Makro niczego by nie zmieniło; tak samo wygląda „od nowa” zatwierdzone w programie, który go nie zna.
            throw ApiException.conflict("Artykuł " + product.getName() + " ma już kod PLU. Usunięcie i założenie od "
                    + "nowa zatwierdź w przeglądarce");
        }
        if (Boolean.TRUE.equals(body.textsOnly()) && !textsOnly) {
            throw ApiException.conflict("Artykuł " + product.getName() + " nie ma kodu PLU, więc nie ma Karty PLU "
                    + "do zmiany");
        }
        ProductCodeLink link = null;
        if (scale == null) {
            // Kod 24 bywa już zlecony przy dostawie: zlecenie czeka razem z nim.
            link = scaleCodes.orderedStoreCode(storeId, product.getItm8());
            if (link == null) {
                link = scaleCodes.orderFreeStoreCode(storeId, product.getItm8(), userId);
            }
            scale = link.getEan();
        }
        return requests.save(new PluCodeRequest(storeId, batchId, body.proposalId(), product.getItm8(),
                product.getName(), scale, link == null ? null : link.getId(),
                blank(PluText.composition(body.composition(), null)),
                blank(PluText.clean(body.producer(), PluText.PRODUCER_LENGTH)),
                blank(PluText.clean(body.storage(), PluText.STORAGE_LENGTH)), body.shelfLifeDays(),
                replace, textsOnly, remove, remove ? Set.of() : clear, users.getReferenceById(userId)));
    }

    /** Zlecenia kodów PLU sklepu po kolei: to samo nie pójdzie do dwóch makr. */
    private void lock(UUID storeId) {
        products.lockForImport("plu-code:" + storeId);
    }

    /**
     * Makro Karty PLU dla grup, w których rozliczyły się już wszystkie kody 24: jedno dla wszystkich gotowych zleceń.
     * Zlecenie z niedopiętym kodem dostaje powód i nie zatrzymuje reszty.
     */
    private void advance(UUID storeId, Collection<UUID> batchIds) {
        if (batchIds.isEmpty()) {
            return;
        }
        List<UUID> ready = transaction.execute(status -> {
            lock(storeId);
            List<PluCodeRequest> unsent = requests.findUnsent(batchIds);
            Map<UUID, ProductCodeLink> codes = links.findAllById(unsent.stream().map(PluCodeRequest::getCodeLinkId)
                    .filter(Objects::nonNull).distinct().toList()).stream()
                    .collect(Collectors.toMap(ProductCodeLink::getId, Function.identity()));
            Set<UUID> waiting = new HashSet<>();
            List<PluCodeRequest> linked = new ArrayList<>();
            for (PluCodeRequest request : unsent) {
                ProductCodeLink link = request.getCodeLinkId() == null ? null : codes.get(request.getCodeLinkId());
                String problem = link == null ? null : notLinked(link);
                if (problem != null) {
                    request.failed("Kod 24 nie dopiął się: " + problem);
                } else if (link != null && link.getDoneAt() == null) {
                    waiting.add(request.getBatchId());
                } else {
                    linked.add(request);
                }
            }
            return linked.stream().filter(request -> !waiting.contains(request.getBatchId()))
                    .map(PluCodeRequest::getId).toList();
        });
        if (!ready.isEmpty()) {
            sendSafely(storeId, ready);
        }
    }

    /** Dlaczego kod 24 się nie dopnie bez czyjejś pomocy; {@code null} = dopięty albo jeszcze czeka. */
    private static String notLinked(ProductCodeLink link) {
        if (link.getDoneAt() != null) {
            return null;
        }
        if (link.getCancelledAt() != null) {
            return "dopięcie anulowane";
        }
        if (link.getNoArticleAt() != null) {
            return "karta artykułu w Mercalys była pusta";
        }
        return link.getFailure();
    }

    /** Makro Karty PLU; nieudane zlecenie makra zostaje przy zleceniach jako powód. */
    private void sendSafely(UUID storeId, List<UUID> ids) {
        String problem;
        try {
            transaction.executeWithoutResult(status -> send(storeId, unsent(storeId, ids)));
            return;
        } catch (ApiException e) {
            problem = "Makro nie ruszyło: " + e.getMessage();
        } catch (RuntimeException e) {
            // Bez powodu zlecenia czekałyby bez końca: nikt ich już nie wyśle drugi raz.
            log.warn("Makro kodów PLU w sklepie {}", storeId, e);
            problem = "Makro nie ruszyło, spróbuj ponownie";
        }
        String reason = problem;
        transaction.executeWithoutResult(status -> unsent(storeId, ids).forEach(request -> request.failed(reason)));
    }

    private List<PluCodeRequest> unsent(UUID storeId, List<UUID> ids) {
        lock(storeId);
        return requests.findAllById(ids).stream()
                .filter(request -> request.getMacroJobId() == null && request.getCancelledAt() == null
                        && request.getFailure() == null && request.getDoneAt() == null)
                .sorted(Comparator.comparing(PluCodeRequest::getCreatedAt).thenComparing(PluCodeRequest::getId))
                .toList();
    }

    private void send(UUID storeId, List<PluCodeRequest> waiting) {
        List<PluCodeRequest> sent = new ArrayList<>();
        List<PluCardMacro.Card> cards = new ArrayList<>();
        for (PluCodeRequest request : waiting) {
            try {
                cards.add(card(request));
                sent.add(request);
            } catch (ApiException e) {
                // Np. artykuł usunięty z kartoteki: reszta idzie bez niego.
                request.failed("Makro nie ruszyło: " + e.getMessage());
            }
        }
        if (cards.isEmpty()) {
            return;
        }
        boolean textsOnly = cards.stream().allMatch(PluCardMacro.Card::textsOnly);
        boolean remove = cards.stream().allMatch(PluCardMacro.Card::remove);
        String title = cards.size() == 1
                ? (remove ? "Usunięcie PLU · " : textsOnly ? "Karta PLU · " : "Kod PLU · ") + cards.getFirst().name()
                : (remove ? "Usunięcie PLU (" : textsOnly ? "Karty PLU (" : "Kody PLU (") + cards.size() + ")";
        AgentMacroApi.Job job = macros.pluCards(storeId, title, PluCardMacro.buildAll(cards), cards.size(),
                sent.getFirst().getCreatedBy().getId());
        sent.forEach(request -> request.sent(job.id()));
    }

    private PluCardMacro.Card card(PluCodeRequest request) {
        Product product = article(request.getStoreId(), request.getItm8());
        String cardEan = thirteen(product.getEan());
        boolean extraCode = !request.getScaleEan().equals(cardEan);
        PluSections.Section section = sections.of(product);
        return new PluCardMacro.Card(request.getScaleEan(), product.getName(), request.getComposition(),
                request.getProducer(), request.getStorage(), request.getShelfLifeDays(), section.number(),
                section.labelFormat(), extraCode ? cardEan : null, extraCode ? product.getItm8() : null,
                request.isReplacePlu(), request.isTextsOnly(), request.getClearFields(), request.isRemovePlu());
    }

    /** Kody 24 rozliczone po makrze dopięcia: grupy, które na nie czekały, mogą ruszyć z makrem Karty PLU. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void afterLinks(ProductCodeLinkService.Settled event) {
        Thread.ofVirtual().name("plu-code-links").start(() -> {
            try {
                settleLinks(event);
            } catch (RuntimeException e) {
                log.warn("Kod PLU po dopięciu kodów w sklepie {}", event.storeId(), e);
            }
        });
    }

    void settleLinks(ProductCodeLinkService.Settled event) {
        Set<UUID> ids = new HashSet<>(event.linked());
        ids.addAll(event.failed().keySet());
        if (ids.isEmpty()) {
            return;
        }
        List<UUID> batches = transaction.execute(status -> requests.findBatchIdsByLinks(ids));
        if (batches.isEmpty()) {
            return;
        }
        advance(event.storeId(), batches);
        live.publish(event.storeId(), TOPIC, Map.of());
    }

    /** Koniec makra Karty PLU: każdy artykuł ma swój wynik, także gdy makro stanęło na jednym z nich. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() != AgentMacroKind.PLU_CARD) {
            return;
        }
        Thread.ofVirtual().name("plu-code-" + event.jobId()).start(() -> {
            try {
                settleMacro(event);
            } catch (RuntimeException e) {
                log.warn("Kod PLU po makrze {}", event.jobId(), e);
            }
        });
    }

    private void settleMacro(AgentMacroService.MacroEnded event) {
        UUID[] pricesFor = {null};
        boolean found = Boolean.TRUE.equals(transaction.execute(status -> {
            List<PluCodeRequest> sent = requests.findByMacroJobIdOrderByCreatedAtAscIdAsc(event.jobId());
            if (sent.isEmpty()) {
                return false;
            }
            AgentMacroJob job = jobs.findById(event.jobId()).orElseThrow();
            Map<String, String> outcomes = PluCardMacro.outcomes(job.getResultMessage());
            // Błąd kliknięcia gubi podsumowanie odtwarzacza: wtedy o gotowym artykule mówi liczba skończonych kroków.
            Set<String> finished = Set.copyOf(MacroSteps.finished(job.getMacro(), job.getStepsDone()));
            for (PluCodeRequest request : sent) {
                if (outcomes.containsKey(request.getScaleEan())) {
                    request.done(outcomes.get(request.getScaleEan()));
                } else if (finished.contains(PluCardMacro.step(request.getScaleEan()))) {
                    request.done(null);
                } else if (event.status() == AgentMacroStatus.DONE && sent.size() == 1) {
                    request.done(request.isRemovePlu() ? null : pluCode(macros.peek(event.storeId(), event.jobId())));
                } else {
                    request.failed(unfinished(event.status()));
                }
                if (request.getDoneAt() != null && event.status() != AgentMacroStatus.DONE) {
                    pricesFor[0] = request.getCreatedBy().getId();
                }
            }
            return true;
        }));
        if (!found) {
            return;
        }
        live.publish(event.storeId(), TOPIC, Map.of());
        if (pricesFor[0] != null) {
            // Makro stanęło, zanim wysłało ceny: gotowe artykuły nie czekają, aż ktoś ponowi resztę.
            try {
                transaction.executeWithoutResult(status -> pendingLabels.runForNewArticle(event.storeId(),
                        pricesFor[0]));
            } catch (ApiException e) {
                log.info("Ceny na kasy po kodach PLU w sklepie {} nie ruszyły: {}", event.storeId(), e.getMessage());
            }
        }
    }

    private static String unfinished(AgentMacroStatus status) {
        return switch (status) {
            case CANCELLED -> "Makro anulowane";
            case NO_COMPUTER -> "Żaden komputer sklepu nie był wolny";
            case DONE -> "Makro skończyło się bez tego artykułu";
            default -> "Makro przerwane, zanim skończyło ten artykuł (protokół w Agencie sklepu)";
        };
    }

    /** „Ponów” jednego zlecenia. */
    public PluCodeResponse retry(UUID storeId, UUID id, UUID userId) {
        return retryAll(storeId, List.of(id), userId).getFirst();
    }

    /**
     * „Ponów”, też kilku naraz: niedopięte kody 24 jeszcze raz do jednego makra dopięcia, a potem jedno makro Karty PLU.
     * Wszystkie zlecenia muszą czekać na ponowienie.
     */
    public List<PluCodeResponse> retryAll(UUID storeId, List<UUID> ids, UUID userId) {
        Set<UUID> batches = new LinkedHashSet<>();
        Set<UUID> codes = new LinkedHashSet<>();
        transaction.executeWithoutResult(status -> {
            lock(storeId);
            for (UUID id : new LinkedHashSet<>(ids)) {
                PluCodeRequest request = active(storeId, id);
                if (!status(request, job(request)).equals("FAILED")) {
                    throw ApiException.conflict("To zlecenie nie czeka na ponowienie");
                }
                request.retried();
                batches.add(request.getBatchId());
                // Kod, który już czeka na makro albo w nim jest, zlecenie dogoni samo.
                if (request.getCodeLinkId() != null) {
                    links.findById(request.getCodeLinkId())
                            .filter(link -> link.getDoneAt() == null && link.getCancelledAt() == null
                                    && link.getNoArticleAt() == null && link.getFailure() != null)
                            .ifPresent(link -> codes.add(link.getId()));
                }
            }
        });
        if (!codes.isEmpty()) {
            codes.forEach(link -> codeLinkMacros.requeue(storeId, link));
            codeLinkMacros.start(storeId, userId, codes);
        }
        advance(storeId, batches);
        live.publish(storeId, TOPIC, Map.of());
        return ids.stream().map(id -> get(storeId, id)).toList();
    }

    /**
     * Anulowanie (znacznik): makro, które jeszcze nie ruszyło, też. Kod 24 zostaje zlecony („Kody do dopięcia”), bo
     * mogła go zlecić dostawa, a sam dodatkowy kod niczego nie zmienia. Pozostałe artykuły z tego samego makra idą
     * dalej nowym makrem.
     */
    public PluCodeResponse cancel(UUID storeId, UUID id, UUID userId) {
        Set<UUID> batches = new HashSet<>();
        transaction.executeWithoutResult(status -> {
            lock(storeId);
            PluCodeRequest request = load(storeId, id);
            if (request.getCancelledAt() != null) {
                return;
            }
            batches.add(request.getBatchId());
            AgentMacroApi.Job job = job(request);
            if (job != null && AgentMacroStatus.valueOf(job.status()) == AgentMacroStatus.RUNNING) {
                throw ApiException.conflict("Makro już działa na komputerze sklepu. Zatrzymać je można tylko tam "
                        + "(Esc).");
            }
            if (job != null && QUEUED.contains(AgentMacroStatus.valueOf(job.status()))) {
                requests.findByMacroJobIdOrderByCreatedAtAscIdAsc(job.id()).stream()
                        .filter(other -> !other.getId().equals(id) && other.getCancelledAt() == null)
                        .forEach(other -> {
                            other.unsent();
                            batches.add(other.getBatchId());
                        });
                macros.cancel(storeId, job.id(), userId);
            }
            request.cancel(users.getReferenceById(userId));
        });
        // Grupa mogła czekać tylko na kod 24 tego artykułu.
        advance(storeId, batches);
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    /** „Przywróć”: zlecenie wraca jako nieudane, a „Ponów” zleca je jeszcze raz. */
    public PluCodeResponse restore(UUID storeId, UUID id) {
        transaction.executeWithoutResult(status -> {
            PluCodeRequest request = load(storeId, id);
            if (request.getCancelledAt() == null) {
                return;
            }
            for (PluCodeRequest other : requests.findActiveByItm8(storeId, request.getItm8())) {
                String state = status(other, job(other));
                if (!state.equals("DONE") && !state.equals("FAILED")) {
                    throw ApiException.conflict("Kod PLU dla tego artykułu jest już zakładany innym zleceniem");
                }
            }
            request.restore();
            if (status(request, job(request)).equals("DONE")) {
                return;
            }
            request.failed("Zlecenie przywrócone: kliknij „Ponów”");
        });
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    /**
     * Cenówki z kodami 24 gotowych kodów PLU, w jednym pliku. Przeglądarka zapisuje je sama w folderze plików, a telefon
     * go nie ma, więc plik idzie kolejką na komputer sklepu.
     */
    public void queueLabels(UUID storeId, List<UUID> ids, UUID userId, String username) {
        transaction.executeWithoutResult(status -> {
            List<LabelFile.Line> labels = new LinkedHashSet<>(ids).stream().map(id -> {
                PluCodeRequest request = active(storeId, id);
                if (request.isTextsOnly() || request.isRemovePlu() || !status(request, job(request)).equals("DONE")) {
                    throw ApiException.conflict("Kod PLU artykułu " + request.getName() + " nie jest jeszcze założony");
                }
                return new LabelFile.Line(request.getScaleEan(), 1);
            }).toList();
            fileQueue.add(storeId, DefaultFolders.PROTO, "Protokół", null, null, LabelFile.fileName(username, null),
                    LabelFile.content(labels), userId);
        });
    }

    public PluCodeResponse get(UUID storeId, UUID id) {
        return transaction.execute(status -> response(load(storeId, id)));
    }

    /** Najnowsze zlecenie każdej propozycji asystenta. */
    public Map<UUID, PluCodeResponse> forProposals(UUID storeId, Collection<UUID> proposalIds) {
        if (proposalIds.isEmpty()) {
            return Map.of();
        }
        return transaction.execute(status -> {
            Map<UUID, PluCodeResponse> result = new LinkedHashMap<>();
            for (PluCodeRequest request : requests.findByProposals(storeId, proposalIds)) {
                if (!result.containsKey(request.getProposalId())) {
                    result.put(request.getProposalId(), response(request));
                }
            }
            return result;
        });
    }

    /**
     * Okno „Zmień Kartę PLU” na karcie artykułu. Teksty pochodzą z naszych udanych zleceń (z asystenta, karty artykułu
     * i zdjęcia etykiety): każde pole z najnowszego, które je zmieniło, bo jedno zlecenie zmienia czasem samo jedno pole.
     */
    public PluCardArticle cardArticle(UUID storeId, String itm8) {
        return transaction.execute(status -> {
            Product product = article(storeId, itm8);
            List<PluCodeRequest> ordered = requests.findActiveByItm8(storeId, product.getItm8());
            List<SentTexts> sent = new ArrayList<>();
            Instant removedAt = null;
            for (PluCodeRequest request : ordered) {
                if (!status(request, job(request)).equals("DONE")) {
                    continue;
                }
                if (request.isRemovePlu()) {
                    // Z kodem PLU zniknęła też jego Karta PLU.
                    removedAt = request.getCreatedAt();
                    break;
                }
                sent.add(new SentTexts(request.getCreatedAt(), request.getComposition(), request.getProducer(),
                        request.getStorage(), days(request.getShelfLifeDays()), request.getClearFields()));
            }
            if (!product.isPending()) {
                for (PluCardRequestRepository.SentCard card : cardRequests.findSentCards(storeId, product.getId())) {
                    if (removedAt == null || card.getSentAt().isAfter(removedAt)) {
                        sent.add(new SentTexts(card.getSentAt(), card.getComposition(), card.getProducer(),
                                card.getStorage(), days(card.getProductType() == PluProductType.OTHER
                                        ? card.getOtherShelfLifeDays() : card.getProductType().shelfLifeDays()),
                                Set.of()));
                    }
                }
            }
            sent.sort(Comparator.comparing(SentTexts::sentAt).reversed());
            ArticlePlu plu = article(storeId, product);
            return new PluCardArticle(product.getItm8(), product.getName(), plu == null ? null : plu.pluCode(),
                    scaleCode(storeId, product),
                    latest(sent, PluCardField.COMPOSITION, SentTexts::composition),
                    latest(sent, PluCardField.PRODUCER, SentTexts::producer),
                    latest(sent, PluCardField.STORAGE, SentTexts::storage),
                    latest(sent, PluCardField.SHELF_LIFE, SentTexts::shelfLifeDays),
                    ordered.isEmpty() ? null : response(ordered.getFirst()));
        });
    }

    private record SentTexts(Instant sentAt, String composition, String producer, String storage, String shelfLifeDays,
            Set<PluCardField> cleared) {
    }

    private static String days(Integer days) {
        return days == null ? null : days.toString();
    }

    /** Najnowsza wartość pola; {@code null}, gdy pola nikt nie wpisał albo ostatnio je wyczyszczono. */
    private static PluCardArticle.Sent latest(List<SentTexts> sent, PluCardField field,
            Function<SentTexts, String> value) {
        for (SentTexts texts : sent) {
            if (blank(value.apply(texts)) != null) {
                return new PluCardArticle.Sent(value.apply(texts), texts.sentAt());
            }
            if (texts.cleared().contains(field)) {
                return null;
            }
        }
        return null;
    }

    /** Kod PLU jednego artykułu z kodem 24 z kartoteki; {@code null} = nie ma go w kartotece. */
    public ArticlePlu article(UUID storeId, Product product) {
        ArticlePlu plu = product.isPending()
                ? transaction.execute(status -> plu(product, requests.findActiveByItm8s(storeId,
                        List.of(product.getItm8()))))
                : forArticles(storeId, List.of(product.getItm8())).get(product.getItm8());
        String scale = scaleCode(storeId, product);
        return plu == null || scale == null ? plu
                : new ArticlePlu(plu.pluCode(), scale, plu.state(), plu.failure());
    }

    /**
     * Kody PLU artykułów z kartoteki (klucz: ITM8). Numer założony po ostatnim raporcie kartoteki jest już tutaj,
     * zanim przyjdzie w raporcie; pusty PLU w raporcie go nie kasuje. Kod 24 tylko ze zleceń.
     */
    public Map<String, ArticlePlu> forArticles(UUID storeId, Collection<String> itm8s) {
        if (itm8s.isEmpty()) {
            return Map.of();
        }
        return transaction.execute(status -> {
            Map<String, List<PluCodeRequest>> ordered = requests.findActiveByItm8s(storeId, itm8s).stream()
                    .collect(Collectors.groupingBy(PluCodeRequest::getItm8));
            Map<String, ArticlePlu> result = new LinkedHashMap<>();
            for (Product product : products.findByStoreIdAndItm8In(storeId, itm8s)) {
                result.put(product.getItm8(), plu(product, ordered.getOrDefault(product.getItm8(), List.of())));
            }
            return result;
        });
    }

    private ArticlePlu plu(Product product, List<PluCodeRequest> ordered) {
        String reported = product.getPlu() == null ? "" : product.getPlu().strip().replaceFirst("^0+", "");
        PluCodeResponse latest = ordered.isEmpty() ? null : response(ordered.getFirst());
        String code = reported.isEmpty() ? null : reported;
        for (PluCodeRequest request : ordered) {
            PluCodeResponse made = response(request);
            if (request.isRemovePlu() && made.status().equals("DONE")) {
                // Numer z raportu sprzed usunięcia już nie obowiązuje.
                if (!reportedAfter(product, request)) {
                    code = null;
                }
                break;
            }
            if (made.pluCode() != null) {
                code = code == null || !reportedAfter(product, request) ? made.pluCode() : code;
                break;
            }
        }
        if (latest != null && !latest.status().equals("DONE")) {
            return new ArticlePlu(code, latest.scaleEan(), latest.status(), latest.failure());
        }
        String state = code == null && ordered.stream().findFirst().map(PluCodeRequest::isRemovePlu).orElse(false) ? "NONE"
                : code != null || latest != null ? "DONE" : product.getPlu() == null ? "UNKNOWN" : "NONE";
        return new ArticlePlu(code, latest == null ? null : latest.scaleEan(), state, null);
    }

    /** Raport kartoteki z tym artykułem jest nowszy niż założenie PLU (bez daty: niż samo zlecenie). */
    private static boolean reportedAfter(Product product, PluCodeRequest request) {
        if (product.getLastSeenImport() == null || product.getLastSeenImport().getReportGeneratedAt() == null) {
            return false;
        }
        Instant made = request.getDoneAt() != null ? request.getDoneAt() : request.getCreatedAt();
        return product.getLastSeenImport().getReportGeneratedAt().atZone(StoreTime.ZONE).toInstant().isAfter(made);
    }

    private PluCodeResponse response(PluCodeRequest request) {
        AgentMacroApi.Job job = job(request);
        String status = status(request, job);
        String failure = request.getFailure();
        if (failure == null && request.getCodeLinkId() != null && request.getMacroJobId() == null) {
            // Kod 24 dopina makro dopięcia: jego powód (np. przerwane) widać, zanim ktoś ponowi.
            failure = links.findById(request.getCodeLinkId()).map(ProductCodeLink::getFailure).orElse(null);
        }
        return mapper.toResponse(request, status, status.equals("DONE") ? pluCode(request, job) : null, failure, job);
    }

    /** Numer PLU zapisany przy zleceniu, a tuż po makrze i przy starszych zleceniach z wyniku makra. */
    private static String pluCode(PluCodeRequest request, AgentMacroApi.Job job) {
        if (request.isRemovePlu()) {
            return null;
        }
        if (request.getPluCode() != null || job == null) {
            return request.getPluCode();
        }
        String read = PluCardMacro.outcomes(job.message()).get(request.getScaleEan());
        return read != null ? blank(read) : job.itemCount() == 1 ? pluCode(job) : null;
    }

    /** Kod PLU: ostatni odczyt makra (nowy kod = nadany numer klawisza wagi, istniejący = kod z karty). */
    static String pluCode(AgentMacroApi.Job job) {
        if (job == null || job.codes() == null || job.codes().isEmpty()) {
            return null;
        }
        String code = job.codes().getLast().strip().replaceFirst("^0+", "");
        return code.isEmpty() ? null : code;
    }

    static String status(PluCodeRequest request, AgentMacroApi.Job job) {
        if (request.getCancelledAt() != null) {
            return "CANCELLED";
        }
        if (request.getDoneAt() != null) {
            return "DONE";
        }
        if (request.getFailure() != null) {
            return "FAILED";
        }
        if (job == null) {
            return "LINKING";
        }
        AgentMacroStatus status = AgentMacroStatus.valueOf(job.status());
        if (QUEUED.contains(status)) {
            return "WAITING";
        }
        if (status == AgentMacroStatus.RUNNING) {
            return "RUNNING";
        }
        return status == AgentMacroStatus.DONE ? "DONE" : "FAILED";
    }

    private AgentMacroApi.Job job(PluCodeRequest request) {
        return request.getMacroJobId() == null ? null : macros.peek(request.getStoreId(), request.getMacroJobId());
    }

    /** Artykuł z najnowszego raportu kartoteki albo potwierdzony po nim (wtedy {@code itm8} to jego EAN). */
    private Product article(UUID storeId, String itm8) {
        String code = itm8.strip();
        String padded = code.length() < ITM8_LENGTH ? "0".repeat(ITM8_LENGTH - code.length()) + code : code;
        Product product = products.findByStoreIdAndItm8(storeId, padded).orElse(null);
        if (product == null) {
            ProductDraft draft = drafts.findPendingByEans(storeId, List.of(padded.replaceFirst("^0+", ""))).stream()
                    .findFirst().orElse(null);
            if (draft != null) {
                return PendingProduct.of(draft);
            }
            // Zlecenie sprzed raportu, w którym artykuł dostał ITM8.
            List<ProductCodeLinkService.CodeOwner> owners = codeLinks.owners(storeId, padded);
            product = owners.size() != 1 ? null
                    : products.findByStoreIdAndItm8(storeId, owners.getFirst().itm8()).orElse(null);
        }
        if (product == null) {
            throw ApiException.notFound("W kartotece nie ma artykułu " + code);
        }
        UUID newest = imports.findNewestReportIds(storeId, Limit.of(1)).stream().findFirst().orElse(null);
        if (newest == null || product.getLastSeenImport() == null
                || !newest.equals(product.getLastSeenImport().getId())) {
            throw ApiException.conflict("Artykułu " + product.getName()
                    + " nie ma w najnowszym raporcie kartoteki (usunięty w Mercalys)");
        }
        if (product.getEan() == null || product.getEan().isBlank()) {
            throw ApiException.conflict("Artykuł " + product.getName() + " nie ma w kartotece EAN-u, po którym "
                    + "makro otworzy jego kartę");
        }
        return product;
    }

    private PluCodeRequest load(UUID storeId, UUID id) {
        return requests.findByIdAndStoreId(id, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiego zlecenia kodu PLU"));
    }

    private PluCodeRequest active(UUID storeId, UUID id) {
        PluCodeRequest request = load(storeId, id);
        if (request.getCancelledAt() != null) {
            throw ApiException.conflict("To zlecenie jest anulowane");
        }
        return request;
    }

    private static String thirteen(String ean) {
        String code = ean == null ? "" : ean.strip().replaceFirst("^0+", "");
        return code.length() >= ITM8_LENGTH ? code : "0".repeat(ITM8_LENGTH - code.length()) + code;
    }

    private static String blank(String text) {
        return text == null || text.isBlank() ? null : text;
    }
}
