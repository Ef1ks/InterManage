package com.intermanage.backend.plucard.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.agent.entity.AgentFeature;
import com.intermanage.backend.agent.service.StoreAgentFeatureService;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.plucard.component.PluPriorityMacro;
import com.intermanage.backend.plucard.dto.PluPriorityReport;
import com.intermanage.backend.plucard.dto.PluPriorityReport.Item;
import com.intermanage.backend.plucard.dto.PluPriorityReport.Run;
import com.intermanage.backend.plucard.dto.PluPriorityReport.RunResult;
import com.intermanage.backend.plucard.dto.PluPriorityReport.Status;
import com.intermanage.backend.plucard.dto.PluPriorityRequest;
import com.intermanage.backend.plucard.entity.PluPriorityRun;
import com.intermanage.backend.plucard.repository.PluPriorityRunRepository;
import com.intermanage.backend.plucard.repository.PluPriorityRunRepository.Missing;
import com.intermanage.backend.product.repository.ProductImportRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Kody PLU na EAN-ach priorytetowych w rejonach 32 i 33. Raport kartoteki podaje PLU EAN-u priorytetowego, więc
 * artykuł bez PLU albo z PLU na innym kodzie ma w nim dziurę. Makro przenosi PLU (stare usuwa, nowe zakłada na kodzie
 * priorytetowym, z tymi samymi tekstami Karty PLU) albo zakłada nowe; wynik widać dopiero w następnym raporcie
 * kartoteki. Artykuł, którego EAN priorytetowy nie jest kodem wagi, idzie do ręcznej poprawy.
 */
@Service
public class PluPriorityService {

    /** Rejony nomenklatury (pierwsze 2 cyfry), w których każdy artykuł ma mieć PLU na kodzie priorytetowym. */
    public static final List<String> REGIONS = List.of("32", "33");
    /** Starsze zlecenie nie mówi już nic o artykule, który wrócił na listę. */
    private static final Duration RUN_COUNTS = Duration.ofDays(7);
    static final String NOT_SCALE_CODE = "EAN priorytetowy nie jest kodem wagi (13 cyfr od 2): PLU dla wagi trzeba "
            + "ustawić ręcznie albo zmienić kod priorytetowy";

    private final PluPriorityRunRepository runs;
    private final ProductImportRepository imports;
    private final StoreRepository stores;
    private final AppUserRepository users;
    private final StoreAgentFeatureService features;
    private final PluPriorityMacro.Settings settings;

    public PluPriorityService(PluPriorityRunRepository runs, ProductImportRepository imports, StoreRepository stores,
            AppUserRepository users, StoreAgentFeatureService features,
            @Value("${app.plu-card.section:1}") String section,
            @Value("${app.plu-card.label-format:83}") String labelFormat) {
        this.runs = runs;
        this.imports = imports;
        this.stores = stores;
        this.users = users;
        this.features = features;
        this.settings = new PluPriorityMacro.Settings(section, labelFormat);
    }

    @Transactional(readOnly = true)
    public PluPriorityReport report(UUID storeId) {
        LocalDateTime generatedAt = imports.findNewestReportGeneratedAt(storeId).orElse(null);
        boolean automatic = features.isOn(storeId, AgentFeature.PLU_PRIORITY_MACRO);
        List<UUID> newest = imports.findNewestReportIds(storeId, Limit.of(1));
        if (newest.isEmpty()) {
            return new PluPriorityReport(REGIONS, generatedAt, 0, 0, 0, automatic, List.of());
        }
        UUID importId = newest.getFirst();
        PluPriorityRunRepository.Counts counts = runs.count(storeId, importId, REGIONS);
        List<Missing> missing = runs.findMissing(storeId, importId, REGIONS);
        Map<String, PluPriorityRun> latestRuns = new HashMap<>();
        if (!missing.isEmpty()) {
            runs.findActive(storeId, missing.stream().map(Missing::getItm8).toList())
                    .forEach(run -> latestRuns.putIfAbsent(run.getItm8(), run));
        }
        List<Item> items = missing.stream().map(row -> item(row, latestRuns.get(row.getItm8()), generatedAt)).toList();
        return new PluPriorityReport(REGIONS, generatedAt, counts.getTotal(), counts.getWithPlu(),
                counts.getUnknown(), automatic, items);
    }

