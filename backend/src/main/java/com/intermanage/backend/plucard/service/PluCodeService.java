package com.intermanage.backend.plucard.service;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.plucard.component.PluCardMacro;
import com.intermanage.backend.plucard.component.PluText;
import com.intermanage.backend.plucard.dto.PluCodeCreateRequest;
import com.intermanage.backend.plucard.dto.PluCodeResponse;
import com.intermanage.backend.plucard.entity.PluCodeRequest;
import com.intermanage.backend.plucard.mapper.PluCodeMapper;
import com.intermanage.backend.plucard.repository.PluCodeRequestRepository;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.entity.ProductCodeLink;
import com.intermanage.backend.product.repository.ProductCodeLinkRepository;
import com.intermanage.backend.product.repository.ProductImportRepository;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.product.service.ProductCodeLinkMacroService;
import com.intermanage.backend.product.service.ProductCodeLinkService;

/**
 * Kod PLU dla artykułu na prośbę z asystenta AI („dodaj kod PLU”). PLU powstaje na kodzie 24 artykułu; artykuł bez
 * kodu 24 dostaje najpierw pierwszy wolny kod 24 przez makro dopięcia kodów ({@code CODE_LINK}), a dopiero po
 * dopięciu ({@link ProductCodeLinkService.Settled}) rusza makro Karty PLU ({@link PluCardMacro}, rodzaj
 * {@code PLU_CARD}): kod PLU wagi z sekcji, teksty Karty PLU z odczytu etykiety, „KOD: &lt;PLU&gt;” i format etykiety.
 * Kod PLU odczytany przez makro wraca do kafelka pod odpowiedzią, a tam osoba decyduje, czy utworzyć cenówki. Po
 * makrze serwer nie drukuje oczekujących etykiet sam (inaczej niż Karta PLU z telefonu).
 */
@Service
public class PluCodeService {

    private static final Logger log = LoggerFactory.getLogger(PluCodeService.class);
    static final String TOPIC = "plu-codes";
    private static final int ITM8_LENGTH = 13;
    private static final Set<AgentMacroStatus> QUEUED = Set.of(AgentMacroStatus.QUEUED, AgentMacroStatus.OFFERED);

    private final PluCodeRequestRepository requests;
    private final ProductRepository products;
    private final ProductImportRepository imports;
    private final ScaleCodeService scaleCodes;
    private final ProductCodeLinkRepository links;
    private final ProductCodeLinkMacroService codeLinkMacros;
    private final AgentMacroService macros;
    private final AppUserRepository users;
    private final PluCodeMapper mapper;
    private final LiveEvents live;
    private final TransactionTemplate transaction;
    private final String section;
    private final String labelFormat;

