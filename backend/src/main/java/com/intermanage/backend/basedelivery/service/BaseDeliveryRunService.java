package com.intermanage.backend.basedelivery.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.basedelivery.component.BaseDifferences;
import com.intermanage.backend.basedelivery.dto.BaseDeliveryLineResponse;
import com.intermanage.backend.basedelivery.dto.BaseDeliveryResponse;
import com.intermanage.backend.basedelivery.dto.BaseDeliveryRunResponse;
import com.intermanage.backend.basedelivery.dto.BaseReceivingResponse;
import com.intermanage.backend.basedelivery.dto.TemporaryNoteResponse;
import com.intermanage.backend.basedelivery.entity.BaseDeliveryRun;
import com.intermanage.backend.basedelivery.mapper.BaseDeliveryMapper;
import com.intermanage.backend.basedelivery.repository.BaseDeliveryRunRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.dto.CatalogProduct;
import com.intermanage.backend.dataentry.dto.PriceControlRequest;
import com.intermanage.backend.dataentry.entity.DataEntryPriceControlFile;
import com.intermanage.backend.dataentry.service.DataEntryPriceControlService;
import com.intermanage.backend.produce.component.RegularPriceMacro;
import com.intermanage.backend.produce.service.ProduceService;
import com.intermanage.backend.store.component.DefaultFolders;
import com.intermanage.backend.store.service.StoreFileQueueService;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * „Wprowadź całą dostawę” z bazy bez człowieka. Start: mięso pakowane (rejon {@value #MEAT_REGION}) dostaje ceny
 * z dokumentu (Cena BL, C_Publi) plikiem zmiany cen, który wczytuje makro zmian cen, a artykuły w trwającej promocji
 * makrem ceny zwykłej; warzywa (rejon 14) trafiają do Kontroli cen zakupów świeżych. Potem makra po kolei: zbierz brakujące ITM8,
 * uzupełnij ITM8 (gdy były kody), integracja bonów z zapisem bonów Excel; serwer liczy różnice ({@link BaseDifferences})
 * i bez nich od razu zakańcza dostawy. Różnice, braki bonów albo błąd makra zatrzymują przebieg z opisem: dalej
 * decyduje człowiek w oknie „Wprowadź dostawę” („Wznów” powtarza makro etapu, na którym przebieg stanął).
 */
@Service
public class BaseDeliveryRunService {

    static final String MEAT_REGION = "26";
    private static final String PROTO_LABEL = "Protokoły, zmiany cen, etykiety i zamówienia";
    private static final String BASE_SUPPLIER = "538";

    private static final Logger log = LoggerFactory.getLogger(BaseDeliveryRunService.class);

    private final BaseDeliveryRunRepository runs;
    private final BaseDeliveryService deliveries;
    private final BaseReceivingService receiving;
    private final AgentMacroService macros;
    private final AgentMacroJobRepository jobs;
    private final ProduceService produce;
    private final DataEntryPriceControlService priceControl;
    private final StoreFileQueueService fileQueue;
    private final AppUserRepository users;
    private final com.intermanage.backend.supplier.repository.SupplierRepository suppliers;
    private final BaseDeliveryMapper mapper;
    private final JsonMapper json;
    private final TransactionTemplate transaction;

    public BaseDeliveryRunService(BaseDeliveryRunRepository runs, BaseDeliveryService deliveries,
            BaseReceivingService receiving, AgentMacroService macros, AgentMacroJobRepository jobs,
            ProduceService produce, DataEntryPriceControlService priceControl, StoreFileQueueService fileQueue,
            AppUserRepository users, com.intermanage.backend.supplier.repository.SupplierRepository suppliers,
            BaseDeliveryMapper mapper, JsonMapper json, TransactionTemplate transaction) {
        this.runs = runs;
        this.deliveries = deliveries;
        this.receiving = receiving;
        this.macros = macros;
        this.jobs = jobs;
        this.produce = produce;
        this.priceControl = priceControl;
        this.fileQueue = fileQueue;
        this.users = users;
        this.suppliers = suppliers;
        this.mapper = mapper;
        this.json = json;
        this.transaction = transaction;
    }

    /** Ostatni przebieg dostawy albo {@code null}. */
    public BaseDeliveryRunResponse get(UUID storeId, UUID deliveryId) {
        return transaction.execute(status -> runs.findFirstByStoreIdAndDeliveryIdOrderByStartedAtDesc(storeId,
                deliveryId).map(this::response).orElse(null));
    }

    /**
     * Start (albo wznowienie przebiegu, który stanął). Pierwszy przebieg dostawy zmienia ceny mięsa i dodaje warzywa;
     * wznowienie powtarza tylko makra. Bon, którego pliki już weszły do zamówień, zaczyna od integracji (makro
     * powtarza się bez szkody i pobiera bony Excel), bo zbieranie ITM8 nie znalazłoby pliku.
     */
    public BaseDeliveryRunResponse start(UUID storeId, UUID deliveryId, UUID userId) {
        return transaction.execute(status -> {
            BaseDeliveryResponse delivery = deliveries.get(storeId, deliveryId);
            BaseDeliveryRun last = runs.findFirstByStoreIdAndDeliveryIdOrderByStartedAtDesc(storeId, deliveryId)
                    .orElse(null);
            if (last != null && last.getStatus() == BaseDeliveryRun.Status.RUNNING) {
                throw ApiException.conflict("Dostawa jest już wprowadzana na komputerze sklepu");
            }
            BaseReceivingResponse state = receiving.get(storeId, deliveryId);
            List<BaseReceivingResponse.Supplier> withOrder = state.suppliers().stream()
                    .filter(supplier -> supplier.order() != null).toList();
            if (!withOrder.isEmpty() && withOrder.stream().allMatch(supplier -> supplier.order().closedAt() != null)) {
                throw ApiException.conflict("Dostawa " + delivery.number() + " jest już zakończona w Mercalys");
            }
            AppUser user = users.findById(userId).orElseThrow(() -> ApiException.forbidden("Brak dostępu"));
            boolean first = last == null;
            BaseDeliveryRun run = last != null && last.getStatus() != BaseDeliveryRun.Status.DONE ? last
                    : runs.save(new BaseDeliveryRun(storeId, deliveryId, delivery.number(), user));
            // Uzupełnianie ITM8 po błędzie też zaczyna od zbierania: kody bierze się z Mercalys od nowa.
            BaseDeliveryRun.Stage stage = withOrder.isEmpty() ? BaseDeliveryRun.Stage.COLLECT
                    : BaseDeliveryRun.Stage.RECEIVE;
            // Najpierw makro: przy wyłączonych makrach z przeglądarki nic się nie zmienia (ceny też nie).
            AgentMacroApi.Job job = job(storeId, deliveryId, stage, List.of(), userId);
            run.running(stage, job.id(), null);
            if (first) {
                int[] meat = meatPrices(storeId, delivery, user);
                int vegetables = produce.addFromBase(storeId, delivery, userId);
                run.prices(meat[0], meat[1], vegetables);
            }
            return response(runs.saveAndFlush(run));
        });
    }

    /** Makro etapu w imieniu osoby, która zaczęła przebieg. */
    private AgentMacroApi.Job job(UUID storeId, UUID deliveryId, BaseDeliveryRun.Stage stage, List<String> codes,
            UUID userId) {
        return switch (stage) {
            case COLLECT -> macros.itm8Collect(storeId, new AgentMacroApi.Itm8CollectRequest(deliveryId, null), userId);
            case APPLY -> macros.itm8Apply(storeId, new AgentMacroApi.Itm8ApplyRequest(deliveryId, codes, null),
                    userId);
            case RECEIVE -> macros.baseReceive(storeId, new AgentMacroApi.BaseDeliveryRequest(deliveryId, null), userId);
            case CLOSE -> macros.baseClose(storeId, new AgentMacroApi.BaseDeliveryRequest(deliveryId, null), userId);
            case DONE -> throw new IllegalStateException("Przebieg jest już skończony");
        };
    }

    // ---------- mięso

    /**
     * Mięso pakowane dostawy (artykuły z kartoteki, które przyjechały) z ceną sprzedaży inną niż Cena BL: bez promocji
     * plik zmiany cen (z cenówkami), w trwającej promocji makro ceny zwykłej. Zwraca {plikiem, makrem}.
     */
    private int[] meatPrices(UUID storeId, BaseDeliveryResponse delivery, AppUser user) {
        record Meat(String ean, String itm8, BigDecimal price, BigDecimal vat, boolean promo) {
        }
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        Map<String, Meat> items = new LinkedHashMap<>();
        for (BaseDeliveryLineResponse line : delivery.lines()) {
            CatalogProduct product = line.product();
            if (product == null || product.draft() || product.itm8() == null || items.containsKey(product.itm8())
                    || !ProduceService.inRegion(MEAT_REGION, line.regionCode(), product.subfamilyCode())
                    || line.quantity() == null || line.quantity().signum() == 0
                    || line.retailPrice() == null || line.retailPrice().signum() <= 0) {
                continue;
            }
            boolean promo = product.promoPrice() != null && product.promoTo() != null
                    && !product.promoTo().isBefore(today);
            if (!promo && product.salePrice() != null && product.salePrice().compareTo(line.retailPrice()) == 0) {
                continue;
            }
            String ean = product.catalogEan() != null ? product.catalogEan() : line.ean();
            if (ean == null || ean.isBlank()) {
                continue;
            }
            items.put(product.itm8(), new Meat(ean, product.itm8(), line.retailPrice(),
                    product.catalogVat() != null ? product.catalogVat() : line.vatRate(), promo));
        }
        List<Meat> byFile = items.values().stream().filter(item -> !item.promo()).toList();
        List<Meat> byMacro = items.values().stream().filter(Meat::promo).toList();
        if (!byMacro.isEmpty()) {
            macros.regularPrices(storeId, "Ceny zwykłe w promocji · mięso z bazy, bon " + delivery.number() + " ("
                    + byMacro.size() + ")", RegularPriceMacro.build(byMacro.stream()
                            .map(item -> new RegularPriceMacro.Item(item.ean(), item.itm8(), item.price(),
                                    RegularPriceMacro.vatCode(item.vat())))
                            .toList(), today), byMacro.size(), user.getId());
        }
        if (!byFile.isEmpty()) {
            UUID supplierId = suppliers.findImported(storeId).stream()
                    .filter(supplier -> supplier.getCode() != null
                            && BASE_SUPPLIER.equals(supplier.getCode().strip().replaceFirst("^0+(?=.)", "")))
                    .findFirst().map(com.intermanage.backend.supplier.entity.Supplier::getId).orElse(null);
            DataEntryPriceControlFile file = priceControl.generate(storeId, new PriceControlRequest(supplierId, null,
                    delivery.number(), byFile.stream().map(item -> new PriceControlRequest.Row(item.ean(),
                            item.price())).toList()), user.getId(), user.getUsername());
            fileQueue.add(storeId, DefaultFolders.PROTO, PROTO_LABEL, "dostawa-z-bazy:" + delivery.id(),
                    "Mięso z bazy · bon " + delivery.number(), file.getFileName(), file.getContent(), user.getId());
        }
        return new int[] { byFile.size(), byMacro.size() };
    }

    // ---------- kolejne makra

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() != AgentMacroKind.ITM8_COLLECT && event.kind() != AgentMacroKind.ITM8_APPLY
                && event.kind() != AgentMacroKind.BASE_RECEIVE && event.kind() != AgentMacroKind.BASE_CLOSE) {
            return;
        }
        Thread.ofVirtual().name("base-run-" + event.jobId()).start(() -> {
            try {
                ended(event);
            } catch (RuntimeException e) {
                log.warn("Wprowadź całą dostawę po makrze {}", event.jobId(), e);
            }
        });
    }

    void ended(AgentMacroService.MacroEnded event) {
        transaction.executeWithoutResult(status -> {
            AgentMacroJob job = jobs.findById(event.jobId()).orElse(null);
            if (job == null) {
                return;
            }
            BaseDeliveryRun run = runs.findByJobId(event.jobId())
                    .filter(found -> found.getStatus() == BaseDeliveryRun.Status.RUNNING).orElse(null);
            if (run == null) {
                // Zakończenie z okna przez człowieka domyka przebieg, który stanął na różnicach.
                if (event.kind() == AgentMacroKind.BASE_CLOSE && event.status() == AgentMacroStatus.DONE
                        && job.getReference() != null) {
                    runs.findStuck(event.storeId(), job.getReference())
                            .forEach(stuck -> stuck.done("Dostawę zakończono z okna „Wprowadź dostawę”"));
                }
                return;
            }
            advance(run, job, event.status());
        });
    }

    private void advance(BaseDeliveryRun run, AgentMacroJob job, AgentMacroStatus status) {
        UUID storeId = run.getStoreId();
        UUID userId = run.getStartedBy() == null ? null : run.getStartedBy().getId();
        if (status != AgentMacroStatus.DONE) {
            String reason = job.getResultMessage() == null || job.getResultMessage().isBlank()
                    ? statusText(status) : job.getResultMessage().strip();
            run.failed(stageName(run.getStage()) + ": " + reason);
            return;
        }
        try {
            switch (run.getStage()) {
                case COLLECT -> {
                    List<String> codes = job.getResultCodes() == null ? List.of() : job.getResultCodes();
                    if (codes.isEmpty()) {
                        next(run, BaseDeliveryRun.Stage.RECEIVE, List.of(), userId, "Bez brakujących ITM8");
                    } else {
                        next(run, BaseDeliveryRun.Stage.APPLY, codes, userId, "Brakujące ITM8: " + codes.size());
                    }
                }
                case APPLY -> next(run, BaseDeliveryRun.Stage.RECEIVE, List.of(), userId, null);
                case RECEIVE -> check(run, userId);
                case CLOSE -> run.done(null);
                case DONE -> {
                }
            }
        } catch (ApiException e) {
            run.failed(stageName(run.getStage()) + ": " + e.getMessage());
        }
    }

    private void next(BaseDeliveryRun run, BaseDeliveryRun.Stage stage, List<String> codes, UUID userId,
            String message) {
        if (stage == BaseDeliveryRun.Stage.APPLY) {
            try {
                run.running(stage, job(run.getStoreId(), run.getDeliveryId(), stage, codes, userId).id(), message);
                return;
            } catch (ApiException e) {
                // Kody bez linii z EAN-em w dokumencie: integracja pokaże je jako różnice.
                stage = BaseDeliveryRun.Stage.RECEIVE;
                message = (message == null ? "" : message + ". ") + e.getMessage();
            }
        }
        run.running(stage, job(run.getStoreId(), run.getDeliveryId(), stage, codes, userId).id(), message);
    }

    /**
     * Po integracji: bony Excel każdego zamówienia są, z tego zamówienia, a różnic względem dokumentu nie ma, więc
     * od razu zakończenie dostaw. Inaczej przebieg staje z opisem i listą różnic.
     */
    private void check(BaseDeliveryRun run, UUID userId) {
        BaseDeliveryResponse delivery = deliveries.get(run.getStoreId(), run.getDeliveryId());
        BaseReceivingResponse state = receiving.get(run.getStoreId(), run.getDeliveryId());
        List<BaseReceivingResponse.Supplier> open = state.suppliers().stream()
                .filter(supplier -> supplier.order() != null && supplier.order().closedAt() == null).toList();
        if (open.isEmpty()) {
            run.stopped("Makro nie odczytało numeru zamówienia. Sprawdź dostawę w Mercalys i wpisz numer w oknie",
                    null);
            return;
        }
        List<String> problems = new ArrayList<>();
        List<TemporaryNoteResponse> notes = new ArrayList<>();
        for (BaseReceivingResponse.Supplier supplier : open) {
            BaseReceivingResponse.Note note = supplier.note();
            if (note == null || note.content() == null) {
                problems.add("brak bonu dostawy od dostawcy " + supplier.code()
                        + (note != null && note.error() != null ? " (" + note.error() + ")" : ""));
            } else if (note.content().number() != null && !note.content().number().replaceFirst("^0+", "")
                    .equals(supplier.order().orderNumber().replaceFirst("^0+", ""))) {
                problems.add("bon dostawcy " + supplier.code() + " jest z innego zamówienia");
            } else {
                notes.add(note.content());
            }
        }
        List<BaseDifferences.Difference> differences = BaseDifferences.find(delivery.lines(), notes);
        if (!problems.isEmpty() || !differences.isEmpty()) {
            List<String> parts = new ArrayList<>();
            if (!differences.isEmpty()) {
                parts.add("Różnice względem dokumentu: " + differences.size());
            }
            parts.addAll(problems);
            String text = String.join("; ", parts);
            run.stopped(Character.toUpperCase(text.charAt(0)) + text.substring(1)
                    + ". Sprawdź je i zakończ dostawę w oknie", json.writeValueAsString(differences));
            return;
        }
        run.running(BaseDeliveryRun.Stage.CLOSE,
                job(run.getStoreId(), run.getDeliveryId(), BaseDeliveryRun.Stage.CLOSE, List.of(), userId).id(),
                "Bez różnic: zakończenie dostaw");
    }

    private BaseDeliveryRunResponse response(BaseDeliveryRun run) {
        List<BaseDifferences.Difference> differences = run.getDifferences() == null ? List.of()
                : json.readValue(run.getDifferences(), new TypeReference<List<BaseDifferences.Difference>>() {
                });
        return mapper.toRun(run, differences);
    }

    private static String stageName(BaseDeliveryRun.Stage stage) {
        return switch (stage) {
            case COLLECT -> "Zbieranie brakujących ITM8";
            case APPLY -> "Uzupełnianie ITM8";
            case RECEIVE -> "Integracja bonów";
            case CLOSE -> "Zakończenie dostaw";
            case DONE -> "Koniec";
        };
    }

    private static String statusText(AgentMacroStatus status) {
        return switch (status) {
            case CANCELLED -> "makro anulowane";
            case NO_COMPUTER -> "żaden komputer sklepu nie był wolny";
            default -> "makro skończyło się błędem";
        };
    }
}
