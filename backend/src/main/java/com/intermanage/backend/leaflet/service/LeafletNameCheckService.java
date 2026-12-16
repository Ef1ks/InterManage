package com.intermanage.backend.leaflet.service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.intermanage.backend.ai.component.AiUsageMeter;
import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.dataentry.dto.CatalogProduct;
import com.intermanage.backend.leaflet.component.LeafletNameMatcher;
import com.intermanage.backend.leaflet.dto.LeafletLineResponse;
import com.intermanage.backend.leaflet.dto.LeafletResponse;
import com.intermanage.backend.leaflet.entity.PromoLeafletNameCheck;
import com.intermanage.backend.leaflet.repository.PromoLeafletNameCheckRepository;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Sprawdzenie, czy artykuł z kartoteki znaleziony po EAN-ie z gazetki to towar z gazetki: AI porównuje nazwę i markę
 * z gazetki z nazwą i marką z Mercalys. Wynik pary (EAN, ITM8, oba teksty) jest zapamiętany, więc model dostaje tylko
 * nowe pary; artykuł wybrany ręcznie uznajemy za sprawdzony. Sprawdzamy tylko pozycje do opracowania (bez kodu MEA),
 * a zakończone przed dziś pomijamy.
 */
@Service
public class LeafletNameCheckService {

    private static final Logger log = LoggerFactory.getLogger(LeafletNameCheckService.class);

    private static final ZoneId STORE_ZONE = ZoneId.of("Europe/Warsaw");
    /** Tyle par w jednym zapytaniu do modelu. */
    private static final int BATCH = 60;
    /** Tyle zapytań naraz (gazetka ma kilkaset par, kolejno trwałoby to ponad minutę). */
    private static final int PARALLEL = 4;
    private static final int MAX_TEXT = 800;

    private final PromoLeafletNameCheckRepository checks;
    private final StoreRepository stores;
    private final LeafletNameMatcher matcher;
    /** Jedno sprawdzanie naraz w sklepie, żeby te same pary nie poszły do modelu dwa razy. */
    private final Map<UUID, ReentrantLock> running = new ConcurrentHashMap<>();

    public LeafletNameCheckService(PromoLeafletNameCheckRepository checks, StoreRepository stores,
            LeafletNameMatcher matcher) {
        this.checks = checks;
        this.stores = stores;
        this.matcher = matcher;
    }

    /** Tekst z gazetki do porównania: marka i nazwa produktu. */
    static String leafletText(String brand, String name) {
        return text(brand, name);
    }

    /** Tekst z kartoteki do porównania: marka i nazwa artykułu z Mercalys. */
    static String catalogText(CatalogProduct product) {
        return text(product.brand(), product.name());
    }

    private static String text(String brand, String name) {
        String joined = Stream.of(brand, name).filter(part -> part != null && !part.isBlank()).map(String::strip)
                .collect(Collectors.joining(" ")).replaceAll("\\s+", " ");
        return joined.length() > MAX_TEXT ? joined.substring(0, MAX_TEXT) : joined;
    }

    /** Para do sprawdzenia: klucz EAN-u z gazetki, ITM8 artykułu i oba teksty. */
    record Subject(String ean, String itm8, String leafletText, String catalogText) {
    }

    /** Zapamiętane wyniki dla par (najnowszy dla tych samych tekstów); pary bez wyniku nie mają wpisu. */
    Map<Subject, PromoLeafletNameCheck> stored(UUID storeId, Collection<Subject> subjects) {
        if (subjects.isEmpty()) {
            return Map.of();
        }
        Map<Subject, PromoLeafletNameCheck> result = new HashMap<>();
        List<String> eans = subjects.stream().map(Subject::ean).distinct().toList();
        Set<Subject> wanted = new HashSet<>(subjects);
        // Od najstarszego, więc późniejszy wynik tej samej pary nadpisuje wcześniejszy.
        for (PromoLeafletNameCheck check : checks.findByStoreIdAndEanInOrderByCheckedAtAsc(storeId, eans)) {
            Subject subject = new Subject(check.getEan(), check.getItm8(), check.getLeafletText(),
                    check.getCatalogText());
            if (wanted.contains(subject)) {
                result.put(subject, check);
            }
        }
        return result;
    }

