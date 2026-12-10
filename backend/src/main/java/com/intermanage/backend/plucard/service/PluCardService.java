package com.intermanage.backend.plucard.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Limit;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.agent.service.PendingLabelsMacroService;
import com.intermanage.backend.ai.component.AiUsageMeter;
import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.dto.AiUsageSummary;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.ScanFiles;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.plucard.component.LabelBarcodes;
import com.intermanage.backend.plucard.component.PluCardMacro;
import com.intermanage.backend.plucard.component.PluLabelReader;
import com.intermanage.backend.plucard.component.PluText;
import com.intermanage.backend.plucard.dto.PluCardResponse;
import com.intermanage.backend.plucard.dto.PluCardUpdateRequest;
import com.intermanage.backend.plucard.entity.PluCardRequest;
import com.intermanage.backend.plucard.mapper.PluCardMapper;
import com.intermanage.backend.plucard.repository.PluCardCatalogRepository;
import com.intermanage.backend.plucard.repository.PluCardRequestRepository;
import com.intermanage.backend.product.entity.Product;

/**
 * Karta PLU ze zdjęcia etykiety: AI odczytuje skład, producenta, przechowywanie i rodzaj towaru oraz wskazuje artykuł
 * wagowy z kartoteki. Pewny odczyt ({@value #CERTAIN_TEXT} i więcej) od razu zleca makro Karty PLU na komputerze
 * sklepu; niepewny czeka na wybór artykułu na telefonie. Po udanym makrze serwer woła „Wywołaj teraz” oczekujących
 * etykiet i cen na kasy (harmonogramu automatu nie przesuwa; gdy już trwają, karta czeka na ich koniec).
 */
@Service
public class PluCardService {

    private static final Logger log = LoggerFactory.getLogger(PluCardService.class);
    private static final String CERTAIN_TEXT = "0.9";
    static final BigDecimal CERTAIN = new BigDecimal(CERTAIN_TEXT);
    private static final int CANDIDATES = 4;
    private static final int RECENT = 20;
    private static final int SEARCH_LIMIT = 30;
    private static final Set<AgentMacroStatus> WAITING = Set.of(AgentMacroStatus.QUEUED, AgentMacroStatus.OFFERED);

    private final PluCardRequestRepository requests;
    private final PluCardCatalogRepository catalog;
    private final PluLabelReader reader;
    private final PluCardMapper mapper;
    private final AgentMacroService macros;
    private final AgentMacroJobRepository jobs;
    private final PendingLabelsMacroService pendingLabels;
    private final AppUserRepository users;
    private final TransactionTemplate transaction;
    private final String section;
    private final String labelFormat;

    public PluCardService(PluCardRequestRepository requests, PluCardCatalogRepository catalog, PluLabelReader reader,
            PluCardMapper mapper, AgentMacroService macros, AgentMacroJobRepository jobs,
            PendingLabelsMacroService pendingLabels, AppUserRepository users, TransactionTemplate transaction,
            @Value("${app.plu-card.section:1}") String section,
            @Value("${app.plu-card.label-format:83}") String labelFormat) {
        this.requests = requests;
        this.catalog = catalog;
        this.reader = reader;
        this.mapper = mapper;
        this.macros = macros;
        this.jobs = jobs;
        this.pendingLabels = pendingLabels;
        this.users = users;
        this.transaction = transaction;
        this.section = section;
        this.labelFormat = labelFormat;
    }

