package com.intermanage.backend.agent.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentFeature;
import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.entity.StoreAgentFeature;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.agent.repository.StoreAgentFeatureRepository;
import com.intermanage.backend.agent.repository.StoreAgentRepository;
import com.intermanage.backend.auth.entity.PermissionCategory;
import com.intermanage.backend.auth.entity.PermissionLevel;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.repository.UserStoreRoleRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.component.CorrectionMacro;
import com.intermanage.backend.dataentry.component.CorrectionPlan;
import com.intermanage.backend.dataentry.component.ProductCodeSources;
import com.intermanage.backend.dataentry.dto.CorrectionDelivery;
import com.intermanage.backend.dataentry.dto.DataEntryInvoice;
import com.intermanage.backend.dataentry.entity.InvoiceMarkKind;
import com.intermanage.backend.dataentry.service.DataEntryCorrectionService;
import com.intermanage.backend.dataentry.service.DataEntryInvoiceService;
import com.intermanage.backend.dataentry.service.DataEntryService;
import com.intermanage.backend.ksef.entity.KsefInvoice;
import com.intermanage.backend.ksef.repository.KsefInvoiceSearch;
import com.intermanage.backend.ksef.service.KsefInvoiceService;
import com.intermanage.backend.push.service.PushService;
import com.intermanage.backend.store.entity.Store;

/**
 * Korekta bonu w Mercalys na komputerze sklepu, bez pytania przed „Zakończ” (makro {@link CorrectionMacro}).
 *
 * <p><b>Z przeglądarki</b> ({@link #run}): okno makra korekty wysyła pozycje z planu, który pracownik widzi, a wydruk
 * wybiera przed zleceniem. Zatwierdzenie jest na stronie, bo zakończenia protokołu nie da się cofnąć.
 *
 * <p><b>Automat korekt</b> ({@link AgentFeature#CORRECTION_MACRO}, domyślnie wyłączony): co
 * {@code app.agent.correction-macro.check-interval} serwer bierze korekty z KSeF, które czekają w sklepie na wczytanie
 * i przyszły po włączeniu automatu, i liczy plan jak przeglądarka ({@link CorrectionPlan}). Makro idzie tylko wtedy,
 * gdy wszystko się zgadza: bon faktury korygowanej jest w raportach (jeden, a przy kilku te z artykułami korekty),
 * każda zmieniona pozycja jest na bonie, ilości „przed korektą” są jak na bonie, żadna pozycja nie dochodzi do bonu
 * i nic nie zostaje pominięte. Inaczej korekta czeka na człowieka (i na kolejny raport dokumentów, który może
 * przynieść bon). Jedna korekta naraz; korekty nikt nie wprowadzi dwa razy, bo zlecenie ma id faktury, a udane oznacza
 * fakturę jako wczytaną. Makro, którego żaden komputer nie wziął, wraca po {@link #RETRY_AFTER}, najwyżej
 * {@link #MAX_ATTEMPTS} razy; błąd idzie powiadomieniem push.
 */
@Service
public class CorrectionMacroService {

    private static final Logger log = LoggerFactory.getLogger(CorrectionMacroService.class);

    /** Korekty pobrane z KSeF najwyżej tyle dni temu. */
    static final Duration LOOK_BACK = Duration.ofDays(14);
    static final Duration RETRY_AFTER = Duration.ofMinutes(15);
    static final int MAX_ATTEMPTS = 3;
    private static final int CANDIDATES = 30;
    private static final int MESSAGE_LENGTH = 300;
    private static final Set<AgentMacroStatus> NOT_TAKEN = Set.of(AgentMacroStatus.NO_COMPUTER,
            AgentMacroStatus.CANCELLED);
    private static final Set<AgentMacroStatus> ACTIVE = Set.of(AgentMacroStatus.QUEUED, AgentMacroStatus.OFFERED,
            AgentMacroStatus.RUNNING);
    /** Dostawcy bazy w Mercalys: korekty ich bonów idą protokołem typu 9, reszta (także refaktura 16538) typu 8. */
    private static final Set<String> BASE_SUPPLIER_CODES = Set.of("538", "88110");

