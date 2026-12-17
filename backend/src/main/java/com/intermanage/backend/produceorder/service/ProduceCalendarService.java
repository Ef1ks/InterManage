package com.intermanage.backend.produceorder.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.ai.component.AiUsageMeter;
import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.ReportText;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.produceorder.component.ProduceCalendarModel;
import com.intermanage.backend.produceorder.component.ProduceSeason;
import com.intermanage.backend.produceorder.dto.ProduceCalendar;
import com.intermanage.backend.produceorder.dto.ProduceKindRequest;
import com.intermanage.backend.produceorder.dto.ProduceNameMoveRequest;
import com.intermanage.backend.produceorder.entity.ProduceCalendarRun;
import com.intermanage.backend.produceorder.entity.ProduceKind;
import com.intermanage.backend.produceorder.entity.ProduceKindName;
import com.intermanage.backend.produceorder.mapper.ProduceCalendarMapper;
import com.intermanage.backend.produceorder.repository.ProduceCalendarRunRepository;
import com.intermanage.backend.produceorder.repository.ProduceKindNameRepository;
import com.intermanage.backend.produceorder.repository.ProduceKindRepository;
import com.intermanage.backend.produceorder.repository.ProduceSalesRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Kalendarz sezonowości warzyw i owoców, jeden dla wszystkich sklepów. AI dostaje nazwy całej gamy ze wszystkich
 * aktywnych sklepów (takie same raz), łączy je w rodzaje, dodaje rodzaje, których sklepy nie mają, i opisuje ich sezon.
 * Wynik zostaje w bazie i poprawia go człowiek; kolejne uruchomienie pyta tylko o nowe nazwy i rodzaje bez opisu.
 */
@Service
public class ProduceCalendarService {

    private static final Logger log = LoggerFactory.getLogger(ProduceCalendarService.class);

    /** Artykuły z tylu ostatnich dni sprzedaży tworzą gamę (cały rok z zapasem). */
    private static final int RANGE_DAYS = 400;
    private static final int NAMES_BATCH = 100;
    private static final int SEASONS_BATCH = 20;
    private static final int MAX_KEY = 255;
    /** Tyle dni ze sprzedażą ma sklep z całym rokiem w bazie (niedziele i święta bywają zamknięte). */
    private static final int FULL_YEAR_DAYS = 280;

    private final ProduceKindRepository kinds;
    private final ProduceKindNameRepository names;
    private final ProduceCalendarRunRepository runs;
    private final ProduceSalesRepository sales;
    private final StoreRepository stores;
    private final AppUserRepository users;
    private final ProduceCalendarModel model;
    private final ProduceCalendarMapper mapper;
    private final AtomicBoolean running = new AtomicBoolean();

    public ProduceCalendarService(ProduceKindRepository kinds, ProduceKindNameRepository names,
            ProduceCalendarRunRepository runs, ProduceSalesRepository sales, StoreRepository stores,
            AppUserRepository users, ProduceCalendarModel model, ProduceCalendarMapper mapper) {
        this.kinds = kinds;
        this.names = names;
        this.runs = runs;
        this.sales = sales;
        this.stores = stores;
        this.users = users;
        this.model = model;
        this.mapper = mapper;
    }

    /** Nazwa w postaci do porównań: bez wielkości liter, polskich znaków i znaków przestankowych. */
    static String key(String name) {
        String key = name == null ? "" : ReportText.normalize(name);
        return key.length() > MAX_KEY ? key.substring(0, MAX_KEY) : key;
    }

    /** Budowanie przerwane wyłączeniem serwera nie wróci samo; to, co zapisało, zostaje. */
    @EventListener(ApplicationReadyEvent.class)
    public void closeInterrupted() {
        List<ProduceCalendarRun> interrupted = runs.findByStatus(ProduceCalendarRun.Status.RUNNING);
        interrupted.forEach(run -> run.finish(ProduceCalendarRun.Status.FAILED,
                "Przerwane ponownym uruchomieniem serwera. Uruchom jeszcze raz, dokończy resztę."));
        runs.saveAll(interrupted);
    }

    @Transactional(readOnly = true)
    public ProduceCalendar calendar() {
        List<ProduceKindName> known = names.findAllWithKind();
        Map<UUID, List<ProduceKindName>> byKind = known.stream().filter(name -> name.getKind() != null)
                .collect(Collectors.groupingBy(name -> name.getKind().getId()));
        List<ProduceKind> active = kinds.findActive();
        return new ProduceCalendar(model.available(), newNames(known).size(),
                (int) active.stream().filter(kind -> !kind.isDescribed()).count(),
                runs.findFirstByOrderByStartedAtDesc().map(mapper::toRun).orElse(null),
                active.stream().map(kind -> mapper.toKind(kind, byKind.getOrDefault(kind.getId(), List.of()))).toList(),
                known.stream().filter(name -> name.getKind() == null).map(mapper::toName).toList());
    }