    /**
     * Zdjęcie etykiety: odczyt modelem (poza transakcją, kilka sekund), zapis i przy pewnym odczycie od razu makro.
     * Gdy makra nie da się zlecić (np. wyłączone w sklepie), karta czeka na potwierdzenie, a błąd pokaże się przy nim.
     */
    public PluCardResponse scan(UUID storeId, MultipartFile file, UUID userId) {
        byte[] content = ScanFiles.content(file);
        String contentType = ScanFiles.contentType(content);
        if (contentType == null || contentType.equals("application/pdf")) {
            throw ApiException.badRequest("Wgraj zdjęcie etykiety (JPG, PNG albo WEBP)");
        }
        List<Product> articles = transaction.execute(status -> catalog.findScaleArticles(storeId));
        if (articles.isEmpty()) {
            throw ApiException.conflict("W kartotece sklepu nie ma artykułów wagowych (kod 24). Wgraj raport "
                    + "produktów w Imporcie danych.");
        }
        List<String> labels = articles.stream().map(PluCardService::label).toList();
        AiUsageMeter.Scope usage = AiUsageMeter.scope(storeId, userId);
        PluLabelReader.Reading reading;
        try {
            reading = AiUsageMeter.call(usage, () -> reader.read(content, contentType, labels));
        } catch (GeminiJsonClient.Unavailable e) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Nie udało się odczytać etykiety: " + e.getMessage() + ". Spróbuj ponownie za chwilę.");
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        // Najpierw kody EAN z etykiety: artykuł z kodem nie wymaga zgadywania. Propozycje AI dopiero bez trafienia.
        List<String> barcodes = LabelBarcodes.valid(reading.barcodes());
        List<Product> byCode = transaction.execute(status -> byCodes(storeId, LabelBarcodes.keys(barcodes), articles));
        boolean barcodeMatch = !byCode.isEmpty();
        boolean certain = barcodeMatch ? byCode.size() == 1
                : reading.articleNo() >= 1 && reading.articleNo() <= articles.size()
                        && reading.confidence() != null && reading.confidence().compareTo(CERTAIN) >= 0;
        // Niepewny odczyt: propozycje z marką producenta z etykiety przed innymi (model potrafi wskazać podobną
        // nazwę innej marki, np. Sokołów przy etykiecie Pekpol).
        List<UUID> candidates = barcodeMatch
                ? byCode.stream().limit(CANDIDATES).map(Product::getId).toList()
                : candidates(reading, articles, !certain);
        BigDecimal confidence = barcodeMatch ? (byCode.size() == 1 ? BigDecimal.ONE : null) : reading.confidence();
        UUID id = transaction.execute(status -> {
            PluCardRequest request = new PluCardRequest(storeId, contentType, content,
                    users.getReferenceById(userId));
            request.describe(PluText.clean(reading.labelName(), 200),
                    PluText.composition(reading.composition(), reading.nutrition()),
                    PluText.clean(reading.producer(), PluText.PRODUCER_LENGTH),
                    PluText.clean(reading.storage(), PluText.STORAGE_LENGTH), reading.productType());
            request.propose(candidates, confidence);
            request.readBarcodes(barcodes, barcodeMatch);
            if (!candidates.isEmpty()) {
                request.choose(articles.stream().filter(product -> product.getId().equals(candidates.getFirst()))
                        .findFirst().orElseThrow());
            }
            return requests.save(request).getId();
        });
        boolean started = false;
        if (certain) {
            try {
                transaction.executeWithoutResult(status -> send(load(storeId, id), userId));
                started = true;
            } catch (ApiException e) {
                log.info("Karta PLU {} czeka na potwierdzenie: {}", id, e.getMessage());
            }
        }
        boolean autoStarted = started;
        AiUsageSummary summary = usage.summary();
        return transaction.execute(status -> response(load(storeId, id), autoStarted, summary));
    }

    /** Potwierdzenie z telefonu: artykuł i teksty, potem makro (także ponownie po błędzie makra). */
    @Transactional
    public PluCardResponse confirm(UUID storeId, UUID id, PluCardUpdateRequest update, UUID userId) {
        PluCardRequest request = load(storeId, id);
        if (request.getCancelledAt() != null) {
            throw ApiException.conflict("Ta karta PLU jest anulowana");
        }
        // Po skończonym makrze (także udanym, gdy AI pomyliło artykuł) kartę można poprawić i wysłać jeszcze raz.
        if (request.getMacroJobId() != null && !macroStatus(storeId, request.getMacroJobId()).ended()) {
            throw ApiException.conflict("Karta PLU jest właśnie wpisywana na komputerze sklepu");
        }
        Product product = catalog.findInStore(storeId, List.of(update.productId())).stream().findFirst()
                .filter(found -> found.getEan() != null && found.getEan().startsWith("24"))
                .orElseThrow(() -> ApiException.badRequest("Wybierz artykuł wagowy (kod 24) z kartoteki sklepu"));
        request.describe(request.getLabelName(), PluText.clean(update.composition(), PluText.COMPOSITION_LENGTH),
                PluText.clean(update.producer(), PluText.PRODUCER_LENGTH),
                PluText.clean(update.storage(), PluText.STORAGE_LENGTH), update.productType());
        request.setOtherShelfLifeDays(update.shelfLifeDays());
        request.choose(product);
        send(request, userId);
        return response(request, false, null);
    }