    private final AgentMacroService macros;
    private final AgentMacroJobRepository jobs;
    private final StoreAgentRepository agents;
    private final StoreAgentFeatureRepository features;
    private final StoreAgentFeatureService featureSwitches;
    private final KsefInvoiceService ksefInvoices;
    private final DataEntryService dataEntry;
    private final DataEntryCorrectionService corrections;
    private final DataEntryInvoiceService invoiceMarks;
    private final AppUserRepository users;
    private final UserStoreRoleRepository storeRoles;
    private final PushService push;
    private final TransactionTemplate transaction;
    private final boolean enabled;

    public CorrectionMacroService(AgentMacroService macros, AgentMacroJobRepository jobs, StoreAgentRepository agents,
            StoreAgentFeatureRepository features, StoreAgentFeatureService featureSwitches,
            KsefInvoiceService ksefInvoices, DataEntryService dataEntry, DataEntryCorrectionService corrections,
            DataEntryInvoiceService invoiceMarks, AppUserRepository users, UserStoreRoleRepository storeRoles,
            PushService push, TransactionTemplate transaction,
            @Value("${app.agent.correction-macro.enabled:true}") boolean enabled) {
        this.macros = macros;
        this.jobs = jobs;
        this.agents = agents;
        this.features = features;
        this.featureSwitches = featureSwitches;
        this.ksefInvoices = ksefInvoices;
        this.dataEntry = dataEntry;
        this.corrections = corrections;
        this.invoiceMarks = invoiceMarks;
        this.users = users;
        this.storeRoles = storeRoles;
        this.push = push;
        this.transaction = transaction;
        this.enabled = enabled;
    }

    /** Korekta z okna makra korekty, zatwierdzona na stronie. */
    @Transactional
    public AgentMacroApi.Job run(UUID storeId, AgentMacroApi.CorrectionRequest request, UUID userId) {
        if (!request.confirmed()) {
            throw ApiException.badRequest("Potwierdź wykonanie korekty");
        }
        if (!CorrectionMacro.PROTOCOL_TYPES.contains(request.protocolType())) {
            throw ApiException.badRequest("Typ protokołu korekty to 7, 8, 9 albo 10");
        }
        boolean returned = CorrectionMacro.RETURN_TYPE.equals(request.protocolType());
        String supplierCode = returned && request.supplierCode() != null ? request.supplierCode().strip() : null;
        if (returned && CorrectionMacro.supplierProblem(supplierCode) != null) {
            throw ApiException.badRequest("Protokół 10 wymaga numeru dostawcy bonu");
        }
        if (request.invoiceId() != null) {
            // Faktura sklepu: inaczej 404.
            ksefInvoices.summary(storeId, request.invoiceId());
        }
        List<CorrectionMacro.Item> items = request.items().stream()
                .map(item -> new CorrectionMacro.Item(item.bonNumber().strip(), item.code().strip(), item.quantity(),
                        item.price(), item.waitForPrice()))
                .toList();
        List<String> wrong = items.stream().map(CorrectionMacro::problem).filter(Objects::nonNull).toList();
        if (!wrong.isEmpty()) {
            throw ApiException.badRequest("Tych pozycji makro nie wpisze: " + String.join("; ", wrong));
        }
        if (request.invoiceId() != null) {
            String reference = request.invoiceId().toString();
            boolean running = jobs.findByStoreIdAndKindAndReferenceIn(storeId, AgentMacroKind.CORRECTION,
                    List.of(reference)).stream().anyMatch(job -> ACTIVE.contains(job.getStatus()));
            if (running) {
                throw ApiException.conflict("Ta korekta już czeka albo trwa na komputerze sklepu");
            }
        }
        String macro = CorrectionMacro.build(items, LocalDate.now(StoreTime.ZONE), request.protocolType(),
                supplierCode, request.print());
        return macros.correction(storeId, shortened(title(items, returned)), macro,
                request.invoiceId() == null ? null : request.invoiceId().toString(), items.size(), request.agentId(),
                userId);
    }