    /** Nazwy artykułów wszystkich sklepów, których kalendarz jeszcze nie zna: klucz i przykładowa pisownia. */
    private Map<String, String> newNames(List<ProduceKindName> known) {
        Set<String> keys = known.stream().map(ProduceKindName::getNameKey).collect(Collectors.toSet());
        LocalDate since = LocalDate.now(StoreTime.ZONE).minusDays(RANGE_DAYS);
        Map<String, String> result = new LinkedHashMap<>();
        for (Store store : stores.findActiveOrdered()) {
            for (ProduceSalesRepository.Article article : sales.findArticles(store.getId(), since)) {
                String key = key(article.getName());
                if (!key.isEmpty() && !keys.contains(key)) {
                    result.putIfAbsent(key, article.getName().strip());
                }
            }
        }
        return result;
    }

    /** Zaczyna budowanie w tle; postęp podaje {@link #calendar()}. */
    public ProduceCalendar.Run build(UUID storeId, UUID userId) {
        if (!model.available()) {
            throw ApiException.conflict("Model AI nie jest skonfigurowany (brak klucza Gemini)");
        }
        if (!running.compareAndSet(false, true)) {
            throw ApiException.conflict("Kalendarz już się buduje");
        }
        try {
            ProduceCalendarRun run = runs.save(new ProduceCalendarRun(stores.getReferenceById(storeId),
                    users.getReferenceById(userId)));
            ProduceCalendar.Run started = mapper.toRun(run);
            Thread.ofVirtual().name("produce-calendar").start(() -> work(run, AiUsageMeter.scope(storeId, userId)));
            return started;
        } catch (RuntimeException e) {
            running.set(false);
            throw e;
        }
    }

    private void work(ProduceCalendarRun run, AiUsageMeter.Scope usage) {
        try {
            String message = AiUsageMeter.call(usage, () -> fill(run));
            run.finish(ProduceCalendarRun.Status.DONE, message);
        } catch (GeminiJsonClient.Unavailable e) {
            run.finish(ProduceCalendarRun.Status.FAILED, e.getMessage() + ". Uruchom jeszcze raz, dokończy resztę.");
        } catch (Exception e) {
            log.error("Błąd budowania kalendarza sezonowości", e);
            run.finish(ProduceCalendarRun.Status.FAILED, "Nieoczekiwany błąd. Uruchom jeszcze raz, dokończy resztę.");
        } finally {
            running.set(false);
            runs.save(run);
        }
    }

    /** Każda paczka zapisuje się od razu, więc po błędzie następne uruchomienie pyta tylko o resztę. */
    private String fill(ProduceCalendarRun run) {
        Map<String, String> fresh = newNames(names.findAllWithKind());
        Map<String, ProduceKind> byKey = new HashMap<>();
        kinds.findActive().forEach(kind -> byKey.put(kind.getNameKey(), kind));
        if (byKey.isEmpty() && !fresh.isEmpty()) {
            progress(run, ProduceCalendarRun.Stage.KINDS, 0, 1);
            model.kinds(List.copyOf(fresh.values())).forEach(name -> kind(byKey, name));
        }
        int skipped = assign(run, List.copyOf(fresh.entrySet()), byKey);
        int withoutSeason = describe(run);
        if (withoutSeason > 0) {
            // Model czasem gubi pojedynczy rodzaj; drugie pytanie, tylko o niego, zwykle wystarcza.
            withoutSeason = describe(run);
        }
        return skipped + withoutSeason == 0 ? null
                : "Model pominął artykuły: " + skipped + ", rodzaje bez sezonu: " + withoutSeason
                        + ". Uruchom jeszcze raz, zapyta tylko o nie.";
    }

    /** Przypisuje nazwy do rodzajów; zwraca, ile model pominął. */
    private int assign(ProduceCalendarRun run, List<Map.Entry<String, String>> waiting,
            Map<String, ProduceKind> byKey) {
        int skipped = 0;
        for (int from = 0; from < waiting.size(); from += NAMES_BATCH) {
            progress(run, ProduceCalendarRun.Stage.NAMES, from, waiting.size());
            List<Map.Entry<String, String>> batch = waiting.subList(from, Math.min(from + NAMES_BATCH, waiting.size()));
            List<String> answers = model.assign(batch.stream().map(Map.Entry::getValue).toList(),
                    byKey.values().stream().map(ProduceKind::getName).sorted().toList());
            List<ProduceKindName> rows = new ArrayList<>();
            for (int i = 0; i < batch.size(); i++) {
                String answer = answers.get(i);
                if (answer == null) {
                    skipped++;
                } else {
                    rows.add(new ProduceKindName(batch.get(i).getKey(), batch.get(i).getValue(), kind(byKey, answer)));
                }
            }
            names.saveAll(rows);
        }
        return skipped;
    }