    /**
     * Wyszukiwarka artykułów wagowych, gdy żadna propozycja AI nie pasuje.
     * Sam kod (8+ cyfr, np. z etykiety) szuka jak kod kreskowy: wagowy po pierwszych 7 cyfrach, inny po EAN-ie
     * i multikodach. Poza tym każde słowo (bez polskich liter, bez wielkości liter) musi być w nazwie, marce, EAN-ie
     * albo ITM8.
     */
    @Transactional(readOnly = true)
    public List<PluCardResponse.PluCardArticle> search(UUID storeId, String query, String producer) {
        List<String> words = List.of(normalized(query).split(" ")).stream().filter(word -> !word.isEmpty()).toList();
        if (words.isEmpty()) {
            return List.of();
        }
        List<Product> all = catalog.findScaleArticles(storeId);
        String producerText = normalized(producer);
        if (words.stream().allMatch(word -> word.matches("[0-9]{8,14}"))) {
            List<Product> byCode = byCodes(storeId, LabelBarcodes.keys(words), all);
            if (!byCode.isEmpty()) {
                return byCode.stream().limit(SEARCH_LIMIT).map(mapper::toArticle).toList();
            }
        }
        return all.stream()
                .filter(product -> {
                    String text = normalized(String.join(" ", product.getName() == null ? "" : product.getName(),
                            product.getBrand() == null ? "" : product.getBrand(), product.getEan(),
                            product.getItm8() == null ? "" : product.getItm8()));
                    return words.stream().allMatch(text::contains);
                })
                // Marka zgodna z producentem z karty pierwsza (przed ucięciem listy), reszta dalej po nazwie.
                .sorted(java.util.Comparator.comparing((Product product) -> !sameBrand(product, producerText)))
                .limit(SEARCH_LIMIT).map(mapper::toArticle).toList();
    }

    /**
     * Artykuły wagowe z tym kodem: wprost (EAN 24 artykułu) albo przez ITM8 artykułu, który ma ten kod jako EAN
     * główny lub w multikodach (np. kod producenta z etykiety). Kolejność jak {@code all} (po nazwie).
     */
    private List<Product> byCodes(UUID storeId, LabelBarcodes.Keys keys, List<Product> all) {
        if (keys.isEmpty()) {
            return List.of();
        }
        // Puste "in ()" nie przejdzie w każdej bazie, więc pusty zbiór dostaje wartość, której nie ma w kartotece.
        Set<String> eans = keys.eans().isEmpty() ? Set.of("-") : keys.eans();
        Set<String> prefixes = keys.prefixes().isEmpty() ? Set.of("-") : keys.prefixes();
        Set<String> itm8s = new java.util.HashSet<>(catalog.findItm8ByEan(storeId, eans, prefixes));
        itm8s.addAll(catalog.findItm8ByCode(storeId, eans, prefixes));
        return all.stream()
                .filter(product -> keys.matches(product.getEan())
                        || product.getItm8() != null && itm8s.contains(product.getItm8()))
                .toList();
    }

    private static String normalized(String text) {
        String value = PluText.clean(text, Integer.MAX_VALUE);
        return value == null ? "" : value.toUpperCase(java.util.Locale.ROOT);
    }

    @Transactional
    public PluCardResponse get(UUID storeId, UUID id) {
        return response(load(storeId, id), false, null);
    }

    @Transactional
    public List<PluCardResponse> recent(UUID storeId) {
        return requests.findByStoreIdOrderByCreatedAtDesc(storeId, Limit.of(RECENT)).stream()
                .map(request -> response(request, false, null)).toList();
    }

    /** Anulowanie (znacznik): makro, które jeszcze nie ruszyło, też jest anulowane. */
    @Transactional
    public PluCardResponse cancel(UUID storeId, UUID id, UUID userId) {
        PluCardRequest request = load(storeId, id);
        if (request.getCancelledAt() != null) {
            return response(request, false, null);
        }
        if (request.getMacroJobId() != null) {
            AgentMacroStatus status = macroStatus(storeId, request.getMacroJobId());
            if (status == AgentMacroStatus.RUNNING) {
                throw ApiException.conflict("Makro już działa na komputerze sklepu. Zatrzymać je można tylko tam (Esc).");
            }
            if (WAITING.contains(status)) {
                macros.cancel(storeId, request.getMacroJobId(), userId);
            }
        }
        request.cancel(users.getReferenceById(userId), Instant.now());
        return response(request, false, null);
    }