    private static String title(List<CorrectionMacro.Item> items, boolean returned) {
        Set<String> bons = new LinkedHashSet<>();
        items.forEach(item -> bons.add(item.bonNumber()));
        String what = returned ? (bons.size() > 1 ? "Zwrot z bonów " : "Zwrot z bonu ")
                : bons.size() > 1 ? "Korekta bonów " : "Korekta bonu ";
        return what + String.join(", ", bons) + (returned ? ", protokół 10" : "") + " (" + items.size() + " poz.)";
    }

    /** Tytuł zlecenia ma w bazie najwyżej 200 znaków (korekta wielu bonów bazy). */
    private static String shortened(String title) {
        return title.length() <= 200 ? title : title.substring(0, 199) + "…";
    }

    // --- Automat korekt ---

    @Scheduled(fixedDelayString = "${app.agent.correction-macro.check-interval:PT10M}", initialDelayString = "PT4M")
    public void dispatchAutomatic() {
        if (!enabled) {
            return;
        }
        for (UUID storeId : features.findStoreIdsSwitchedOn(AgentFeature.CORRECTION_MACRO)) {
            try {
                dispatch(storeId, Instant.now());
            } catch (ApiException e) {
                // W sklepie trwa inne makro: kolejna próba przy następnym sprawdzeniu.
                log.debug("Automat korekt w sklepie {} jeszcze nie ruszył: {}", storeId, e.getMessage());
            } catch (RuntimeException e) {
                log.warn("Automat korekt w sklepie {}", storeId, e);
            }
        }
    }

    /** Pierwsza korekta sklepu, w której wszystko się zgadza, idzie na komputer sklepu (najwyżej jedna naraz). */
    public void dispatch(UUID storeId, Instant now) {
        StoreAgentFeature feature = features.findByStoreIdAndFeature(storeId, AgentFeature.CORRECTION_MACRO)
                .filter(StoreAgentFeature::isEnabled).orElse(null);
        if (feature == null || agents.isUpdating(storeId)
                || jobs.findFirstByStoreIdAndKindOrderByCreatedAtDesc(storeId, AgentMacroKind.CORRECTION)
                        .filter(job -> ACTIVE.contains(job.getStatus())).isPresent()
                || !macros.canRun(storeId, AgentMacroKind.CORRECTION)) {
            return;
        }
        Instant since = feature.getUpdatedAt() == null || feature.getUpdatedAt().isBefore(now.minus(LOOK_BACK))
                ? now.minus(LOOK_BACK) : feature.getUpdatedAt();
        List<UUID> candidates = transaction.execute(status -> candidates(storeId, since));
        if (candidates == null || candidates.isEmpty()) {
            return;
        }
        Map<String, List<AgentMacroJob>> earlier = jobs.findByStoreIdAndKindAndReferenceIn(storeId,
                AgentMacroKind.CORRECTION, candidates.stream().map(UUID::toString).toList()).stream()
                .collect(Collectors.groupingBy(AgentMacroJob::getReference));
        boolean print = featureSwitches.isOn(storeId, AgentFeature.CORRECTION_MACRO_PRINT);
        for (UUID invoiceId : candidates) {
            if (!due(earlier.getOrDefault(invoiceId.toString(), List.of()), now)) {
                continue;
            }
            Optional<Prepared> prepared;
            try {
                prepared = transaction.execute(status -> prepare(storeId, invoiceId));
            } catch (RuntimeException e) {
                log.debug("Automat korekt: faktura {} w sklepie {} bez makra: {}", invoiceId, storeId,
                        e.getMessage());
                continue;
            }
            if (prepared != null && prepared.isPresent()) {
                Prepared value = prepared.get();
                boolean returned = CorrectionMacro.RETURN_TYPE.equals(value.protocolType());
                transaction.executeWithoutResult(status -> macros.correction(storeId,
                        shortened(title(value.items(), returned) + " · automat · " + value.invoiceNumber()),
                        CorrectionMacro.build(value.items(), LocalDate.now(StoreTime.ZONE), value.protocolType(),
                                value.supplierCode(), print),
                        invoiceId.toString(), value.items().size(), null, null));
                return;
            }
        }
    }