    public PluCodeService(PluCodeRequestRepository requests, ProductRepository products,
            ProductImportRepository imports, ScaleCodeService scaleCodes, ProductCodeLinkRepository links,
            ProductCodeLinkMacroService codeLinkMacros, AgentMacroService macros, AppUserRepository users,
            PluCodeMapper mapper, LiveEvents live, TransactionTemplate transaction, @Value("${app.plu-card.section:1}") String section,
            @Value("${app.plu-card.label-format:83}") String labelFormat) {
        this.requests = requests;
        this.products = products;
        this.imports = imports;
        this.scaleCodes = scaleCodes;
        this.links = links;
        this.codeLinkMacros = codeLinkMacros;
        this.macros = macros;
        this.users = users;
        this.mapper = mapper;
        this.live = live;
        this.transaction = transaction;
        this.section = section;
        this.labelFormat = labelFormat;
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

    /**
     * „Tak, załóż”: zlecenie i od razu dopięcie wolnego kodu 24 albo makro Karty PLU. Makro, które nie ruszy (np.
     * wyłączone makra z przeglądarki), zostawia zlecenie z powodem do „Ponów”.
     */
    public PluCodeResponse create(UUID storeId, PluCodeCreateRequest body, UUID userId) {
        UUID id = transaction.execute(status -> {
            products.lockForImport("plu-code:" + storeId);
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
            ProductCodeLink link = null;
            if (scale == null) {
                // Kod 24 bywa już zlecony przy dostawie: zlecenie czeka razem z nim.
                link = scaleCodes.orderedStoreCode(storeId, product.getItm8());
                if (link == null) {
                    link = scaleCodes.orderFreeStoreCode(storeId, product.getItm8(), userId);
                }
                scale = link.getEan();
            }
            return requests.save(new PluCodeRequest(storeId, body.proposalId(), product.getItm8(), product.getName(),
                    scale, link == null ? null : link.getId(),
                    blank(PluText.composition(body.composition(), null)),
                    blank(PluText.clean(body.producer(), PluText.PRODUCER_LENGTH)),
                    blank(PluText.clean(body.storage(), PluText.STORAGE_LENGTH)), body.shelfLifeDays(),
                    users.getReferenceById(userId))).getId();
        });
        PluCodeRequest saved = transaction.execute(status -> load(storeId, id));
        if (saved.getCodeLinkId() != null) {
            codeLinkMacros.start(storeId, userId);
            failIfLinkFailed(storeId, id);
        } else {
            sendSafely(storeId, id, userId);
        }
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    /** Dopięcie kodu 24 nie ruszyło (np. wyłączone makra z przeglądarki): zlecenie dostaje ten sam powód. */
    private void failIfLinkFailed(UUID storeId, UUID id) {
        transaction.executeWithoutResult(status -> {
            PluCodeRequest request = load(storeId, id);
            links.findById(request.getCodeLinkId())
                    .filter(link -> link.getFailure() != null && link.getJobId() == null)
                    .ifPresent(link -> request.failed("Kod 24 nie dopiął się: " + link.getFailure()));
        });
    }

    /** Makro Karty PLU; nieudane zlecenie makra zostaje przy zleceniu jako powód. */
    private void sendSafely(UUID storeId, UUID id, UUID userId) {
        try {
            transaction.executeWithoutResult(status -> send(load(storeId, id), userId));
        } catch (ApiException e) {
            transaction.executeWithoutResult(status -> load(storeId, id).failed("Makro nie ruszyło: "
                    + e.getMessage()));
        } catch (RuntimeException e) {
            // Bez tego zlecenie czekałoby bez końca: nikt go już nie wyśle drugi raz.
            log.warn("Makro kodu PLU w sklepie {}", storeId, e);
            transaction.executeWithoutResult(status -> load(storeId, id).failed("Makro nie ruszyło, spróbuj ponownie"));
        }
    }

    private void send(PluCodeRequest request, UUID userId) {
        Product product = article(request.getStoreId(), request.getItm8());
        String cardEan = thirteen(product.getEan());
        boolean extraCode = !request.getScaleEan().equals(cardEan);
        String macro = PluCardMacro.build(new PluCardMacro.Card(request.getScaleEan(), product.getName(),
                request.getComposition(), request.getProducer(), request.getStorage(), request.getShelfLifeDays(),
                section, labelFormat, extraCode ? cardEan : null, extraCode ? product.getItm8() : null));
        AgentMacroApi.Job job = macros.pluCard(request.getStoreId(), "Kod PLU · " + product.getName(), macro,
                request.getScaleEan(), userId);
        request.sent(job.id());
    }

    /** Kody 24 rozliczone po makrze dopięcia: dopięty = makro Karty PLU, niedopięty = zlecenie z powodem. */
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
        java.util.Set<UUID> ids = new java.util.HashSet<>(event.linked());
        ids.addAll(event.failed().keySet());
        if (ids.isEmpty()) {
            return;
        }
        List<PluCodeRequest> waiting = transaction.execute(status -> requests.findWaitingForLinks(ids).stream()
                .filter(request -> request.getFailure() == null).toList());
        if (waiting.isEmpty()) {
            return;
        }
        for (PluCodeRequest request : waiting) {
            if (event.linked().contains(request.getCodeLinkId())) {
                sendSafely(request.getStoreId(), request.getId(), request.getCreatedBy().getId());
            } else {
                String reason = event.failed().get(request.getCodeLinkId());
                transaction.executeWithoutResult(status -> load(request.getStoreId(), request.getId())
                        .failed("Kod 24 nie dopiął się: " + (reason == null ? "makro pominęło kod" : reason)));
            }
        }
        live.publish(event.storeId(), TOPIC, Map.of());
    }

    /** Koniec makra Karty PLU zlecenia: błąd zostaje przy zleceniu, kod PLU czyta się z wyniku przy odczycie. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() != AgentMacroKind.PLU_CARD) {
            return;
        }
        Thread.ofVirtual().name("plu-code-" + event.jobId()).start(() -> {
            try {
                boolean found = Boolean.TRUE.equals(transaction.execute(status -> requests
                        .findByMacroJobId(event.jobId()).map(request -> {
                            if (event.status() != AgentMacroStatus.DONE) {
                                request.failed(switch (event.status()) {
                                    case CANCELLED -> "Makro anulowane";
                                    case NO_COMPUTER -> "Żaden komputer sklepu nie był wolny";
                                    default -> "Makro przerwane (protokół w Agencie sklepu)";
                                });
                            }
                            return true;
                        }).orElse(false)));
                if (found) {
                    live.publish(event.storeId(), TOPIC, Map.of());
                }
            } catch (RuntimeException e) {
                log.warn("Kod PLU po makrze {}", event.jobId(), e);
            }
        });
    }

    /** „Ponów”: nieudane dopięcie kodu 24 jeszcze raz do makra dopięcia, inaczej makro Karty PLU jeszcze raz. */
    public PluCodeResponse retry(UUID storeId, UUID id, UUID userId) {
        UUID linkToRetry = transaction.execute(status -> {
            PluCodeRequest request = active(storeId, id);
            if (!status(request, job(request)).equals("FAILED")) {
                throw ApiException.conflict("To zlecenie nie czeka na ponowienie");
            }
            request.retried();
            ProductCodeLink link = request.getCodeLinkId() == null ? null
                    : links.findById(request.getCodeLinkId()).orElse(null);
            return link != null && link.getDoneAt() == null && link.getCancelledAt() == null ? link.getId() : null;
        });
        if (linkToRetry != null) {
            try {
                codeLinkMacros.retry(storeId, linkToRetry, userId);
                failIfLinkFailed(storeId, id);
            } catch (ApiException e) {
                // Kod nie czeka na ponowienie (pusta karta artykułu, już w makrze): powód zostaje przy zleceniu.
                transaction.executeWithoutResult(status -> load(storeId, id).failed("Kod 24 nie dopiął się: "
                        + e.getMessage()));
            }
        } else {
            sendSafely(storeId, id, userId);
        }
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    /**
     * Anulowanie (znacznik): makro, które jeszcze nie ruszyło, też. Kod 24 zostaje zlecony („Kody do dopięcia”), bo
     * mogła go zlecić dostawa, a sam dodatkowy kod niczego nie zmienia.
     */
    public PluCodeResponse cancel(UUID storeId, UUID id, UUID userId) {
        transaction.executeWithoutResult(status -> {
            PluCodeRequest request = load(storeId, id);
            if (request.getCancelledAt() != null) {
                return;
            }
            AgentMacroApi.Job job = job(request);
            if (job != null && AgentMacroStatus.valueOf(job.status()) == AgentMacroStatus.RUNNING) {
                throw ApiException.conflict("Makro już działa na komputerze sklepu. Zatrzymać je można tylko tam "
                        + "(Esc).");
            }
            if (job != null && QUEUED.contains(AgentMacroStatus.valueOf(job.status()))) {
                macros.cancel(storeId, job.id(), userId);
            }
            request.cancel(users.getReferenceById(userId));
        });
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

    private PluCodeResponse response(PluCodeRequest request) {
        AgentMacroApi.Job job = job(request);
        String status = status(request, job);
        String failure = request.getFailure();
        if (failure == null && request.getCodeLinkId() != null && request.getMacroJobId() == null) {
            // Kod 24 dopina makro dopięcia: jego powód (np. przerwane) widać, zanim ktoś ponowi.
            failure = links.findById(request.getCodeLinkId()).map(ProductCodeLink::getFailure).orElse(null);
        }
        return mapper.toResponse(request, status, status.equals("DONE") ? pluCode(job) : null, failure, job);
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
        if (request.getFailure() != null) {
            return "FAILED";
        }
        if (job == null) {
            return request.getCodeLinkId() != null ? "LINKING" : "FAILED";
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

    /** Artykuł z najnowszego raportu kartoteki. */
    private Product article(UUID storeId, String itm8) {
        String code = itm8.strip();
        String padded = code.length() < ITM8_LENGTH ? "0".repeat(ITM8_LENGTH - code.length()) + code : code;
        Product product = products.findByStoreIdAndItm8(storeId, padded)
                .orElseThrow(() -> ApiException.notFound("W kartotece nie ma artykułu " + code));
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