    /** „Przywróć” po anulowaniu: karta wraca, a jej makro (jeśli nie ruszyło) wraca do kolejki. */
    @Transactional
    public PluCardResponse restore(UUID storeId, UUID id) {
        PluCardRequest request = load(storeId, id);
        if (request.getCancelledAt() == null) {
            return response(request, false, null);
        }
        request.restore();
        if (request.getMacroJobId() != null
                && macroStatus(storeId, request.getMacroJobId()) == AgentMacroStatus.CANCELLED) {
            try {
                macros.restore(storeId, request.getMacroJobId());
            } catch (ApiException e) {
                // Makro już nie wróci do kolejki: kartę można wysłać ponownie z telefonu.
                log.debug("Makro karty PLU {} nie wraca do kolejki: {}", id, e.getMessage());
            }
        }
        return response(request, false, null);
    }

    private void send(PluCardRequest request, UUID userId) {
        Product product = request.getProduct();
        if (product == null) {
            throw ApiException.badRequest("Wybierz artykuł z kartoteki");
        }
        String macro = PluCardMacro.build(new PluCardMacro.Card(product.getEan(), product.getName(),
                request.getComposition(), request.getProducer(), request.getStorage(), request.getShelfLifeDays(),
                section, labelFormat));
        AgentMacroApi.Job job = macros.pluCard(request.getStoreId(), "Karta PLU · " + product.getName(), macro,
                product.getEan(), userId);
        request.sent(job.id(), Instant.now());
    }