    /**
     * Korekty pobrane od {@code since}, które czekają w sklepie na wczytanie (bez znacznika, bez dokumentu z raportu,
     * nie od pomijanych dostawców), z przyjęciem faktury korygowanej w sklepie; od najstarszej.
     */
    @Transactional(readOnly = true)
    public List<UUID> candidates(UUID storeId, Instant since) {
        KsefInvoiceSearch.Filter filter = new KsefInvoiceSearch.Filter(null, null, null,
                KsefInvoiceSearch.Entered.ALL, KsefInvoiceSearch.Kind.CORRECTIONS, null, false, true, false);
        Specification<KsefInvoice> fresh = (root, query, cb) -> cb.greaterThanOrEqualTo(root.get("createdAt"), since);
        List<UUID> ids = new ArrayList<>(ksefInvoices.ids(storeId, filter,
                fresh.and(invoiceMarks.waiting(storeId)), CANDIDATES));
        Collections.reverse(ids);
        return ids;
    }

    /** Czy korektę można zlecić: nikt jej jeszcze nie wziął, a ostatnia próba była dość dawno. */
    static boolean due(List<AgentMacroJob> earlier, Instant now) {
        if (earlier.stream().anyMatch(job -> !NOT_TAKEN.contains(job.getStatus()))) {
            return false;
        }
        if (earlier.size() >= MAX_ATTEMPTS) {
            return false;
        }
        return earlier.stream().map(AgentMacroJob::getCreatedAt).max(Comparator.naturalOrder())
                .map(last -> !last.plus(RETRY_AFTER).isAfter(now)).orElse(true);
    }

    /** {@code supplierCode}: dostawca protokołu typu 10, przy innych {@code null}. */
    public record Prepared(String invoiceNumber, String protocolType, String supplierCode,
            List<CorrectionMacro.Item> items) {
    }

    /** Makro korekty, gdy wszystko się zgadza; pusty, gdy korektę musi sprawdzić człowiek. */
    @Transactional
    public Optional<Prepared> prepare(UUID storeId, UUID invoiceId) {
        DataEntryInvoice invoice = dataEntry.invoice(storeId, invoiceId, ProductCodeSources.AUTO);
        if (invoice.correction() == null) {
            return Optional.empty();
        }
        List<CorrectionDelivery> matched = corrections.deliveries(storeId, invoiceId, "").stream()
                .filter(CorrectionDelivery::matched).toList();
        List<CorrectionDelivery> picked = matched.size() == 1 ? matched
                : matched.stream().filter(delivery -> delivery.commonArticles() > 0).toList();
        if (picked.isEmpty()) {
            return Optional.empty();
        }
        List<CorrectionPlan.Bon> bons = picked.stream()
                .map(delivery -> new CorrectionPlan.Bon(delivery.number(),
                        corrections.lines(storeId, invoiceId, delivery.id())))
                .toList();
        List<CorrectionPlan.Row> rows = invoice.lines().stream().map(CorrectionPlan::row).filter(Objects::nonNull)
                .toList();
        CorrectionPlan.Result plan = CorrectionPlan.plan(rows, invoice.correction().hasBeforeRows(), bons);
        if (plan.items().isEmpty() || !plan.problems().isEmpty()
                || plan.items().stream().anyMatch(item -> item.bonDiffers() || item.added())) {
            return Optional.empty();
        }
        String supplier = picked.getFirst().supplierCode();
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        long old = picked.stream().filter(delivery -> delivery.documentDate() != null
                && CorrectionMacro.isReturnBon(delivery.documentDate().toLocalDate(), today)).count();
        if (old > 0) {
            // Bon starszy niż półtora roku: protokół 10 z dostawcą bonu, tylko zwroty ilości. Bony z różnych okresów
            // albo od różnych dostawców to dwa różne protokoły, więc taka korekta czeka na człowieka.
            boolean oneSupplier = picked.stream().map(CorrectionDelivery::supplierCode).distinct().count() == 1;
            if (old < picked.size() || !oneSupplier || CorrectionMacro.supplierProblem(supplier) != null) {
                return Optional.empty();
            }
            CorrectionPlan.Returns returns = CorrectionPlan.returns(plan.items());
            if (!returns.skipped().isEmpty()) {
                return Optional.empty();
            }
            return macroItems(returns.items()).map(items -> new Prepared(invoice.invoiceNumber(),
                    CorrectionMacro.RETURN_TYPE, supplier, items));
        }
        String type = supplier != null && BASE_SUPPLIER_CODES.contains(supplier.replaceFirst("^0+", "")) ? "9" : "8";
        return macroItems(plan.items()).map(items -> new Prepared(invoice.invoiceNumber(), type, null, items));
    }