    /**
     * Porównanie nazw na żądanie osoby (nigdy przy samym otwarciu ani wgraniu gazetki, bo każde zapytanie kosztuje):
     * trwające pozycje do opracowania z artykułem po EAN-ie bez zapamiętanego wyniku idą do modelu poza transakcją, a każda paczka
     * zapisuje się od razu po odpowiedzi, więc błąd jednej nie kasuje pozostałych i kolejne kliknięcie pyta tylko
     * o resztę. W sklepie idzie jedno sprawdzanie naraz: drugie czeka i dostaje wyniki pierwszego. Model niedostępny
     * = pozycje bez wyniku i {@code nameCheckError} w odpowiedzi.
     */
    public LeafletResponse check(UUID storeId, UUID userId, Supplier<LeafletResponse> load) {
        ReentrantLock lock = running.computeIfAbsent(storeId, id -> new ReentrantLock());
        lock.lock();
        try {
            LeafletResponse leaflet = load.get();
            List<Subject> subjects = pending(leaflet);
            if (subjects.isEmpty()) {
                return leaflet;
            }
            if (!matcher.available()) {
                return withError(leaflet, "Sprawdzanie nazw przez AI nie jest skonfigurowane (brak klucza Gemini)");
            }
            String error = ask(storeId, userId, subjects);
            LeafletResponse reloaded = load.get();
            if (error == null) {
                return reloaded;
            }
            log.warn("Nie sprawdzono wszystkich nazw gazetki {} w sklepie {}: {}", leaflet.id(), storeId, error);
            return withError(reloaded, error);
        } finally {
            lock.unlock();
        }
    }

    /** Pary bez wyniku: trwające pozycje do opracowania z artykułem znalezionym po EAN-ie, bez ręcznego wyboru. */
    private static List<Subject> pending(LeafletResponse leaflet) {
        LocalDate today = LocalDate.now(STORE_ZONE);
        Set<Subject> pending = new LinkedHashSet<>();
        for (LeafletLineResponse line : leaflet.lines()) {
            CatalogProduct product = line.product();
            if (!LeafletService.toProcess(line.meaCode()) || product == null || product.itm8() == null
                    || line.linkId() != null || line.nameMatches() != null || line.dateTo().isBefore(today)) {
                continue;
            }
            pending.add(new Subject(LeafletService.key(line.ean()), product.itm8(),
                    leafletText(line.brand(), line.name()), catalogText(product)));
        }
        return new ArrayList<>(pending);
    }

    private static LeafletResponse withError(LeafletResponse leaflet, String error) {
        return new LeafletResponse(leaflet.id(), leaflet.year(), leaflet.week(), leaflet.fileName(),
                leaflet.uploadedAt(), leaflet.uploadedBy(), leaflet.lines(), leaflet.pendingMeaCodes(), error);
    }

    /** Pyta model paczkami i zapisuje każdą od razu; zwraca pierwszy błąd (po nim nie rusza kolejnych paczek). */
    private String ask(UUID storeId, UUID userId, List<Subject> subjects) {
        AiUsageMeter.Scope usage = AiUsageMeter.scope(storeId, userId);
        AtomicReference<String> error = new AtomicReference<>();
        // Zamknięcie wykonawcy czeka na wszystkie paczki.
        try (ExecutorService executor = Executors.newFixedThreadPool(PARALLEL, Thread.ofVirtual().factory())) {
            for (int from = 0; from < subjects.size(); from += BATCH) {
                List<Subject> batch = subjects.subList(from, Math.min(from + BATCH, subjects.size()));
                executor.submit(() -> {
                    if (error.get() != null) {
                        return;
                    }
                    try {
                        List<LeafletNameMatcher.Pair> pairs = batch.stream().map(subject ->
                                new LeafletNameMatcher.Pair(subject.leafletText(), subject.catalogText())).toList();
                        if (!save(storeId, batch, AiUsageMeter.call(usage, () -> matcher.compare(pairs)))) {
                            error.compareAndSet(null, "Model nie ocenił wszystkich pozycji gazetki");
                        }
                    } catch (GeminiJsonClient.Unavailable e) {
                        error.compareAndSet(null, e.getMessage());
                    } catch (Exception e) {
                        log.error("Błąd sprawdzania nazw gazetki w sklepie {}", storeId, e);
                        error.compareAndSet(null, "Nieoczekiwany błąd sprawdzania");
                    }
                });
            }
        }
        return error.get();
    }

    /** Zapisuje ocenione pary paczki; {@code false} = model którąś pominął (zostaje do sprawdzenia). */
    private boolean save(UUID storeId, List<Subject> subjects, List<LeafletNameMatcher.Verdict> verdicts) {
        var store = stores.getReferenceById(storeId);
        List<PromoLeafletNameCheck> rows = new ArrayList<>(subjects.size());
        for (int i = 0; i < subjects.size(); i++) {
            Subject subject = subjects.get(i);
            LeafletNameMatcher.Verdict verdict = verdicts.get(i);
            if (verdict != null) {
                rows.add(new PromoLeafletNameCheck(store, subject.ean(), subject.itm8(), subject.leafletText(),
                        subject.catalogText(), verdict.matches(), verdict.matches() ? null : verdict.reason()));
            }
        }
        checks.saveAll(rows);
        return rows.size() == subjects.size();
    }
}