    private static Item item(Missing row, PluPriorityRun run, LocalDateTime catalogGeneratedAt) {
        Status status = status(run, catalogGeneratedAt);
        List<String> others = row.getOtherEans() == null || row.getOtherEans().isBlank() ? List.of()
                : Arrays.stream(row.getOtherEans().split(",")).sorted().toList();
        return new Item(row.getItm8(), row.getEan(), row.getName(), row.getBrand(), row.getNomenclature(),
                row.getSubfamilyCode(), Boolean.TRUE.equals(row.getActive()), row.getStock(), row.getSalePrice(),
                others, scaleCode(row.getEan()) ? null : NOT_SCALE_CODE, status,
                status == Status.TODO ? null : new Run(run.getId(), run.getSource(), run.getCreatedAt(),
                        run.getCreatedBy() == null ? null : run.getCreatedBy().getDisplayName(), run.getFailure()));
    }

    /** Kod wagi sklepu: 13 cyfr od 2 (zera wiodące pomijane). */
    static boolean scaleCode(String ean) {
        return ean != null && ean.replaceFirst("^0+", "").matches("2\\d{12}");
    }

    private static Status status(PluPriorityRun run, LocalDateTime catalogGeneratedAt) {
        if (run == null) {
            return Status.TODO;
        }
        boolean reported = catalogGeneratedAt != null
                && catalogGeneratedAt.isAfter(LocalDateTime.ofInstant(run.getCreatedAt(), StoreTime.ZONE));
        if (!reported && run.getFailure() == null) {
            return Status.WAITING;
        }
        return run.getCreatedAt().isAfter(Instant.now().minus(RUN_COUNTS)) ? Status.FAILED : Status.TODO;
    }

    /** Przełącznik na stronie to ta sama funkcja agenta co w Ustawieniach sklepu. */
    @Transactional
    public PluPriorityReport setAutomatic(UUID storeId, boolean enabled, UUID userId) {
        features.set(storeId, AgentFeature.PLU_PRIORITY_MACRO, enabled, userId);
        return report(storeId);
    }

    /** „Makro do Mercalys”: makro do schowka dla zaznaczonych artykułów, które przechodzą do czekających na raport. */
    @Transactional
    public RunResult macro(UUID storeId, PluPriorityRequest request, UUID userId) {
        List<Item> chosen = forMacro(chosen(storeId, request));
        return save(storeId, chosen, PluPriorityRun.Source.MACRO, macro(chosen), userId);
    }

    /** Artykuły z listy do makra na komputerze sklepu (409, gdy któregoś już na niej nie ma). */
    @Transactional(readOnly = true)
    public List<Item> chosenForComputer(UUID storeId, PluPriorityRequest request) {
        return forMacro(chosen(storeId, request));
    }

    private static List<Item> forMacro(List<Item> chosen) {
        chosen.stream().filter(item -> item.manual() != null).findFirst().ifPresent(item -> {
            throw ApiException.conflict("Artykuł " + PluPriorityMacro.key(item.itm8()) + " (" + item.name()
                    + ") ma EAN priorytetowy, który nie jest kodem wagi. Popraw go ręcznie.");
        });
        return chosen;
    }

    public String macro(List<Item> items) {
        return PluPriorityMacro.build(macroItems(items), settings);
    }

    public static List<PluPriorityMacro.Item> macroItems(List<Item> items) {
        return items.stream().map(item -> new PluPriorityMacro.Item(item.itm8(), item.ean(),
                item.name() == null ? "" : item.name(), item.otherEans())).toList();
    }

    /** Zlecenia makra, które przyjął komputer sklepu ({@code userId} puste = zlecił je serwer). */
    @Transactional
    public void assignToJob(UUID storeId, List<Item> chosen, UUID jobId, UUID userId) {
        runs.saveAllAndFlush(runs(storeId, chosen,
                userId == null ? PluPriorityRun.Source.AGENT : PluPriorityRun.Source.MACRO, jobId, userId));
    }