    /** Karta PLU zapisana: oczekujące etykiety i ceny na kasy od razu („Wywołaj teraz”). */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() != AgentMacroKind.PLU_CARD || event.status() != AgentMacroStatus.DONE) {
            return;
        }
        Thread.ofVirtual().name("plu-card-labels-" + event.jobId()).start(() -> {
            try {
                startLabels(event);
            } catch (RuntimeException e) {
                log.warn("Etykiety po karcie PLU (makro {})", event.jobId(), e);
            }
        });
    }

    private void startLabels(AgentMacroService.MacroEnded event) {
        UUID userId = transaction.execute(status -> requests.findByMacroJobId(event.jobId())
                .filter(request -> request.getLabelsJobId() == null)
                .map(request -> request.getCreatedBy().getId()).orElse(null));
        if (userId == null) {
            return;
        }
        UUID labelsJob;
        try {
            labelsJob = transaction.execute(status -> pendingLabels.runNow(event.storeId(), null, userId).id());
        } catch (ApiException e) {
            // Etykiety już trwają (automat albo inna karta): karta czeka na ich koniec.
            log.info("Etykiety po karcie PLU (makro {}): {}", event.jobId(), e.getMessage());
            labelsJob = transaction.execute(status -> jobs.findFirstByStoreIdAndKindOrderByCreatedAtDesc(
                    event.storeId(), AgentMacroKind.PENDING_LABELS).map(job -> job.getId()).orElse(null));
        }
        UUID started = labelsJob;
        transaction.executeWithoutResult(status -> requests.findByMacroJobId(event.jobId())
                .ifPresent(request -> request.labelsStarted(started)));
    }

    private PluCardResponse response(PluCardRequest request, boolean certain, AiUsageSummary usage) {
        AgentMacroApi.Job macro = request.getMacroJobId() == null ? null
                : macros.get(request.getStoreId(), request.getMacroJobId());
        AgentMacroApi.Job labels = request.getLabelsJobId() == null ? null
                : macros.get(request.getStoreId(), request.getLabelsJobId());
        Map<UUID, Product> found = request.getCandidateIds().isEmpty() ? Map.of()
                : catalog.findInStore(request.getStoreId(), request.getCandidateIds()).stream()
                        .collect(Collectors.toMap(Product::getId, Function.identity()));
        List<PluCardResponse.PluCardArticle> candidates = request.getCandidateIds().stream()
                .map(found::get).filter(product -> product != null).map(mapper::toArticle).toList();
        return mapper.toResponse(request, status(request, macro, labels), certain, pluCode(request, macro), candidates,
                state(macro), state(labels), usage);
    }

    /**
     * Kod PLU: ostatni odczyt skończonego makra (przy nowym kodzie to nadany numer klawisza wagi); bez odczytu (makro
     * jeszcze nie przeszło, RetiloDo sprzed 1.05) kod z kartoteki.
     */
    static String pluCode(PluCardRequest request, AgentMacroApi.Job macro) {
        if (macro != null && AgentMacroStatus.DONE.name().equals(macro.status()) && macro.codes() != null
                && !macro.codes().isEmpty()) {
            return macro.codes().getLast();
        }
        Product product = request.getProduct();
        String plu = product == null || product.getPlu() == null ? ""
                : product.getPlu().strip().replaceFirst("^0+", "");
        return plu.isEmpty() ? null : plu;
    }

    static String status(PluCardRequest request, AgentMacroApi.Job macro, AgentMacroApi.Job labels) {
        if (request.getCancelledAt() != null) {
            return "CANCELLED";
        }
        if (macro == null) {
            return "TO_CONFIRM";
        }
        AgentMacroStatus status = AgentMacroStatus.valueOf(macro.status());
        if (WAITING.contains(status)) {
            return "WAITING";
        }
        if (status == AgentMacroStatus.RUNNING) {
            return "RUNNING";
        }
        if (status != AgentMacroStatus.DONE) {
            return "FAILED";
        }
        if (labels == null || !AgentMacroStatus.valueOf(labels.status()).ended()) {
            return "LABELS";
        }
        return labels.status().equals(AgentMacroStatus.DONE.name()) ? "DONE" : "LABELS_FAILED";
    }

    private static PluCardResponse.MacroState state(AgentMacroApi.Job job) {
        return job == null ? null : new PluCardResponse.MacroState(job.id(), job.status(), job.computer(),
                job.queuePosition(), job.waitReason(), job.message(), job.finishedAt());
    }

    private AgentMacroStatus macroStatus(UUID storeId, UUID jobId) {
        return AgentMacroStatus.valueOf(macros.get(storeId, jobId).status());
    }

    private PluCardRequest load(UUID storeId, UUID id) {
        return requests.findByIdAndStoreId(id, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono karty PLU"));
    }

    /**
     * Wskazany artykuł i podobne z odczytu, każdy raz, najwyżej {@value #CANDIDATES}. {@code brandFirst}: artykuły
     * z marką zgodną z producentem z etykiety przed innymi (kolejność modelu w obu grupach zostaje).
     */
    private static List<UUID> candidates(PluLabelReader.Reading reading, List<Product> articles,
            boolean brandFirst) {
        Set<Integer> numbers = new LinkedHashSet<>();
        numbers.add(reading.articleNo());
        numbers.addAll(reading.alternatives());
        List<Product> found = new ArrayList<>();
        for (int number : numbers) {
            if (number >= 1 && number <= articles.size() && found.size() < CANDIDATES) {
                found.add(articles.get(number - 1));
            }
        }
        if (brandFirst) {
            String producer = normalized(reading.producer());
            found.sort(java.util.Comparator.comparing((Product product) -> !sameBrand(product, producer)));
        }
        return found.stream().map(Product::getId).toList();
    }

    /**
     * Marka artykułu z kartoteki jest w tekście producenta (już {@link #normalized}): któreś jej słowo od 3 liter, np.
     * „PEKPOL” w „PEKPOL OSTROLEKA S.A., UL. …”. Wyrób własny („NASZ WYROB”) i pusty producent nie pasują.
     */
    static boolean sameBrand(Product product, String producer) {
        if (producer == null || producer.isBlank() || product.getBrand() == null) {
            return false;
        }
        String brand = normalized(product.getBrand());
        if (brand.isBlank() || brand.contains("NASZ WYROB")) {
            return false;
        }
        Set<String> producerWords = Set.of(producer.split("[^A-Z0-9]+"));
        return java.util.Arrays.stream(brand.split("[^A-Z0-9]+"))
                .anyMatch(word -> word.length() >= 3 && producerWords.contains(word));
    }

    private static String label(Product product) {
        return String.join(" | ", product.getName() == null ? "" : product.getName(),
                product.getBrand() == null ? "" : product.getBrand(),
                product.getNomenclature() == null ? "" : product.getNomenclature());
    }
}