    /** Pozycje makra; puste, gdy którejś makro nie wpisze. */
    private static Optional<List<CorrectionMacro.Item>> macroItems(List<CorrectionPlan.Item> planned) {
        List<CorrectionMacro.Item> items = planned.stream().map(CorrectionPlan.Item::macroItem).toList();
        return items.isEmpty() || items.stream().anyMatch(item -> CorrectionMacro.problem(item) != null)
                ? Optional.empty() : Optional.of(items);
    }

    // --- Po makrze ---

    /** Udana korekta z faktury: faktura znika z „Do wczytania”; błąd automatu idzie powiadomieniem. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() != AgentMacroKind.CORRECTION
                || event.status() != AgentMacroStatus.DONE && event.status() != AgentMacroStatus.FAILED) {
            return;
        }
        Thread.ofVirtual().name("correction-ended-" + event.jobId()).start(() -> {
            try {
                transaction.executeWithoutResult(status -> ended(event));
            } catch (RuntimeException e) {
                log.warn("Koniec makra korekty {} w sklepie {}", event.jobId(), event.storeId(), e);
            }
        });
    }

    private void ended(AgentMacroService.MacroEnded event) {
        AgentMacroJob job = jobs.findByIdAndStoreId(event.jobId(), event.storeId()).orElseThrow();
        if (event.status() == AgentMacroStatus.DONE) {
            if (job.getReference() != null) {
                invoiceMarks.mark(event.storeId(), UUID.fromString(job.getReference()), InvoiceMarkKind.LOADED,
                        job.getCreatedBy() == null ? null : job.getCreatedBy().getId());
            }
            return;
        }
        if (job.getCreatedBy() != null) {
            // Zlecający widzi błąd na stronie, z której zlecił.
            return;
        }
        Set<UUID> recipients = new LinkedHashSet<>(users.findActiveOwnerIds());
        storeRoles.findActiveInStore(event.storeId()).stream()
                .filter(assignment -> assignment.getRole().effectivePermissions()
                        .get(PermissionCategory.DATA_ENTRY) == PermissionLevel.EDIT)
                .forEach(assignment -> recipients.add(assignment.getUser().getId()));
        Store store = job.getStore();
        String message = job.getResultMessage() == null ? "Makro zatrzymało się bez opisu."
                : job.getResultMessage().strip();
        if (message.length() > MESSAGE_LENGTH) {
            message = message.substring(0, MESSAGE_LENGTH) + "…";
        }
        push.notify(recipients, "Błąd automatu korekt · sklep " + store.getNumber(),
                job.getTitle() + ": " + message + "\nSprawdź protokół w Mercalys i dokończ korektę ręcznie.",
                Map.of());
    }
}