    /**
     * Artykuły do poprawienia po aktualizacji danych: tylko z dzisiejszego raportu kartoteki, bez ręcznych, pominiętych
     * przez makro w ostatnich dniach i cofniętych przez człowieka po raporcie.
     */
    @Transactional(readOnly = true)
    public Optional<List<Item>> automaticItems(UUID storeId, int limit) {
        PluPriorityReport report = report(storeId);
        if (report.catalogGeneratedAt() == null
                || !report.catalogGeneratedAt().toLocalDate().equals(LocalDate.now(StoreTime.ZONE))) {
            return Optional.empty();
        }
        Set<String> withdrawn = runs.findWithdrawnSince(storeId,
                report.catalogGeneratedAt().atZone(StoreTime.ZONE).toInstant());
        List<Item> items = report.items().stream()
                .filter(item -> item.status() == Status.TODO
                        || item.status() == Status.FAILED && item.run().failure() == null)
                .filter(item -> item.manual() == null)
                .filter(item -> !withdrawn.contains(item.itm8())).limit(limit).toList();
        return items.isEmpty() ? Optional.empty() : Optional.of(items);
    }

    /** Koniec makra: pominięte dostają powód, a to, czego makro nie zrobiło, wraca na listę. */
    @Transactional
    public void settle(UUID jobId, boolean done, Set<String> completed, Map<String, String> skipped) {
        for (PluPriorityRun run : runs.findByJobIdAndDeletedAtIsNull(jobId)) {
            String card = PluPriorityMacro.key(run.getItm8());
            if (skipped.containsKey(card)) {
                run.fail(skipped.get(card));
            } else if (!done && !completed.contains(card)) {
                run.delete(null);
            }
        }
    }

    /** Makro wznowione od pierwszego nieskończonego artykułu: on i dalsze znów czekają na wynik, już nowego makra. */
    @Transactional
    public void resumed(UUID previousJobId, UUID jobId, UUID userId) {
        AppUser by = userId == null ? null : users.getReferenceById(userId);
        runs.saveAllAndFlush(runs.findByJobIdAndDeletedAtIsNotNull(previousJobId).stream()
                .filter(PluPriorityRun::droppedByMacro).map(run -> run.forJob(jobId, by)).toList());
    }

    /** „Zrobione ręcznie”: PLU ustawione w Mercalys bez makra, artykuł czeka na następny raport kartoteki. */
    @Transactional
    public RunResult mark(UUID storeId, PluPriorityRequest request, UUID userId) {
        return save(storeId, chosen(storeId, request), PluPriorityRun.Source.MANUAL, null, userId);
    }

    @Transactional
    public PluPriorityReport undo(UUID storeId, Collection<UUID> ids, UUID userId) {
        AppUser by = users.getReferenceById(userId);
        runs.findInStore(storeId, ids).forEach(run -> run.delete(by));
        runs.flush();
        return report(storeId);
    }

    @Transactional
    public PluPriorityReport restore(UUID storeId, Collection<UUID> ids) {
        runs.findInStore(storeId, ids).forEach(PluPriorityRun::restore);
        runs.flush();
        return report(storeId);
    }

    private List<Item> chosen(UUID storeId, PluPriorityRequest request) {
        Map<String, Item> byItm8 = report(storeId).items().stream()
                .collect(Collectors.toMap(Item::itm8, item -> item));
        Map<String, Item> result = new LinkedHashMap<>();
        for (String itm8 : request.itm8s()) {
            Item item = byItm8.get(itm8);
            if (item == null) {
                throw ApiException.conflict("Artykułu " + PluPriorityMacro.key(itm8)
                        + " nie ma już na liście. Odśwież stronę.");
            }
            result.put(itm8, item);
        }
        return List.copyOf(result.values());
    }

    private RunResult save(UUID storeId, List<Item> chosen, PluPriorityRun.Source source, String macro,
            UUID userId) {
        List<PluPriorityRun> saved = runs.saveAllAndFlush(runs(storeId, chosen, source, null, userId));
        return new RunResult(macro, saved.stream().map(PluPriorityRun::getId).toList(), report(storeId));
    }

    private List<PluPriorityRun> runs(UUID storeId, List<Item> chosen, PluPriorityRun.Source source, UUID jobId,
            UUID userId) {
        Store store = stores.getReferenceById(storeId);
        AppUser by = userId == null ? null : users.getReferenceById(userId);
        return chosen.stream().map(item -> new PluPriorityRun(store, item.itm8(), item.ean(), source, jobId, by))
                .toList();
    }
}