    /** Opisuje sezon rodzajów, które go nie mają; zwraca, ile model pominął. */
    private int describe(ProduceCalendarRun run) {
        List<ProduceKind> waiting = kinds.findActive().stream().filter(kind -> !kind.isDescribed()).toList();
        Map<UUID, List<Integer>> monthSales = waiting.isEmpty() ? Map.of() : monthSales();
        int skipped = 0;
        for (int from = 0; from < waiting.size(); from += SEASONS_BATCH) {
            progress(run, ProduceCalendarRun.Stage.SEASONS, from, waiting.size());
            List<ProduceKind> batch = waiting.subList(from, Math.min(from + SEASONS_BATCH, waiting.size()));
            List<ProduceCalendarModel.Season> seasons = model.seasons(batch.stream()
                    .map(kind -> new ProduceCalendarModel.KindSales(kind.getName(), monthSales.get(kind.getId())))
                    .toList());
            List<ProduceKind> described = new ArrayList<>();
            for (int i = 0; i < batch.size(); i++) {
                ProduceCalendarModel.Season season = seasons.get(i);
                if (season == null) {
                    skipped++;
                } else {
                    batch.get(i).describe(season.category(), season.core(), season.monthDemand(),
                            season.monthOrigins(), season.shelfLifeDays(), season.note());
                    described.add(batch.get(i));
                }
            }
            kinds.saveAll(described);
        }
        progress(run, ProduceCalendarRun.Stage.SEASONS, waiting.size(), waiting.size());
        return skipped;
    }

    /**
     * Sprzedaż rodzajów w miesiącach ostatniego pełnego roku wobec najlepszego miesiąca (100), ze wszystkich sklepów.
     * Model dostaje tylko te proporcje, bez kwot i bez podziału na sklepy.
     */
    private Map<UUID, List<Integer>> monthSales() {
        Map<String, UUID> kindOfName = new HashMap<>();
        for (ProduceKindName name : names.findAllWithKind()) {
            if (name.getKind() != null) {
                kindOfName.put(name.getNameKey(), name.getKind().getId());
            }
        }
        LocalDate to = LocalDate.now(StoreTime.ZONE).withDayOfMonth(1).minusDays(1);
        Map<UUID, double[]> sums = new HashMap<>();
        for (ProduceSalesRepository.MonthSales row : sales.findMonthSales(to.plusDays(1).minusYears(1), to,
                FULL_YEAR_DAYS)) {
            UUID kind = kindOfName.get(key(row.getName()));
            if (kind != null) {
                sums.computeIfAbsent(kind, id -> new double[ProduceSeason.MONTHS])[row.getMonth() - 1]
                        += row.getGross().doubleValue();
            }
        }
        Map<UUID, List<Integer>> result = new HashMap<>();
        sums.forEach((kind, months) -> {
            double top = Arrays.stream(months).max().orElse(0);
            if (top > 0) {
                result.put(kind, Arrays.stream(months).mapToObj(value -> (int) Math.round(Math.max(value, 0) / top * 100))
                        .toList());
            }
        });
        return result;
    }

    /** Rodzaj o tej nazwie, w razie potrzeby nowy; pusta nazwa = to nie warzywo ani owoc. */
    private ProduceKind kind(Map<String, ProduceKind> byKey, String name) {
        String key = key(name);
        if (key.isEmpty()) {
            return null;
        }
        ProduceKind known = byKey.get(key);
        if (known == null) {
            known = kinds.save(new ProduceKind(name.strip()));
            byKey.put(key, known);
        }
        return known;
    }

    private void progress(ProduceCalendarRun run, ProduceCalendarRun.Stage stage, int done, int total) {
        run.progress(stage, done, total);
        runs.save(run);
    }

    @Transactional
    public void update(UUID kindId, ProduceKindRequest request, UUID userId) {
        ProduceKind kind = active(kindId);
        String name = request.name().strip();
        requireFree(key(name), kindId);
        String note = request.note() == null || request.note().isBlank() ? null : request.note().strip();
        kind.edit(name, request.category(), request.core(), request.monthDemand(), request.monthOrigins(),
                request.shelfLifeDays(), note, user(userId));
    }

    @Transactional
    public void delete(UUID kindId, UUID userId) {
        active(kindId).delete(user(userId));
    }

    @Transactional
    public void restore(UUID kindId) {
        ProduceKind kind = kinds.findById(kindId).orElseThrow(ProduceCalendarService::noKind);
        requireFree(kind.getNameKey(), kindId);
        kind.restore();
    }

    @Transactional
    public void move(ProduceNameMoveRequest request, UUID userId) {
        ProduceKindName name = names.findById(request.nameKey())
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono artykułu w kalendarzu"));
        name.move(request.kindId() == null ? null : active(request.kindId()), user(userId));
    }

    private void requireFree(String key, UUID kindId) {
        if (key.isEmpty()) {
            throw ApiException.badRequest("Podaj nazwę");
        }
        if (kinds.existsByNameKeyAndDeletedAtIsNullAndIdNot(key, kindId)) {
            throw ApiException.conflict("Jest już rodzaj o tej nazwie");
        }
    }

    private ProduceKind active(UUID kindId) {
        return kinds.findById(kindId).filter(kind -> kind.getDeletedAt() == null)
                .orElseThrow(ProduceCalendarService::noKind);
    }

    private static ApiException noKind() {
        return ApiException.notFound("Nie znaleziono rodzaju w kalendarzu");
    }

    private AppUser user(UUID userId) {
        return users.getReferenceById(userId);
    }
}
