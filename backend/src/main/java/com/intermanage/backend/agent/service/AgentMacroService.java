package com.intermanage.backend.agent.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.agent.component.AgentHours;
import com.intermanage.backend.agent.component.AgentMachineStates;
import com.intermanage.backend.agent.component.PendingLabelsMacro;
import com.intermanage.backend.agent.component.PortableHistory;
import com.intermanage.backend.agent.component.SlowComputer;
import com.intermanage.backend.agent.component.ProtocolMacro;
import com.intermanage.backend.agent.component.ProductFileMacro;
import com.intermanage.backend.agent.component.StockTransferMacro;
import com.intermanage.backend.agent.component.SupplierOriginMacro;
import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentFeature;
import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.entity.StoreAgent;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.agent.repository.StoreAgentRepository;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.basedelivery.component.BaseReceiveMacro;
import com.intermanage.backend.market.component.MarketMacro;
import com.intermanage.backend.market.service.MarketAccountService;
import com.intermanage.backend.market.service.MarketImportService;
import com.intermanage.backend.basedelivery.component.Itm8Macro;
import com.intermanage.backend.basedelivery.component.MeaCodeMacro;
import com.intermanage.backend.basedelivery.dto.BaseDeliveryResponse;
import com.intermanage.backend.basedelivery.dto.MeaOverview;
import com.intermanage.backend.basedelivery.service.BaseDeliveryService;
import com.intermanage.backend.basedelivery.service.BaseReceivingService;
import com.intermanage.backend.basedelivery.service.MeaCodeService;
import com.intermanage.backend.cadtop.component.CadPriorityMacro;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.component.MacroSteps;
import com.intermanage.backend.common.component.SameArticles;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.component.InvoiceCloseMacro;
import com.intermanage.backend.dataentry.component.PriceControlMacro;
import com.intermanage.backend.importguide.component.ReportSaveMacro;
import com.intermanage.backend.intake.component.DepositMacro;
import com.intermanage.backend.plucard.component.PluCodesMacro;
import com.intermanage.backend.promotion.component.PriceChangeMacro;
import com.intermanage.backend.promotion.component.ProImportMacro;
import com.intermanage.backend.promotion.component.PromoEntryMacro;
import com.intermanage.backend.nomenclature.entity.Nomenclature;
import com.intermanage.backend.nomenclature.entity.NomenclatureLevel;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Makra Mercalys zlecane z przeglądarki na wolnym komputerze sklepu, także z innego miasta. Treść makra składa
 * serwer (agent nie wykona dowolnego tekstu z przeglądarki).
 *
 * <p>Wybór komputera: agent sklepu zgłasza co kilka sekund stan komputera ({@link AgentMachineStates}). Zlecenie
 * dostaje komputer z działającym odtwarzaczem makr, odblokowanym ekranem i bez innego makra, najdłużej nieużywany
 * (wolny = {@link #FREE_AFTER} bez ruchu myszy i klawiatury), przy remisie preferowany. Agent pokazuje odliczanie
 * ({@link #COUNTDOWN_SECONDS}) z „Anuluj”: anulowanie albo brak odpowiedzi w {@link #OFFER_TIMEOUT} przekazuje
 * zlecenie kolejnemu komputerowi.
 *
 * <p>Kolejka: w sklepie najwyżej jedno makro naraz. Zlecenie z przeglądarki, które nie może ruszyć od razu (trwa
 * inne makro, żaden komputer nie jest wolny, wszyscy anulowali), czeka w bazie ({@link AgentMacroStatus#QUEUED}) i
 * rusza samo, po kolei według chwili zlecenia ({@link #dispatch}); nie wygasa, zdejmuje je tylko „Anuluj”. Kolejkę
 * przesuwa każde zgłoszenie agenta (agent czeka na makro jednym długim żądaniem po drugim, więc zgłasza się co
 * najwyżej co minutę) i każdy odczyt stanu, a kolejka leży w bazie: restart serwera albo zamknięta przeglądarka
 * niczego nie gubią. Makra serwera (pliki nowych artykułów, zmiany cen, ITM8 po
 * aktualizacji) mają własne czekanie w swoich tabelach i ustępują kolejce: przy trwającym albo czekającym makrze
 * dostają 409 i serwer ponawia je sam.
 */
@Service
public class AgentMacroService {

    /** Odliczanie przed każdym makrem (przy zmianach cen: tyle bez ruchu przy komputerze). */
    public static final int COUNTDOWN_SECONDS = 2;
    /** Komputer bez ruchu myszy i klawiatury tyle czasu jest wolny (używane też dostają zlecenie, ale na końcu). */
    public static final Duration FREE_AFTER = Duration.ofMinutes(2);
    /** Tyle komputer ma na odliczanie i start (zgłoszenie co kilka sekund + odliczanie + zapas). */
    public static final Duration OFFER_TIMEOUT = Duration.ofSeconds(30);
    /** Agent bez zgłoszenia tyle czasu w trakcie makra = komputer przestał odpowiadać. */
    public static final Duration LOST_AFTER = Duration.ofMinutes(2);
    public static final Duration RUN_TIMEOUT = Duration.ofHours(2);
    /**
     * Kody MEA (integracja jednego pliku trwa do kilku minut), ITM8 z cadencier (setki kart po ok. 10 s) i nowe
     * artykuły (integracja jednego pliku do 45 min).
     */
    public static final Duration LONG_RUN_TIMEOUT = Duration.ofHours(6);
    /** Tyle wstecz i tyle makr pokazuje lista ostatnich makr sklepu. */
    private static final Duration RECENT = Duration.ofHours(12);
    private static final int RECENT_LIMIT = 15;
    private static final String SERVER_REQUEST = "Intermanage, po aktualizacji danych";
    /** Po „Anuluj” na wszystkich komputerach zlecenie z kolejki wraca do nich dopiero po tym czasie. */
    public static final Duration DECLINED_RETRY = Duration.ofMinutes(10);
    /** Tyle wyniku makra idzie w powiadomieniu na żywo; całość jest przy makrze. */
    private static final int MESSAGE_LENGTH = 2000;
    private static final String WAITS_FOR_INVENTORY = "czeka, aż wczyta się poprzednia inwentaryzacja";
    private static final String WAITS_FOR_EARLIER = "czeka na wcześniejsze makro sklepu";
    /** Zgłoszenie „wolny” liczy się jako koniec makra dopiero tyle po starcie (zgłoszenie sprzed startu w drodze). */
    private static final Duration RESULT_GRACE = Duration.ofSeconds(30);

    /** Makra dostawy z bazy: polecenia odtwarzacza od 0.67 i wysyłka bonów przez agenta od 1.8.0. */
    private static final Set<AgentMacroKind> BASE_KINDS = Set.of(AgentMacroKind.BASE_RECEIVE,
            AgentMacroKind.BASE_CLOSE);
    private static final int BASE_PLAYER_MINOR = 67;
    /** Makra, które na końcu wysyłają ceny na kasy ({@code WEBTILLS}, odtwarzacz jak oczekujące etykiety). */
    private static final Set<AgentMacroKind> TILLS_KINDS = Set.of(AgentMacroKind.PRICE_CONTROL,
            AgentMacroKind.PROMO_ENTRY, AgentMacroKind.REGULAR_PRICE, AgentMacroKind.MARKDOWN, AgentMacroKind.CODE_LINK,
            AgentMacroKind.PLU_CARD, AgentMacroKind.SALE_FIX, AgentMacroKind.BASE_CARDS);
    /**
     * Makra zlecane z kolektora (bez osoby): czekają w kolejce jak zlecenia z przeglądarki i wymagają włączonych makr
     * z przeglądarki.
     */
    private static final Set<AgentMacroKind> FROM_COLLECTOR_KINDS = Set.of(AgentMacroKind.PROMO_ENTRY,
            AgentMacroKind.PROTOCOL, AgentMacroKind.INVENTORY_LOAD);
    /**
     * Makra „Wprowadź całą dostawę” z bazy: z automatu (bez osoby) też czekają w kolejce na wolny komputer, bo
     * przebieg stanąłby na pierwszym zajętym komputerze.
     */
    private static final Set<AgentMacroKind> BASE_RUN_KINDS = Set.of(AgentMacroKind.ITM8_COLLECT,
            AgentMacroKind.ITM8_APPLY, AgentMacroKind.BASE_RECEIVE, AgentMacroKind.BASE_CLOSE,
            AgentMacroKind.REGULAR_PRICE, AgentMacroKind.BASE_CARDS);
    /** Makra zlecane przez serwer po pojawieniu się pliku: wynik idzie w powiadomieniu. */
    private static final Set<AgentMacroKind> SERVER_KINDS = Set.of(AgentMacroKind.PRODUCT_FILES,
            AgentMacroKind.PRICE_CONTROL);
    /**
     * Makra, które idą w sklepie same: zakończenie dostaw z bazy, zamknięcie faktur (integracja PZ) i wczytanie plików
     * nowych artykułów (CADBEZP). Czekają na koniec wszystkich makr sklepu, a w trakcie nie rusza żadne inne. Pozostałe
     * idą równolegle, każde na innym komputerze.
     */
    private static final Set<AgentMacroKind> EXCLUSIVE_KINDS = Set.of(AgentMacroKind.BASE_CLOSE,
            AgentMacroKind.INVOICE_CLOSE, AgentMacroKind.PRODUCT_FILES, AgentMacroKind.SUPPLIER_ORIGIN);
    /** {@code reference} multikodów po dopięciu kodów: jedyna aktualizacja danych z serwera, która czeka w kolejce. */
    public static final String PRODUCT_CODES_REFERENCE = "product-codes";
    private static final String WAITS_FOR_EXCLUSIVE = "czeka, aż skończą się pozostałe makra sklepu (to makro idzie "
            + "samo)";
    /**
     * Makra, które po błędzie wznawia się od pierwszego nieskończonego kroku ({@code #STEP}): pozycje są od siebie
     * niezależne, a każda zaczyna od swojego ekranu. Promocje z kolektora wznawiają się w tej samej operacji
     * ({@code PromoEntryMacro.resume}). Zmiany cen ponawia {@code retry} (tylko niewczytane przez program sklepu),
     * dostawa z bazy wie sama, co już zrobiono, a zamknięcie faktur ma etapy zależne od siebie (numery zamówień
     * z wcześniejszego etapu), więc rusza od początku ({@link #repeat}).
     */
    private static final Set<AgentMacroKind> RESUMABLE_KINDS = Set.of(AgentMacroKind.MEA_CODES,
            AgentMacroKind.ITM8_APPLY, AgentMacroKind.CAD_PRIORITY, AgentMacroKind.PRODUCT_FILES,
            AgentMacroKind.PROMO_ENTRY, AgentMacroKind.PLU_PRIORITY, AgentMacroKind.PRO_IMPORT,
            AgentMacroKind.PLU_CODES);
    /**
     * Zlecenia z asystenta zmieniające artykuł: dwa o tym samym artykule idą po kolei, bo późniejsze zakłada wynik
     * wcześniejszego (przeniesienie stanu wpisuje kod, który następne makro przenosi na inny artykuł), także gdy
     * zleciły je różne osoby.
     */
    private static final Set<AgentMacroKind> ARTICLE_KINDS = Set.of(AgentMacroKind.STOCK_TRANSFER,
            AgentMacroKind.CODE_LINK, AgentMacroKind.ARTICLE_DELETE);
    /** Kod wpisywany przez makro w pole artykułu albo ITM8 z jego opisu. */
    private static final Pattern ARTICLE_CODE = Pattern.compile("\\^a(\\d{7,14})\\{|ITM8 (\\d{5,13})");
    private static final String WAITS_FOR_ARTICLE = "czeka na wcześniejsze makro tego samego artykułu";
    /**
     * Zadania z asystenta: kilka zleceń jednej osoby idzie po kolei na tym samym komputerze, zamiast zajmować
     * następne ({@link #waitsForOwn}, {@link #lastComputer}). Zadania różnych osób idą dalej naraz.
     */
    private static final Set<AgentMacroKind> TASK_KINDS = Set.of(AgentMacroKind.STOCK_TRANSFER,
            AgentMacroKind.CODE_LINK, AgentMacroKind.ARTICLE_DELETE, AgentMacroKind.SALE_FIX, AgentMacroKind.PLU_CARD,
            AgentMacroKind.PROMO_ENTRY, AgentMacroKind.REGULAR_PRICE, AgentMacroKind.PROTOCOL);
    private static final String WAITS_FOR_OWN = "czeka na Twoje wcześniejsze zadanie na tym samym komputerze";
    /** Tyle po końcu zadania następne tej osoby idzie na ten sam komputer (np. usunięcie po przeniesieniu stanu). */
    private static final Duration SAME_COMPUTER = Duration.ofMinutes(2);
    /** Nieudane makro nowych artykułów mogło zostawić dostawcę bazy na Pochodz. 2. */
    private static final String WAITS_FOR_ORIGIN = "dostawcy z bazy mogą mieć jeszcze Pochodz. 2, makra ruszą, gdy "
            + "wrócą na 1";
    private static final Pattern RESUMED_TITLE = Pattern.compile(" · wznowione, krok \\d+ z \\d+$");
    private static final Pattern ORDER_CODE = Pattern.compile("(\\d{1,10})=(\\d{1,20})");
    private static final Pattern CLOSED_CODE = Pattern.compile("zamkniete=(\\d{1,20})");
    /** Zamówienie w treści „Zakończ dostawę” ({@code BaseReceiveMacro.close}). */
    private static final Pattern CLOSE_ORDER = Pattern.compile("(?m)^WEBRESULT\\|(\\d{1,20})\\|");

    /** Makro zaproponowane komputerowi (budzi agenta, który na nie czeka). */
    public record MacroOffered(UUID agentId) {
    }

    /** Nieudane makro ruszyło od początku jako nowe zlecenie: powiązania przechodzą na nowe. */
    public record MacroRepeated(UUID storeId, UUID previousId, UUID jobId) {
    }

    /** Makro sklepu się skończyło (wynik, błąd, anulowanie, brak komputera): może ruszyć następne. */
    public record MacroEnded(UUID storeId, UUID jobId, AgentMacroKind kind, AgentMacroStatus status) {
    }

    /** Dostawcy bazy wrócili na Pochodz. 1; {@code jobIds}: makra nowych artykułów, które ich zmieniły. */
    public record SuppliersRestored(UUID storeId, List<UUID> jobIds) {
    }

    /**
     * Komputer sklepu właśnie może wziąć makro: włączony, odblokowany, z odtwarzaczem i bez makra, a przed chwilą nie
     * mógł. Na to zdarzenie czekają automaty, którym brakowało komputera (w nocy wszystkie są wyłączone).
     */
    public record ComputerFree(UUID storeId) {
    }

    private static final String PAUSED = "wyłączony w Ustawieniach sklepu";

    private final AgentMacroJobRepository jobs;
    private final StoreAgentRepository agents;
    private final AgentMachineStates states;
    private final StoreRepository stores;
    private final AppUserRepository users;
    private final BaseDeliveryService deliveries;
    private final MeaCodeService meaCodes;
    private final BaseReceivingService receiving;
    private final LiveEvents live;
    private final ApplicationEventPublisher events;
    private final StoreAgentFeatureService features;
    private final StoreAgentMacroComputerService macroComputers;
    private final NomenclatureRepository nomenclatures;
    private final MarketAccountService marketAccounts;
    private final MarketImportService marketImports;
    private final AgentHours hours;

    public AgentMacroService(AgentMacroJobRepository jobs, StoreAgentRepository agents, AgentMachineStates states,
            StoreRepository stores, AppUserRepository users, BaseDeliveryService deliveries, MeaCodeService meaCodes,
            BaseReceivingService receiving, LiveEvents live, ApplicationEventPublisher events,
            StoreAgentFeatureService features, StoreAgentMacroComputerService macroComputers,
            NomenclatureRepository nomenclatures, MarketAccountService marketAccounts,
            MarketImportService marketImports, AgentHours hours) {
        this.hours = hours;
        this.marketAccounts = marketAccounts;
        this.marketImports = marketImports;
        this.nomenclatures = nomenclatures;
        this.features = features;
        this.macroComputers = macroComputers;
        this.events = events;
        this.receiving = receiving;
        this.jobs = jobs;
        this.agents = agents;
        this.states = states;
        this.stores = stores;
        this.users = users;
        this.deliveries = deliveries;
        this.meaCodes = meaCodes;
        this.live = live;
    }

    // --- Przeglądarka ---

    /** Włączone komputery sklepu z agentem: czy mogą teraz wykonać makro, a jeśli nie, dlaczego. */
    @Transactional(readOnly = true)
    public List<AgentMacroApi.Computer> computers(UUID storeId) {
        Instant now = Instant.now();
        Map<UUID, String> running = new HashMap<>();
        jobs.findPending(storeId).stream().filter(job -> job.getAgentId() != null)
                .forEach(job -> running.putIfAbsent(job.getAgentId(), job.getTitle()));
        return agents.findByStore(storeId).stream()
                .filter(agent -> agent.getDeletedAt() == null && !agent.isPaused())
                .map(agent -> computer(agent, running.get(agent.getId()), now)).toList();
    }

    @Transactional
    public AgentMacroApi.Job itm8Collect(UUID storeId, AgentMacroApi.Itm8CollectRequest request, UUID userId) {
        BaseDeliveryResponse delivery = deliveries.get(storeId, request.deliveryId());
        List<String> suppliers = Itm8Macro.fileSuppliers(delivery);
        return create(storeId, AgentMacroKind.ITM8_COLLECT, "Zbierz brakujące ITM8 · bon " + delivery.number(),
                Itm8Macro.collect(delivery.number(), suppliers), delivery.number(), 0, request.agentId(), userId);
    }

    @Transactional
    public AgentMacroApi.Job itm8Apply(UUID storeId, AgentMacroApi.Itm8ApplyRequest request, UUID userId) {
        BaseDeliveryResponse delivery = deliveries.get(storeId, request.deliveryId());
        Itm8Macro.Plan plan = Itm8Macro.plan(delivery, Itm8Macro.parseCodes(String.join("\n", request.codes())));
        if (plan.items().isEmpty()) {
            throw ApiException.badRequest("Żaden z kodów nie pasuje do linii dokumentu z EAN-em");
        }
        return create(storeId, AgentMacroKind.ITM8_APPLY, "Uzupełnij ITM8 · bon " + delivery.number() + " ("
                + plan.items().size() + " poz.)", Itm8Macro.apply(plan.items()), delivery.number(),
                plan.items().size(), request.agentId(), userId);
    }

    /**
     * Wpisanie kodów MEA w Mercalys. Tylko kody z listy „Do wpisania” sklepu, w jej kolejności. Wpisane kody potwierdza
     * koniec makra ({@link MeaCodesMacroService}); kod bez pliku w Mercalys zostaje na liście. {@code userId} puste:
     * automat po wgraniu bonu albo gazetki albo po końcu innego makra.
     */
    @Transactional
    public AgentMacroApi.Job meaCodes(UUID storeId, AgentMacroApi.MeaCodesRequest request, UUID userId) {
        Set<String> chosen = new LinkedHashSet<>();
        request.codes().forEach(code -> chosen.add(code.strip()));
        List<String> codes = meaCodes.overview(storeId).pending().stream().map(MeaOverview.PendingCode::code)
                .filter(chosen::contains).toList();
        List<String> unknown = chosen.stream()
                .filter(code -> !codes.contains(code) || !MeaCodeMacro.isCode(code)).toList();
        if (!unknown.isEmpty()) {
            throw ApiException.badRequest("Tych kodów nie ma na liście do wpisania: " + String.join(", ", unknown)
                    + ". Odśwież stronę.");
        }
        return create(storeId, AgentMacroKind.MEA_CODES, "Wpisz kody MEA (" + codes.size() + ")",
                MeaCodeMacro.build(codes), null, codes.size(), request.agentId(), userId);
    }

    /**
     * Ceny promocji z plików .PRO zapisanych w folderze sklepu ({@link ProImportMacro}): ścieżki podaje strona, bo pliki
     * zapisuje przeglądarka. Początek przed dziś = dziś.
     */
    @Transactional
    public AgentMacroApi.Job proImport(UUID storeId, AgentMacroApi.ProImportRequest request, UUID userId) {
        List<ProImportMacro.File> files = request.files().stream()
                .map(file -> new ProImportMacro.File(file.code().strip(), file.name().strip(), file.dateFrom(),
                        file.dateTo(), file.path().strip()))
                .toList();
        String title = "Ceny promocji z plików (" + files.size() + ") · "
                + String.join(", ", files.stream().map(ProImportMacro.File::code).toList());
        return create(storeId, AgentMacroKind.PRO_IMPORT, title, ProImportMacro.build(files, LocalDate.now(StoreTime.ZONE)),
                null, files.size(), request.agentId(), userId);
    }

    /**
     * Promocje z Ustaw promocje (tryb makra) na komputerze sklepu: to samo makro co z kolektora ({@link PromoEntryMacro}),
     * a na końcu wydruk oczekujących etykiet i wysłanie cen na kasy. Po błędzie wznawia się w tej samej operacji.
     */
    @Transactional
    public AgentMacroApi.Job promoEntry(UUID storeId, AgentMacroApi.PromoEntryRequest request, UUID userId) {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        LocalDate start = request.start() != null && request.start().isAfter(today) ? request.start() : today;
        List<PromoEntryMacro.Item> items = request.items().stream()
                .map(item -> new PromoEntryMacro.Item(item.ean(), item.price(), item.dateTo(), item.vatCode()))
                .toList();
        long ended = items.stream().filter(item -> item.dateTo().isBefore(start)).count();
        if (ended > 0) {
            throw ApiException.badRequest("Koniec promocji przed jej początkiem: " + ended + " art.");
        }
        String code = request.code();
        String macro = PromoEntryMacro.build(code, PromoEntryMacro.name(start, PromoEntryMacro.end(items)), start,
                items, true);
        String title = "Ustaw promocje (" + items.size() + " art.) · operacja " + code;
        return create(storeId, AgentMacroKind.PROMO_ENTRY, title, macro, null, items.size(), request.agentId(), userId);
    }

    /** Kody PLU dla nowych kodów 24 z Wprowadzania danych ({@link PluCodesMacro}). */
    @Transactional
    public AgentMacroApi.Job pluCodes(UUID storeId, AgentMacroApi.PluCodesRequest request, UUID userId) {
        return pluCodes(storeId, request, false, userId);
    }

    /** {@code byPiece}: artykuły na sztuki, makro nie przestawia ich na kilogramy. */
    @Transactional
    public AgentMacroApi.Job pluCodes(UUID storeId, AgentMacroApi.PluCodesRequest request, boolean byPiece,
            UUID userId) {
        List<PluCodesMacro.Item> items = request.items().stream()
                .map(item -> new PluCodesMacro.Item(item.ean().strip(), item.deposit())).toList();
        String macro = PluCodesMacro.build(items, new PluCodesMacro.Settings(request.section(),
                request.labelFormat(), request.pluType(), request.shelfLifeDays(), byPiece));
        return create(storeId, AgentMacroKind.PLU_CODES, "Kody PLU (" + items.size() + ")", macro, null,
                items.size(), request.agentId(), userId);
    }

    /** Same kaucje z Wprowadzania danych ({@link DepositMacro}, jak kaucje przyjęcia dostawy, bez dostawy). */
    @Transactional
    public AgentMacroApi.Job deposits(UUID storeId, AgentMacroApi.DepositsRequest request, UUID userId) {
        List<DepositMacro.Item> items = request.items().stream()
                .map(item -> new DepositMacro.Item(item.ean().strip(), item.deposit())).toList();
        return create(storeId, AgentMacroKind.DEPOSIT, "Kaucje (" + items.size() + ")", DepositMacro.build(items),
                null, items.size(), request.agentId(), userId);
    }

    /** Aktualizacja danych z Mercalys ({@link AgentDataUpdateService}). */
    @Transactional
    public AgentMacroApi.Job dataUpdate(UUID storeId, String title, String macro, int reports, UUID agentId,
            UUID userId) {
        return create(storeId, AgentMacroKind.DATA_UPDATE, title, macro, null, reports, agentId, userId);
    }

    /**
     * Multikody po dopięciu kodów ({@link AgentDataUpdateService#productCodes}): na komputerze, który dopiął kody
     * ({@code afterJobId}), a zajęty albo chwilowo bez komputera = w kolejce. Komputer z Ustawień sklepu ma
     * pierwszeństwo, a wyłączony albo zablokowany nie jest wskazywany (wybiera serwer).
     */
    @Transactional
    public AgentMacroApi.Job productCodes(UUID storeId, String title, String macro, UUID afterJobId) {
        Instant now = Instant.now();
        UUID target = macroComputers.chosen(storeId, AgentMacroKind.DATA_UPDATE).isPresent() ? null
                : jobs.findByIdAndStoreId(afterJobId, storeId).map(AgentMacroJob::getAgentId)
                        .flatMap(agents::findById)
                        .filter(agent -> agent.getDeletedAt() == null && !agent.isPaused())
                        .filter(agent -> states.get(agent.getId()).map(state -> SlowComputer.state(agent, state))
                                .filter(state -> state.fresh(now) && state.playerRunning() && !state.locked())
                                .isPresent())
                        .map(StoreAgent::getId)
                        .orElse(null);
        return create(storeId, AgentMacroKind.DATA_UPDATE, title, macro, PRODUCT_CODES_REFERENCE, 1, target, null);
    }

    /** Pliki bonu z Obsługi BL bazy do zamówień w Mercalys i bony Excel do „Znajdź różnice”. */
    @Transactional
    public AgentMacroApi.Job baseReceive(UUID storeId, AgentMacroApi.BaseDeliveryRequest request, UUID userId) {
        BaseDeliveryResponse delivery = deliveries.get(storeId, request.deliveryId());
        if (delivery.completedAt() != null) {
            throw ApiException.conflict("Dostawa " + delivery.number() + " jest już zakończona");
        }
        return create(storeId, AgentMacroKind.BASE_RECEIVE, "Wprowadź dostawę z bazy · bon " + delivery.number(),
                receiving.receiveMacro(storeId, delivery), delivery.number(), 0, request.agentId(), userId);
    }

    /** Nr BL w nagłówkach zamówień bonu i zakończenie dostaw, po sprawdzeniu różnic przez zlecającego. */
    @Transactional
    public AgentMacroApi.Job baseClose(UUID storeId, AgentMacroApi.BaseDeliveryRequest request, UUID userId) {
        BaseDeliveryResponse delivery = deliveries.get(storeId, request.deliveryId());
        if (delivery.completedAt() != null) {
            throw ApiException.conflict("Dostawa " + delivery.number() + " jest już zakończona");
        }
        List<BaseReceiveMacro.Order> orders = receiving.ordersToClose(storeId, delivery.number());
        if (orders.isEmpty()) {
            throw ApiException.conflict("Bon " + delivery.number() + " nie ma zamówień do zakończenia");
        }
        return create(storeId, AgentMacroKind.BASE_CLOSE, "Zakończ dostawę z bazy · bon " + delivery.number(),
                BaseReceiveMacro.close(delivery.number(), orders, LocalDate.now(StoreTime.ZONE)),
                delivery.number(), orders.size(), request.agentId(), userId);
    }

    /** Pliki nowych artykułów zapisane przez agenta ({@link ProductFileMacroService}). */
    @Transactional
    public AgentMacroApi.Job productFiles(UUID storeId, List<ProductFileMacro.File> files, UUID userId) {
        String first = files.getFirst().path();
        return create(storeId, AgentMacroKind.PRODUCT_FILES, "Wczytaj nowe artykuły · " + (files.size() == 1
                ? "dostawca " + files.getFirst().supplierCode() + ", " + first.substring(first.lastIndexOf('\\') + 1)
                : "pliki: " + files.size()),
                ProductFileMacro.build(files), null, files.size(), null, userId);
    }

    /** Zmiany cen z folderu sklepu ({@link PriceControlMacroService}), na preferowanym komputerze. */
    @Transactional
    public AgentMacroApi.Job priceControl(UUID storeId, List<PriceControlMacro.File> files, UUID userId) {
        int prices = files.stream().mapToInt(PriceControlMacro.File::lineCount).sum();
        return create(storeId, AgentMacroKind.PRICE_CONTROL, "Zmiana cen (" + prices + ") · " + (files.size() == 1
                ? files.getFirst().title() : "dokumenty: " + files.size()),
                PriceControlMacro.build(files), null, files.size(), null, userId);
    }

    /** ITM8 z cadencier ({@link CadPriorityMacroService}); {@code userId} puste = samo, po aktualizacji danych. */
    @Transactional
    public AgentMacroApi.Job cadPriorities(UUID storeId, List<CadPriorityMacro.Item> items, UUID agentId,
            UUID userId) {
        return create(storeId, AgentMacroKind.CAD_PRIORITY, "ITM8 z cadencier (" + items.size() + ")",
                CadPriorityMacro.build(items), null, items.size(), agentId, userId);
    }

    /** PLU na kodzie priorytetowym ({@link PluPriorityMacroService}); {@code userId} puste = samo, po aktualizacji. */
    @Transactional
    public AgentMacroApi.Job pluPriorities(UUID storeId, String macro, int itemCount, UUID agentId, UUID userId) {
        return create(storeId, AgentMacroKind.PLU_PRIORITY, "PLU na kodzie priorytetowym (" + itemCount + ")", macro,
                null, itemCount, agentId, userId);
    }

    /**
     * Oczekujące etykiety i wysłanie cen na kasy ({@link PendingLabelsMacroService}), co godzinę na preferowanym
     * komputerze; {@code userId} = „Wywołaj teraz” (harmonogramu nie przesuwa).
     */
    @Transactional
    public AgentMacroApi.Job pendingLabels(UUID storeId, UUID agentId, UUID userId) {
        return create(storeId, AgentMacroKind.PENDING_LABELS, PendingLabelsMacro.TITLE, PendingLabelsMacro.build(),
                null, 0, agentId, userId);
    }

    /**
     * Raporty z programu kasowego Market ({@code MarketReportService}); {@code reference}: hourly albo days. Logowanie
     * dokłada dopiero {@link #start}, w bazie zostaje makro bez hasła.
     */
    @Transactional
    public AgentMacroApi.Job marketReports(UUID storeId, String title, String macro, String reference, int itemCount,
            UUID userId) {
        return create(storeId, AgentMacroKind.MARKET_REPORTS, title, macro, reference, itemCount, null, userId);
    }

    /** Sprzedaż za dziś z Mercalys ({@link TodaySalesMacroService}); {@code userId} puste = automat. */
    @Transactional
    public AgentMacroApi.Job salesToday(UUID storeId, String macro, UUID userId) {
        return create(storeId, AgentMacroKind.SALES_TODAY, "Sprzedaż za dziś z Mercalys", macro, null, 1, null, userId);
    }

    /** Karta PLU ze zdjęcia etykiety ({@code PluCardService}), zlecona z telefonu; {@code reference} = EAN. */
    @Transactional
    public AgentMacroApi.Job pluCard(UUID storeId, String title, String macro, String ean, UUID userId) {
        return create(storeId, AgentMacroKind.PLU_CARD, title, macro, ean, 1, null, userId);
    }

    /** Kody PLU kilku artykułów z asystenta ({@code PluCodeService}), z cenami na kasy na końcu. */
    @Transactional
    public AgentMacroApi.Job pluCards(UUID storeId, String title, String macro, int itemCount, UUID userId) {
        return create(storeId, AgentMacroKind.PLU_CARD, title, macro, null, itemCount, null, userId);
    }

    /** Naprawa kart artykułów z asystenta ({@code SaleFixService}). */
    @Transactional
    public AgentMacroApi.Job saleFix(UUID storeId, String title, String macro, int itemCount, UUID userId) {
        return create(storeId, AgentMacroKind.SALE_FIX, title, macro, null, itemCount, null, userId);
    }

    /** Usunięcie artykułów z asystenta ({@code ArticleDeletionService}). */
    @Transactional
    public AgentMacroApi.Job articleDelete(UUID storeId, String title, String macro, int itemCount, UUID userId) {
        return create(storeId, AgentMacroKind.ARTICLE_DELETE, title, macro, null, itemCount, null, userId);
    }

    /** Przeniesienie stanów z asystenta ({@code StockTransferService}); {@code reference}: id zlecenia. */
    @Transactional
    public AgentMacroApi.Job stockTransfer(UUID storeId, String title, String macro, String reference, int itemCount,
            UUID agentId, UUID userId) {
        return create(storeId, AgentMacroKind.STOCK_TRANSFER, title, macro, reference, itemCount, agentId, userId);
    }

    /**
     * „Przeniesienie” z Wprowadzania danych: artykuły tabeli jednym przesunięciem stanu, jak makro ze schowka, ilości ze
     * znakiem z tabeli, ten sam artykuł jako jedna pozycja z sumą. Musi być artykuł na minusie i na plusie, bo na komputerze sklepu nikt tego nie sprawdzi.
     */
    @Transactional
    public AgentMacroApi.Job stockTransfer(UUID storeId, AgentMacroApi.StockTransferRequest request, UUID userId) {
        List<StockTransferMacro.Item> items = SameArticles.merge(request.items().stream()
                .map(item -> new StockTransferMacro.Item(item.ean().strip(), item.quantity())).toList(),
                StockTransferMacro.Item::ean, (first, next) -> new StockTransferMacro.Item(first.ean(),
                        first.quantity().add(next.quantity())))
                .stream().filter(item -> item.quantity().signum() != 0).toList();
        items.stream().map(StockTransferMacro::problem).filter(Objects::nonNull).findFirst().ifPresent(problem -> {
            throw ApiException.badRequest(problem);
        });
        if (items.stream().noneMatch(item -> item.quantity().signum() < 0)
                || items.stream().noneMatch(item -> item.quantity().signum() > 0)) {
            throw ApiException.badRequest("Przeniesienie wymaga artykułu z ilością na minusie (z niego schodzi stan) "
                    + "i artykułu na plusie");
        }
        return stockTransfer(storeId, "Przeniesienie stanów (" + items.size() + " poz.)",
                StockTransferMacro.build(List.of(items), false), null, items.size(), request.agentId(), userId);
    }

    /**
     * Promocje z kolektora ({@code CollectorPromotionService}). Zlecone z kolektora nie mają osoby ({@code userId}
     * puste), ale czekają w kolejce jak zlecenia z przeglądarki i podlegają przełącznikowi makr z przeglądarki.
     */
    @Transactional
    public AgentMacroApi.Job promotions(UUID storeId, String title, String macro, int itemCount, UUID agentId,
            UUID userId) {
        return create(storeId, AgentMacroKind.PROMO_ENTRY, title, macro, null, itemCount, agentId, userId);
    }

    /**
     * Zamknięcie faktur ({@code InvoiceCloseMacroService}). Zamknięć nie da się cofnąć, więc zatwierdza je zlecający
     * na stronie, a odtwarzacz w makrze z agenta nie pyta.
     */
    @Transactional
    public AgentMacroApi.Job invoiceClose(UUID storeId, String macro, int itemCount, UUID agentId, UUID userId) {
        return create(storeId, AgentMacroKind.INVOICE_CLOSE, "Zamknij faktury (" + itemCount + ")", macro, null,
                itemCount, agentId, userId);
    }

    /**
     * Korekta bonu ({@code CorrectionMacroService}): z okna makra korekty (zatwierdzona na stronie) albo z automatu
     * korekt ({@code userId} pusty). Zakończenia nie da się cofnąć, a odtwarzacz w makrze z agenta o nie nie pyta.
     * {@code reference}: id faktury korygującej z KSeF (przy korekcie bonu bez faktury pusty).
     */
    @Transactional
    public AgentMacroApi.Job correction(UUID storeId, String title, String macro, String reference, int itemCount,
            UUID agentId, UUID userId) {
        return create(storeId, AgentMacroKind.CORRECTION, title, macro, reference, itemCount, agentId, userId);
    }

    /**
     * Kaucje artykułów dostawy ({@code DeliveryEntryService}) przed jej zamknięciem; zleca je serwer w imieniu osoby,
     * która zaczęła wprowadzanie. {@code reference}: id dostawy.
     */
    @Transactional
    public AgentMacroApi.Job deposits(UUID storeId, String title, String macro, String reference, int itemCount,
            UUID userId) {
        return create(storeId, AgentMacroKind.DEPOSIT, title, macro, reference, itemCount, null, userId);
    }

    /**
     * Kaucje i Przejście na kasy na kartach artykułów dostawy z bazy ({@code BaseCardsMacro}, etap „Wprowadź całą
     * dostawę”); {@code reference}: numer bonu. Czeka w kolejce jak pozostałe makra przebiegu.
     */
    @Transactional
    public AgentMacroApi.Job baseCards(UUID storeId, String number, String macro, int itemCount, UUID userId) {
        return create(storeId, AgentMacroKind.BASE_CARDS, "Kaucje i przejście na kasy · bon " + number, macro, number,
                itemCount, null, userId);
    }

    /**
     * Ceny zwykłe artykułów w promocji ({@code RegularPriceMacro}): Kontrola cen zakupów świeżych albo mięso z „Wprowadź całą
     * dostawę”; czeka w kolejce jak zlecenie z przeglądarki.
     */
    @Transactional
    public AgentMacroApi.Job regularPrices(UUID storeId, String title, String macro, int itemCount, UUID userId) {
        return create(storeId, AgentMacroKind.REGULAR_PRICE, title, macro, null, itemCount, null, userId);
    }

    /** Przecena z karty artykułu ({@code RegularPriceMacro.markdown}); {@code reference}: ITM8 artykułu. */
    @Transactional
    public AgentMacroApi.Job markdown(UUID storeId, String title, String macro, String itm8, UUID agentId,
            UUID userId) {
        return create(storeId, AgentMacroKind.MARKDOWN, title, macro, itm8, 1, agentId, userId);
    }

    /**
     * Protokół z zapisanego pliku PROTO ({@code ProtocolMacroService}): z przeglądarki po zapisie protokołu albo
     * z kolektora ({@code userId} pusty; czeka w kolejce jak promocje z kolektora). {@code reference}: nazwa pliku.
     */
    @Transactional
    public AgentMacroApi.Job protocol(UUID storeId, String title, String macro, String reference, int itemCount,
            UUID agentId, UUID userId) {
        return create(storeId, AgentMacroKind.PROTOCOL, title, macro, reference, itemCount, agentId, userId);
    }

    /**
     * Plik inwentaryzacji do trwającej inwentury ({@code InventoryLoadService}): ze strony albo z kolektora
     * ({@code userId} pusty). {@code reference}: nazwa pliku.
     */
    @Transactional
    public AgentMacroApi.Job inventory(UUID storeId, String title, String macro, String reference, UUID agentId,
            UUID userId) {
        return create(storeId, AgentMacroKind.INVENTORY_LOAD, title, macro, reference, 1, agentId, userId);
    }

    /**
     * Dopięcie kodów EAN ({@code ProductCodeLinkMacro}); czeka w kolejce jak zlecenie z przeglądarki, także zlecone
     * przez serwer po założeniu artykułu w imieniu osoby, która zatwierdziła kod.
     */
    @Transactional
    public AgentMacroApi.Job codeLinks(UUID storeId, String title, String macro, int itemCount, UUID userId) {
        return create(storeId, AgentMacroKind.CODE_LINK, title, macro, null, itemCount, null, userId);
    }

    /**
     * Czy któryś komputer sklepu może teraz dostać makro serwera: także bez makra, które właśnie odlicza albo trwa
     * (samotne makro sklepu odrzuci dopiero zlecenie).
     */
    @Transactional(readOnly = true)
    public boolean canRun(UUID storeId, AgentMacroKind kind) {
        Instant now = Instant.now();
        if (!hours.allows(kind, now) || !jobs.findOriginPending(storeId).isEmpty()) {
            return false;
        }
        UUID chosen = macroComputers.chosen(storeId, kind).orElse(null);
        Set<UUID> taken = jobs.findBusyAgentIds(storeId);
        return eligible(storeId, chosen == null).stream()
                .filter(agent -> chosen == null || chosen.equals(agent.getId()))
                .filter(agent -> !taken.contains(agent.getId()) && !agentTooOld(agent, kind))
                .anyMatch(agent -> unavailable(SlowComputer.state(agent, states.get(agent.getId()).orElse(null)), now,
                        kind) == null);
    }

    /**
     * Czy w sklepie pracuje jakiś komputer, który wykonuje makra (może być zajęty innym makrem): włączony, odblokowany
     * i z działającym odtwarzaczem, w godzinach makr ({@link AgentHours}).
     */
    @Transactional(readOnly = true)
    public boolean anyComputerOn(UUID storeId) {
        Instant now = Instant.now();
        return hours.allows(AgentMacroKind.BASE_RECEIVE, now)
                && eligible(storeId, false).stream().anyMatch(agent -> states.get(agent.getId())
                .map(state -> SlowComputer.state(agent, state))
                .filter(state -> state.fresh(now) && state.playerRunning() && !state.locked()).isPresent());
    }

    /**
     * Zmiany cen, oczekujące etykiety i automatyczne ITM8 z cadencier: preferowany komputer i chwila bez ruchu przed
     * startem.
     */
    private static boolean preferredOnly(AgentMacroJob job) {
        return job.getKind() == AgentMacroKind.PRICE_CONTROL || job.getKind() == AgentMacroKind.PENDING_LABELS
                || (job.getKind() == AgentMacroKind.CAD_PRIORITY || job.getKind() == AgentMacroKind.PLU_PRIORITY
                        || job.getKind() == AgentMacroKind.MARKET_REPORTS
                        || job.getKind() == AgentMacroKind.SALES_TODAY)
                        && job.getCreatedBy() == null;
    }

    /** Włączone komputery, na które może iść makro: tylko preferowane, o ile sklep jakieś ma, albo wszystkie. */
    private List<StoreAgent> eligible(UUID storeId, boolean preferredOnly) {
        List<StoreAgent> active = agents.findByStore(storeId).stream()
                .filter(agent -> agent.getDeletedAt() == null && !agent.isPaused()).toList();
        List<StoreAgent> preferred = !preferredOnly ? List.of()
                : active.stream().filter(StoreAgent::isPreferred).toList();
        return preferred.isEmpty() ? active : preferred;
    }

    /** Czy którykolwiek komputer sklepu zgłosił odtwarzacz w wersji co najmniej {@code 0.<minor>}. */
    @Transactional(readOnly = true)
    public boolean anyPlayer(UUID storeId, int minor) {
        // Stan z pamięci albo wersja zapisana w bazie: po restarcie serwera wyłączony komputer dalej ma odtwarzacz,
        // a zlecenia czekają na niego w kolejce.
        return agents.findByStore(storeId).stream().filter(agent -> agent.getDeletedAt() == null)
                .anyMatch(agent -> states.get(agent.getId()).filter(state -> state.playerAtLeast(minor)).isPresent()
                        || AgentMachineStates.versionAtLeast(agent.getPlayerVersion(), 0, minor));
    }

    /** Trwające i ostatnie makra sklepu, żeby strona po odświeżeniu dalej pokazywała, co robi komputer. */
    @Transactional
    public AgentMacroApi.Activity activity(UUID storeId) {
        Instant now = Instant.now();
        sweep(storeId, now);
        jobs.flush();
        Map<UUID, String> labels = new HashMap<>();
        agents.findByStore(storeId).forEach(agent -> labels.put(agent.getId(), label(agent)));
        List<UUID> queue = jobs.findQueuedIds(storeId);
        List<AgentMacroJobRepository.Recent> found = new ArrayList<>(jobs.findPending(storeId));
        found.addAll(jobs.findRecent(storeId, now.minus(RECENT), Limit.of(RECENT_LIMIT)));
        found.sort(Comparator.comparing(AgentMacroJobRepository.Recent::getCreatedAt).reversed());
        List<AgentMacroApi.Job> recent = found.stream()
                .map(job -> new AgentMacroApi.Job(job.getId(), job.getKind().name(), job.getTitle(),
                        job.getStatus().name(), job.getAgentId() == null ? null : labels.get(job.getAgentId()),
                        job.getRequestedBy() == null ? SERVER_REQUEST : job.getRequestedBy(), job.getCreatedAt(),
                        job.getOfferedAt(), job.getStartedAt(), job.getFinishedAt(), COUNTDOWN_SECONDS,
                        job.getDeclinedAgentIds().stream().map(id -> labels.getOrDefault(id, "komputer")).toList(),
                        job.getResultMessage(), job.getResultCodes(), job.getItemCount(), job.getReference(),
                        queue.contains(job.getId()) ? queue.indexOf(job.getId()) + 1 : null, job.getWaitReason(),
                        job.getStepsTotal(), job.getStepsDone(), resumable(job.getKind(), job.getStatus(),
                                job.getRequestedBy() != null, job.getStepsTotal(), job.getStepsDone(),
                                job.getResumedAt())))
                .toList();
        return new AgentMacroApi.Activity(recent, agents.findRunningUpdate(storeId)
                .map(update -> new AgentMacroApi.Update(update.getMachineName() == null ? update.getName()
                        : update.getName() + " (" + update.getMachineName() + ")", update.getStartedAt()))
                .orElse(null), null, supplierOrigin(storeId));
    }

    /** Wstrzymane makra sklepu; samo trwające makro nowych artykułów to jeszcze nie problem. */
    private AgentMacroApi.SupplierOrigin supplierOrigin(UUID storeId) {
        List<AgentMacroJob> pending = jobs.findOriginPending(storeId).stream()
                .filter(job -> job.getStatus().ended()).toList();
        return pending.isEmpty() ? null : new AgentMacroApi.SupplierOrigin(suppliers(pending),
                pending.getFirst().getOriginChangedAt(), originJob(storeId) != null);
    }

    private static List<String> suppliers(List<AgentMacroJob> pending) {
        return pending.stream().flatMap(job -> SupplierOriginMacro.changed(job.getMacro()).stream()).distinct()
                .toList();
    }

    /** Makro przywracające, które czeka, odlicza albo działa. */
    private AgentMacroJob originJob(UUID storeId) {
        return java.util.stream.Stream.concat(jobs.findQueuedForUpdate(storeId).stream(),
                jobs.findActiveForUpdate(storeId).stream())
                .filter(job -> job.getKind() == AgentMacroKind.SUPPLIER_ORIGIN).findFirst().orElse(null);
    }

    /** Osoba ponawia powrót dostawców bazy na Pochodz. 1, gdy makro przywracające się nie udało. */
    @Transactional
    public AgentMacroApi.Job restoreSuppliers(UUID storeId, UUID userId) {
        Instant now = Instant.now();
        sweep(storeId, now);
        requireStoppedOrigin(storeId);
        if (originJob(storeId) != null) {
            throw ApiException.conflict("Makro przywracające dostawców już czeka albo działa");
        }
        AgentMacroJob job = queueRestore(storeId, userId);
        dispatch(storeId, now);
        return response(job);
    }

    /** Osoba sprawdziła w Mercalys, że dostawcy bazy mają Pochodz. 1: makra sklepu ruszają. */
    @Transactional
    public void suppliersRestoredByHand(UUID storeId, UUID userId) {
        Instant now = Instant.now();
        sweep(storeId, now);
        requireStoppedOrigin(storeId);
        AgentMacroJob restoring = originJob(storeId);
        if (restoring != null && restoring.getStatus() == AgentMacroStatus.RUNNING) {
            throw ApiException.conflict("Makro przywracające dostawców właśnie działa. Poczekaj na jego koniec");
        }
        AppUser user = users.getReferenceById(userId);
        if (restoring != null) {
            restoring.cancel(user, now);
            announce(restoring);
        }
        releaseOrigin(storeId, user, now);
        jobs.flush();
        dispatch(storeId, now);
        live.publish(storeId, "agent-macro", Map.of("kind", AgentMacroKind.SUPPLIER_ORIGIN.name(), "status",
                "RESTORED"));
        // Makra serwera, które czekały u siebie, ruszają jak po zwolnieniu komputera.
        events.publishEvent(new ComputerFree(storeId));
    }

    private void requireStoppedOrigin(UUID storeId) {
        List<AgentMacroJob> pending = jobs.findOriginPending(storeId);
        if (pending.isEmpty()) {
            throw ApiException.conflict("Dostawcy z bazy mają już Pochodz. 1");
        }
        if (pending.stream().anyMatch(job -> !job.getStatus().ended())) {
            throw ApiException.conflict("Makro nowych artykułów jeszcze działa i samo zmieni dostawców z powrotem");
        }
    }

    private void releaseOrigin(UUID storeId, AppUser by, Instant now) {
        List<AgentMacroJob> pending = jobs.findOriginPending(storeId);
        if (!pending.isEmpty()) {
            pending.forEach(job -> job.originRestored(by, now));
            events.publishEvent(new SuppliersRestored(storeId, pending.stream().map(AgentMacroJob::getId).toList()));
        }
    }

    /**
     * Koniec makra, które zmieniało pochodzenie dostawców bazy: udane samo sprawdziło powrót na 1, po nieudanym od razu
     * rusza makro przywracające (raz; kolejne próby zleca osoba).
     */
    private void settleOrigin(AgentMacroJob job, Instant now) {
        UUID storeId = job.getStore().getId();
        if (job.getKind() != AgentMacroKind.SUPPLIER_ORIGIN && job.getOriginChangedAt() == null) {
            return;
        }
        if (job.getStatus() == AgentMacroStatus.DONE) {
            releaseOrigin(storeId, null, now);
        } else if (job.getKind() != AgentMacroKind.SUPPLIER_ORIGIN && originJob(storeId) == null) {
            queueRestore(storeId, null);
        }
    }

    private AgentMacroJob queueRestore(UUID storeId, UUID userId) {
        List<String> suppliers = suppliers(jobs.findOriginPending(storeId));
        AgentMacroJob job = new AgentMacroJob(stores.getReferenceById(storeId), AgentMacroKind.SUPPLIER_ORIGIN,
                "Przywróć Pochodz. 1 dostawców z bazy (" + String.join(", ", suppliers) + ")",
                SupplierOriginMacro.restore(suppliers), null, suppliers.size(),
                macroComputers.chosen(storeId, AgentMacroKind.SUPPLIER_ORIGIN).orElse(null),
                userId == null ? null : users.getReferenceById(userId));
        job.queue(null, null);
        jobs.saveAndFlush(job);
        announce(job);
        return job;
    }

    @Transactional
    public AgentMacroApi.Job get(UUID storeId, UUID id) {
        sweep(storeId, Instant.now());
        return response(job(storeId, id));
    }

    /**
     * Stan makra do samego odczytu, bez porządkowania kolejki ({@link #get} blokuje wiersze i zapisuje, więc w
     * transakcji tylko do odczytu, np. przy otwarciu rozmowy z asystentem, kończy się błędem bazy).
     */
    @Transactional(readOnly = true)
    public AgentMacroApi.Job peek(UUID storeId, UUID id) {
        return response(job(storeId, id));
    }

    /** Zlecający (albo inna osoba z prawem zlecania) anuluje makro przed startem na komputerze. */
    @Transactional
    public AgentMacroApi.Job cancel(UUID storeId, UUID id, UUID userId) {
        sweep(storeId, Instant.now());
        AgentMacroJob job = job(storeId, id);
        if (job.getStatus() == AgentMacroStatus.RUNNING) {
            throw ApiException.conflict("Makro już działa na komputerze. Zatrzymać je można tylko tam (Esc).");
        }
        if (job.getStatus() == AgentMacroStatus.OFFERED || job.getStatus() == AgentMacroStatus.QUEUED) {
            job.cancel(users.getReferenceById(userId), Instant.now());
            announce(job);
            jobs.flush();
            dispatch(storeId, Instant.now());
        }
        return response(job);
    }

    /**
     * „Przenieś na komputer”: makro, które czeka w kolejce albo odlicza, idzie na wybrany komputer ({@code agentId}
     * pusty: wybiera serwer). Zlecenie z przeglądarki wraca do kolejki na swoje miejsce i czeka na ten komputer;
     * makro serwera przechodzi tylko na komputer, który może je teraz wykonać.
     */
    @Transactional
    public AgentMacroApi.Job move(UUID storeId, UUID id, UUID agentId) {
        Instant now = Instant.now();
        sweep(storeId, now);
        AgentMacroJob job = job(storeId, id);
        if (job.getStatus() != AgentMacroStatus.OFFERED && job.getStatus() != AgentMacroStatus.QUEUED) {
            throw ApiException.conflict("To makro nie czeka już na start");
        }
        StoreAgent target = agentId == null ? null : agents.findById(agentId)
                .filter(agent -> agent.getDeletedAt() == null && agent.getStore().getId().equals(storeId))
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono komputera sklepu"));
        if (target != null && target.isPaused()) {
            throw ApiException.conflict(label(target) + ": " + PAUSED + ".");
        }
        if (!queueable(job) && target != null) {
            String reason = unavailableFor(job, states.forOffer(target.getId()).orElse(null), now);
            if (reason != null) {
                throw ApiException.conflict(label(target) + ": " + reason + ".");
            }
        }
        job.retarget(agentId);
        if (queueable(job) || !jobs.findOriginPending(storeId).isEmpty()) {
            job.queue(null, null);
            jobs.flush();
            dispatch(storeId, now);
        } else {
            offerNext(job, now, false);
        }
        jobs.flush();
        announce(job);
        return response(job);
    }

    /** „Przywróć” po anulowaniu: zlecenie wraca do kolejki na swoje miejsce (tylko takie, które nie ruszyło). */
    @Transactional
    public AgentMacroApi.Job restore(UUID storeId, UUID id) {
        lockQueue(storeId);
        AgentMacroJob job = job(storeId, id);
        if (job.getStatus() != AgentMacroStatus.CANCELLED || job.getStartedAt() != null || !queueable(job)) {
            throw ApiException.conflict("To makro nie czeka już na start");
        }
        if (job.getKind() == AgentMacroKind.INVENTORY_LOAD
                && jobs.findByStoreIdAndKindAndReferenceIn(storeId, job.getKind(), List.of(job.getReference())).stream()
                        .anyMatch(other -> other.getCreatedAt().isAfter(job.getCreatedAt()))) {
            // Plik zlecono po anulowaniu jeszcze raz: przywrócone makro wczytałoby go podwójnie.
            throw ApiException.conflict("Tę inwentaryzację zlecono już jeszcze raz");
        }
        job.restore();
        jobs.flush();
        dispatch(storeId, Instant.now());
        announce(job);
        return response(job);
    }

    private AgentMacroApi.Job create(UUID storeId, AgentMacroKind kind, String title, String macro,
            String reference, int itemCount, UUID targetAgentId, UUID userId) {
        Instant now = Instant.now();
        sweep(storeId, now);
        if (targetAgentId == null) {
            // Komputer wybrany w Ustawieniach sklepu dla tego rodzaju makra (bez wyboru: wybiera serwer).
            targetAgentId = macroComputers.chosen(storeId, kind).orElse(null);
        }
        // Makra po zapisie pliku i po aktualizacji danych mają własne przełączniki.
        boolean automatic = kind == AgentMacroKind.PRODUCT_FILES || kind == AgentMacroKind.PRICE_CONTROL
                || userId == null && !FROM_COLLECTOR_KINDS.contains(kind);
        if (!automatic && !features.isOn(storeId, AgentFeature.REMOTE_MACROS)) {
            throw ApiException.conflict("Makra zlecane z przeglądarki są w tym sklepie wyłączone "
                    + "(Ustawienia sklepu → Agent sklepu).");
        }
        if (targetAgentId != null) {
            StoreAgent target = agents.findById(targetAgentId)
                    .filter(agent -> agent.getDeletedAt() == null && agent.getStore().getId().equals(storeId))
                    .orElseThrow(() -> ApiException.notFound("Nie znaleziono komputera sklepu"));
            if (target.isPaused()) {
                throw ApiException.conflict(label(target) + ": " + PAUSED + ".");
            }
        }
        // Blokada kolejki przed sprawdzeniem trwających: równoległe przydziały idą po kolei.
        List<AgentMacroJob> queued = jobs.findQueuedForUpdate(storeId);
        List<AgentMacroJob> active = jobs.findActiveForUpdate(storeId);
        AgentMacroJob job = new AgentMacroJob(stores.getReferenceById(storeId), kind, title, macro, reference,
                itemCount, targetAgentId, userId == null ? null : users.getReferenceById(userId));
        if (!queueable(job)) {
            if (!jobs.findOriginPending(storeId).isEmpty()) {
                throw ApiException.conflict("Makro czeka: " + WAITS_FOR_ORIGIN + ".");
            }
            // Makra serwera czekają u siebie i ustępują zleceniom z przeglądarki.
            if (blockedBy(job, active) != null) {
                throw ApiException.conflict(EXCLUSIVE_KINDS.contains(kind)
                        ? "W sklepie trwa makro na innym komputerze, a to makro idzie samo."
                        : "W sklepie trwa makro, które idzie samo.");
            }
            // Zlecenia, które wieczorem czekają do rana, nie wstrzymują raportów sprzedaży.
            if (queued.stream().anyMatch(other -> hours.allows(other.getKind(), now))) {
                throw ApiException.conflict("W sklepie czekają makra zlecone z przeglądarki.");
            }
            offerNext(job, now, false);
            jobs.saveAndFlush(job);
            announce(job);
            return response(job);
        }
        job.queue(null, null);
        jobs.saveAndFlush(job);
        dispatch(storeId, now);
        if (job.getStatus() == AgentMacroStatus.QUEUED) {
            if (job.getWaitReason() == null) {
                job.waiting(WAITS_FOR_EARLIER);
            }
            announce(job);
        }
        return response(job);
    }

    /**
     * Zlecenie osoby z przeglądarki czeka w kolejce. Makro serwera (pliki nowych artykułów, zmiany cen, ITM8 po
     * aktualizacji danych) czeka u siebie, więc bez komputera kończy się „Żaden komputer nie jest wolny”.
     */
    private static boolean queueable(AgentMacroJob job) {
        return (job.getCreatedBy() != null || FROM_COLLECTOR_KINDS.contains(job.getKind())
                || BASE_RUN_KINDS.contains(job.getKind()) || job.getKind() == AgentMacroKind.SUPPLIER_ORIGIN
                || PRODUCT_CODES_REFERENCE.equals(job.getReference()))
                && !SERVER_KINDS.contains(job.getKind());
    }

    /**
     * Zlecenia z kolejki dostają wolne komputery, po kolei według chwili zlecenia, każde na innym komputerze. Zlecenie
     * czekające na konkretny (zajęty albo wyłączony) komputer albo po „Anuluj” nie blokuje kolejnych. Makro, które idzie
     * samo ({@link #EXCLUSIVE_KINDS}), czeka na koniec trwających, a późniejsze zlecenia czekają za nim.
     */
    private void dispatch(UUID storeId, Instant now) {
        lockQueue(storeId);
        List<AgentMacroJob> queued = new ArrayList<>(jobs.findQueuedForUpdate(storeId));
        if (queued.isEmpty()) {
            return;
        }
        // Powrót dostawców bazy na Pochodz. 1 idzie przed wszystkim: reszta kolejki na niego czeka.
        queued.sort(Comparator.comparing(job -> job.getKind() != AgentMacroKind.SUPPLIER_ORIGIN));
        boolean originPending = !jobs.findOriginPending(storeId).isEmpty();
        List<AgentMacroJob> active = new ArrayList<>(jobs.findActiveForUpdate(storeId));
        boolean behindExclusive = false;
        Set<String> earlier = new HashSet<>();
        active.forEach(job -> earlier.addAll(articleCodes(job)));
        for (AgentMacroJob job : queued) {
            // Także zlecenie, które samo czeka, trzyma kolejność swoich artykułów.
            Set<String> own = articleCodes(job);
            boolean sameArticle = own.stream().anyMatch(earlier::contains);
            earlier.addAll(own);
            if (job.getRetryAt() != null && job.getRetryAt().isAfter(now)) {
                continue;
            }
            String before = job.getWaitReason();
            if (!hours.allows(job.getKind(), now)) {
                job.waiting(hours.reason(job.getKind()));
                if (!Objects.equals(before, job.getWaitReason())) {
                    announce(job);
                }
                continue;
            }
            String blocked = originPending && job.getKind() != AgentMacroKind.SUPPLIER_ORIGIN ? WAITS_FOR_ORIGIN
                    : behindExclusive ? WAITS_FOR_EARLIER : sameArticle ? WAITS_FOR_ARTICLE
                    : waitsForOwn(job, active) ? WAITS_FOR_OWN : blockedBy(job, active);
            if (blocked != null) {
                job.waiting(blocked);
                behindExclusive |= EXCLUSIVE_KINDS.contains(job.getKind());
            } else {
                offerNext(job, now, false);
            }
            if (job.getStatus() == AgentMacroStatus.OFFERED) {
                active.add(job);
                jobs.flush();
                announce(job);
            } else if (!Objects.equals(before, job.getWaitReason())) {
                announce(job);
            }
        }
        jobs.flush();
    }

    /**
     * Komputer wyłączony na jakiś czas: makra, które na niego czekają albo odliczają, przejmują inne komputery (trwające
     * kończy się na nim). Włączony z powrotem od razu bierze czekające.
     */
    @EventListener
    @Transactional
    public void onPauseChanged(StoreAgentService.AgentPauseChanged event) {
        Instant now = Instant.now();
        lockQueue(event.storeId());
        if (event.paused()) {
            jobs.findQueuedForUpdate(event.storeId()).stream()
                    .filter(job -> event.agentId().equals(job.getTargetAgentId()))
                    .forEach(job -> job.retarget(null));
            List<AgentMacroJob> offered = jobs.findActiveForUpdate(event.storeId()).stream()
                    .filter(job -> job.getStatus() == AgentMacroStatus.OFFERED
                            && event.agentId().equals(job.getAgentId())).toList();
            for (AgentMacroJob job : offered) {
                if (event.agentId().equals(job.getTargetAgentId())) {
                    job.retarget(null);
                }
                offerNext(job, now, false);
                announce(job);
            }
            jobs.flush();
        }
        dispatch(event.storeId(), now);
        if (!event.paused()) {
            events.publishEvent(new ComputerFree(event.storeId()));
        }
    }

    /** Kody artykułów makra z {@link #ARTICLE_KINDS}, bez zer wiodących; inne rodzaje nie mają żadnych. */
    private static Set<String> articleCodes(AgentMacroJob job) {
        if (!ARTICLE_KINDS.contains(job.getKind()) || job.getMacro() == null) {
            return Set.of();
        }
        return ARTICLE_CODE.matcher(job.getMacro()).results()
                .map(match -> (match.group(1) == null ? match.group(2) : match.group(1)).replaceFirst("^0+", ""))
                .collect(Collectors.toSet());
    }

    /** Zadanie z asystenta bez wybranego komputera: o tym, gdzie idzie, decyduje kolejka osoby. */
    private static boolean ownQueue(AgentMacroJob job) {
        return job.getCreatedBy() != null && job.getTargetAgentId() == null && TASK_KINDS.contains(job.getKind());
    }

    /** Czy odlicza albo trwa wcześniejsze zadanie tej samej osoby: następne czeka na jego komputer. */
    private static boolean waitsForOwn(AgentMacroJob job, List<AgentMacroJob> active) {
        return ownQueue(job) && active.stream().anyMatch(other -> !other.getId().equals(job.getId())
                && TASK_KINDS.contains(other.getKind()) && other.getCreatedBy() != null
                && other.getCreatedBy().getId().equals(job.getCreatedBy().getId()));
    }

    /** Komputer, który przed chwilą skończył zadanie tej samej osoby, albo {@code null}. */
    private UUID lastComputer(AgentMacroJob job, Instant now) {
        return !ownQueue(job) ? null : jobs.findFinishedAgentIds(job.getStore().getId(), job.getCreatedBy().getId(),
                TASK_KINDS, now.minus(SAME_COMPUTER), Limit.of(1)).stream().findFirst().orElse(null);
    }

    /** Powód, dla którego zlecenie musi poczekać na trwające makra sklepu, albo {@code null}. */
    private static String blockedBy(AgentMacroJob job, List<AgentMacroJob> active) {
        List<AgentMacroJob> others = active.stream().filter(other -> !other.getId().equals(job.getId())).toList();
        if (others.isEmpty()) {
            return null;
        }
        if (EXCLUSIVE_KINDS.contains(job.getKind())) {
            return WAITS_FOR_EXCLUSIVE;
        }
        // Dwa wydruki oczekujących etykiet naraz blokowałyby się w Mercalys.
        if (job.getKind() == AgentMacroKind.PENDING_LABELS
                && others.stream().anyMatch(other -> other.getKind() == AgentMacroKind.PENDING_LABELS)) {
            return WAITS_FOR_EARLIER;
        }
        // Dwa pliki naraz w jednej inwenturze: na różnych komputerach Mercalys mógłby zgubić ilości z jednego z nich.
        if (job.getKind() == AgentMacroKind.INVENTORY_LOAD
                && others.stream().anyMatch(other -> other.getKind() == AgentMacroKind.INVENTORY_LOAD)) {
            return WAITS_FOR_INVENTORY;
        }
        return others.stream().anyMatch(other -> EXCLUSIVE_KINDS.contains(other.getKind())) ? WAITS_FOR_EARLIER
                : null;
    }

    // --- Agent ---

    /** Zgłoszenie stanu co kilka sekund (agent sprzed 1.9.0). */
    @Transactional
    public AgentMacroApi.PollResponse poll(StoreAgentService.AgentContext agent, AgentMacroApi.Poll request) {
        return report(agent, request, AgentMachineStates.FRESH);
    }

    /**
     * Zgłoszenie stanu komputera i odpowiedź: makro zaproponowane temu komputerowi albo nic. Przy okazji porządkuje
     * trwające makro sklepu (brak odpowiedzi komputera, zgubiony komputer w trakcie makra).
     */
    @Transactional
    public AgentMacroApi.PollResponse report(StoreAgentService.AgentContext agent, AgentMacroApi.Poll request,
            Duration validFor) {
        Instant now = Instant.now();
        String version = request.playerVersion();
        // Zapis w bazie przy zmianie (i pierwszym zgłoszeniu po restarcie); wyłączony odtwarzacz wersji nie kasuje.
        if (version != null && !version.isBlank() && !version.equals(states.get(agent.agentId())
                .map(AgentMachineStates.State::playerVersion).orElse(null))) {
            String stripped = version.strip();
            agents.updatePlayerVersion(agent.agentId(), stripped.length() > 20 ? stripped.substring(0, 20) : stripped);
        }
        AgentMachineStates.State before = states.report(agent.agentId(),
                request.idleSeconds() == null ? 0 : request.idleSeconds(),
                Boolean.TRUE.equals(request.locked()), Boolean.TRUE.equals(request.playerRunning()),
                Boolean.TRUE.equals(request.busy()), request.playerVersion(), now, validFor);
        sweep(agent.storeId(), now);
        if (unavailable(before, now, null) != null
                && unavailable(states.get(agent.agentId()).orElse(null), now, null) == null) {
            events.publishEvent(new ComputerFree(agent.storeId()));
        }
        return offered(agent);
    }

    /** Makro zaproponowane temu komputerowi albo nic. */
    @Transactional
    public AgentMacroApi.PollResponse offered(StoreAgentService.AgentContext agent) {
        AgentMacroJob offered = jobs.findActiveForUpdate(agent.storeId()).stream()
                .filter(job -> job.getStatus() == AgentMacroStatus.OFFERED && agent.agentId().equals(job.getAgentId()))
                .findFirst().orElse(null);
        if (offered == null) {
            return new AgentMacroApi.PollResponse(null);
        }
        return new AgentMacroApi.PollResponse(new AgentMacroApi.Offer(offered.getId(), offered.getTitle(),
                requestedBy(offered), COUNTDOWN_SECONDS, preferredOnly(offered),
                agents.findById(agent.agentId()).map(SlowComputer::ignoresLock).orElse(false)));
    }

    /** Pracownik przy komputerze anulował odliczanie: zlecenie idzie do kolejnego komputera. */
    @Transactional
    public void decline(StoreAgentService.AgentContext agent, UUID id) {
        Instant now = Instant.now();
        AgentMacroJob job = offeredTo(agent, id);
        if (job == null) {
            return;
        }
        job.decline(agent.agentId());
        offerNext(job, now, true);
        announce(job);
        if (job.getStatus() != AgentMacroStatus.OFFERED) {
            jobs.flush();
            dispatch(agent.storeId(), now);
        }
    }

    /** Koniec odliczania: makro startuje na tym komputerze (409, gdy zlecenie już do niego nie należy). */
    @Transactional
    public AgentMacroApi.Start start(StoreAgentService.AgentContext agent, UUID id) {
        AgentMacroJob job = offeredTo(agent, id);
        if (job == null) {
            throw ApiException.conflict("Makro zostało anulowane albo przekazane innemu komputerowi");
        }
        job.start(Instant.now());
        if (job.getKind() == AgentMacroKind.PRODUCT_FILES && !SupplierOriginMacro.changed(job.getMacro()).isEmpty()) {
            job.originChanged(Instant.now());
        }
        announce(job);
        return new AgentMacroApi.Start(macroFor(job), ReportSaveMacro.OPEN_LINE, job.getKind().name(),
                job.getKind() == AgentMacroKind.ITM8_COLLECT, (int) runTimeout(job).toMinutes(),
                uploads(job), job.getKind() == AgentMacroKind.PRODUCT_FILES
                        ? ProductFileMacro.files(job.getMacro()) : List.of());
    }

    /**
     * Treść dla komputera: każde makro najpierw wychodzi z historii przenośnego, tylko inwentaryzacja używa otwartej.
     * Raporty z Marketu nie otwierają Mercalys, więc zostają bez zmian.
     */
    private String macroFor(AgentMacroJob job) {
        String macro = contentFor(job);
        return SlowComputer.waitLonger(job.getKind() == AgentMacroKind.INVENTORY_LOAD ? macro
                : PortableHistory.leaveFirst(macro), onSlowComputer(job));
    }

    /** Makro z oczekującymi etykietami dostaje aktualną nomenklaturę sklepu. */
    private String contentFor(AgentMacroJob job) {
        if (job.getKind() == AgentMacroKind.MARKET_REPORTS) {
            return marketAccounts.signIn(job.getStore().getId(), job.getMacro());
        }
        if (!PendingLabelsMacro.hasLabels(job.getMacro())) {
            return job.getMacro();
        }
        return PendingLabelsMacro.withNomenclature(job.getMacro(), nomenclatures
                .findByStoreIdAndLevelOrderByCode(job.getStore().getId(), NomenclatureLevel.SUBFAMILY).stream()
                .map(Nomenclature::getCode).toList());
    }

    private static List<AgentMacroApi.Upload> uploads(AgentMacroJob job) {
        if (job.getKind() == AgentMacroKind.MARKET_REPORTS) {
            return MarketMacro.files(job.getMacro());
        }
        return job.getKind() != AgentMacroKind.BASE_RECEIVE ? List.of()
                : BaseReceiveMacro.noteFiles(job.getMacro()).stream()
                        .map(file -> new AgentMacroApi.Upload(file.supplierCode(), file.path())).toList();
    }

    /** Plik zapisany przez makro (bon dostawy z bazy), tylko z listy z jego startu. */
    @Transactional
    public void file(StoreAgentService.AgentContext agent, UUID id, String key, MultipartFile file) {
        AgentMacroJob job = running(agent, id);
        if (uploads(job).stream().noneMatch(upload -> upload.key().equals(key))) {
            throw ApiException.badRequest("Makro nie zapisuje takiego pliku");
        }
        if (job.getKind() == AgentMacroKind.MARKET_REPORTS) {
            marketImports.save(agent.storeId(), key, file);
            return;
        }
        receiving.saveNote(agent.storeId(), job.getReference(), key, file);
    }

    private AgentMacroJob running(StoreAgentService.AgentContext agent, UUID id) {
        return jobs.findByIdAndStoreId(id, agent.storeId())
                .filter(found -> found.getStatus() == AgentMacroStatus.RUNNING
                        && agent.agentId().equals(found.getAgentId()))
                .orElseThrow(() -> ApiException.conflict("To makro nie działa na tym komputerze"));
    }

    /** Numery zamówień i zakończone dostawy z wyniku makra (także nieudanego: to, co zdążyło zrobić). */
    private List<String> baseResult(AgentMacroJob job, List<String> codes) {
        UUID storeId = job.getStore().getId();
        List<String> saved = new ArrayList<>();
        for (String code : codes) {
            Matcher order = ORDER_CODE.matcher(code == null ? "" : code.strip());
            Matcher closed = CLOSED_CODE.matcher(code == null ? "" : code.strip());
            if (job.getKind() == AgentMacroKind.BASE_RECEIVE && order.matches()) {
                receiving.orderRead(storeId, job.getReference(), order.group(1), order.group(2));
                saved.add(order.group());
            } else if (job.getKind() == AgentMacroKind.BASE_CLOSE && closed.matches()) {
                receiving.closed(storeId, job.getReference(), closed.group(1));
                saved.add(closed.group());
            }
        }
        return saved;
    }

    /**
     * Udane „Zakończ dostawę”: zamówienie spoza listy oczekujących makro uznaje za zamknięte wcześniej (np. przebieg
     * przerwany Esc tuż po zatwierdzeniu) i nie podaje go w wyniku, więc zamknięte są wszystkie z treści makra.
     */
    private void baseClosed(AgentMacroJob job) {
        CLOSE_ORDER.matcher(job.getMacro()).results()
                .forEach(order -> receiving.closed(job.getStore().getId(), job.getReference(), order.group(1)));
    }

    private Duration runTimeout(AgentMacroJob job) {
        Duration limit = job.getKind() == AgentMacroKind.MEA_CODES || job.getKind() == AgentMacroKind.CAD_PRIORITY
                || job.getKind() == AgentMacroKind.PLU_PRIORITY || job.getKind() == AgentMacroKind.DATA_UPDATE
                || job.getKind() == AgentMacroKind.PENDING_LABELS || job.getKind() == AgentMacroKind.PRODUCT_FILES
                || job.getKind() == AgentMacroKind.MARKET_REPORTS
                ? LONG_RUN_TIMEOUT : RUN_TIMEOUT;
        return onSlowComputer(job) ? limit.multipliedBy(2) : limit;
    }

    private boolean onSlowComputer(AgentMacroJob job) {
        return job.getAgentId() != null && agents.findById(job.getAgentId()).map(StoreAgent::isSlow).orElse(false);
    }

    /** Wynik makra z odtwarzacza (zebrane kody przy „Zbierz brakujące ITM8”). */
    @Transactional
    public void finish(StoreAgentService.AgentContext agent, UUID id, AgentMacroApi.Finish request) {
        AgentMacroJob job = running(agent, id);
        Set<String> codes = new LinkedHashSet<>();
        if (BASE_KINDS.contains(job.getKind())) {
            codes.addAll(baseResult(job, request.codes() == null ? List.of() : request.codes()));
            if (job.getKind() == AgentMacroKind.BASE_CLOSE && Boolean.TRUE.equals(request.ok())) {
                baseClosed(job);
            }
        } else if (job.getKind() == AgentMacroKind.MARKET_REPORTS) {
            // Dni bez danych w Markecie („521-2026-12-25=EMPTY”).
            codes.addAll(MarketMacro.emptyKeys(request.codes()));
        } else if (request.codes() != null) {
            request.codes().forEach(code -> {
                String digits = code == null ? "" : code.replaceAll("\\D", "").replaceFirst("^0+", "");
                if (!digits.isEmpty() && digits.length() <= 13) {
                    codes.add(digits);
                }
            });
        }
        // Odtwarzacz od 0.89 zaczyna opis błędu linią #DONE|n: ile kroków makra skończyło się przed błędem.
        MacroSteps.Result steps = MacroSteps.result(
                request.message() == null || request.message().isBlank() ? null : request.message().strip());
        lockQueue(agent.storeId());
        job.finish(Boolean.TRUE.equals(request.ok()) ? AgentMacroStatus.DONE : AgentMacroStatus.FAILED,
                steps.message(), List.copyOf(codes), steps.done(), Instant.now());
        states.macroFinished(agent.agentId(), Instant.now());
        settleOrigin(job, Instant.now());
        announce(job);
        // Następne z kolejki od razu, zanim makra serwera po końcu tego makra spróbują ruszyć same.
        jobs.flush();
        dispatch(agent.storeId(), Instant.now());
    }

    private AgentMacroJob offeredTo(StoreAgentService.AgentContext agent, UUID id) {
        sweep(agent.storeId(), Instant.now());
        return jobs.findActiveForUpdate(agent.storeId()).stream()
                .filter(job -> job.getId().equals(id) && job.getStatus() == AgentMacroStatus.OFFERED
                        && agent.agentId().equals(job.getAgentId()))
                .findFirst().orElse(null);
    }

    // --- Przydział komputera ---

    /** Przydział komputerów w sklepie robi jedna transakcja naraz (wywołanie drugi raz w tej samej nic nie kosztuje). */
    private void lockQueue(UUID storeId) {
        jobs.lockQueue("agent-macros:" + storeId);
    }

    /**
     * Trwające makro sklepu: komputer, który nie zaczął w {@link #OFFER_TIMEOUT} albo przestał się zgłaszać, traci
     * zlecenie na rzecz kolejnego; makro bez zgłoszeń komputera w trakcie kończy się błędem.
     */
    private void sweep(UUID storeId, Instant now) {
        lockQueue(storeId);
        for (AgentMacroJob job : jobs.findActiveForUpdate(storeId)) {
            if (job.getStatus() == AgentMacroStatus.OFFERED) {
                if (states.silent(job.getAgentId(), now) || job.getOfferedAt().plus(OFFER_TIMEOUT).isBefore(now)) {
                    job.decline(job.getAgentId());
                    offerNext(job, now, false);
                    announce(job);
                }
            } else if (job.getStatus() == AgentMacroStatus.RUNNING) {
                boolean lost = states.lastSeen(job.getAgentId()).plus(LOST_AFTER).isBefore(now);
                if (lost || job.getStartedAt().plus(runTimeout(job)).isBefore(now)) {
                    job.finish(AgentMacroStatus.FAILED, "Komputer przestał odpowiadać w trakcie makra. Sprawdź w "
                            + "Mercalys, co zostało zrobione.", List.of(), now);
                    settleOrigin(job, now);
                    announce(job);
                } else if (resultLost(job, now)) {
                    job.finish(AgentMacroStatus.FAILED, "Makro skończyło się na komputerze, ale wynik nie doszedł do "
                            + "serwera (np. restart serwera w trakcie). Sprawdź w Mercalys, co zostało zrobione.",
                            List.of(), now);
                    settleOrigin(job, now);
                    announce(job);
                }
            }
        }
        jobs.flush();
        dispatch(storeId, now);
    }

    /**
     * Agent trzyma „zajęty” od odliczania do wysłania wyniku (wynik ponawia przez ok. 100 s). Komputer, który po
     * starcie makra zgłasza się jako wolny, makro już skończył, a wynik przepadł (np. restart serwera dłuższy niż
     * ponawianie): bez tego kolejka sklepu stałaby do {@link #RUN_TIMEOUT}.
     */
    private boolean resultLost(AgentMacroJob job, Instant now) {
        AgentMachineStates.State state = states.get(job.getAgentId()).orElse(null);
        return state != null && state.fresh(now) && !state.busy()
                && state.reportedAt().isAfter(job.getStartedAt().plus(RESULT_GRACE));
    }

    /**
     * Kolejny komputer dla zlecenia. Bez wolnego komputera zlecenie z przeglądarki wraca do kolejki (po „Anuluj” na
     * komputerze dopiero za {@link #DECLINED_RETRY}), a makro serwera kończy się „Żaden komputer nie jest wolny”.
     * Wyjątek: pliki nowych artykułów czekają w kolejce, gdy komputery są tylko zajęte albo wyłączone (bez „Anuluj”).
     */
    private void offerNext(AgentMacroJob job, Instant now, boolean declinedByPerson) {
        UUID storeId = job.getStore().getId();
        if (!hours.allows(job.getKind(), now)) {
            String closed = hours.reason(job.getKind());
            if (queueable(job) || job.getKind() == AgentMacroKind.PRODUCT_FILES) {
                job.queue(closed, null);
            } else {
                job.finish(AgentMacroStatus.NO_COMPUTER, "Agent ma przerwę: " + closed + ".", List.of(), now);
            }
            return;
        }
        // Komputer z innym makrem sklepu (odliczanie albo w trakcie) nie dostaje drugiego.
        Set<UUID> taken = jobs.findActiveForUpdate(storeId).stream()
                .filter(other -> other != job && other.getAgentId() != null)
                .map(AgentMacroJob::getAgentId).collect(Collectors.toSet());
        Map<StoreAgent, AgentMachineStates.State> candidates = new LinkedHashMap<>();
        List<String> reasons = new ArrayList<>();
        // Komputer wybrany przy zleceniu albo w ustawieniach ma pierwszeństwo przed preferowanym.
        for (StoreAgent agent : eligible(storeId, preferredOnly(job) && job.getTargetAgentId() == null)) {
            if (job.getDeclinedAgentIds().contains(agent.getId())
                    || (job.getTargetAgentId() != null && !job.getTargetAgentId().equals(agent.getId()))) {
                continue;
            }
            AgentMachineStates.State state = SlowComputer.state(agent, states.forOffer(agent.getId()).orElse(null));
            String reason = taken.contains(agent.getId()) ? "trwa inne makro"
                    : agentTooOld(agent, job.getKind()) ? "potrzebny ARetilo " + MarketMacro.AGENT_VERSION + " albo nowszy"
                    : unavailableFor(job, state, now);
            if (reason == null) {
                candidates.put(agent, state);
            } else {
                reasons.add(label(agent) + ": " + reason);
            }
        }
        // Preferowany komputer (wybrany w Ustawieniach sklepu) dostaje makro zawsze, gdy może je wykonać; dopiero bez
        // niego wolny (2 min bez ruchu), potem najdłużej nieużywany. Przed nim tylko komputer, który właśnie skończył
        // zadanie tej samej osoby: jej kolejka zostaje na jednym komputerze.
        UUID last = lastComputer(job, now);
        StoreAgent best = candidates.keySet().stream()
                .min(Comparator.<StoreAgent, Boolean>comparing(agent -> !agent.getId().equals(last))
                        .thenComparing(agent -> !agent.isPreferred())
                        .thenComparing(agent -> !free(candidates.get(agent), now))
                        .thenComparing(agent -> -candidates.get(agent).idleAt(now)))
                .orElse(null);
        if (best != null) {
            job.offer(best.getId(), now);
            events.publishEvent(new MacroOffered(best.getId()));
            return;
        }
        agents.findByStore(storeId).stream()
                .filter(agent -> agent.getDeletedAt() == null && agent.isPaused())
                .filter(agent -> job.getTargetAgentId() == null || job.getTargetAgentId().equals(agent.getId()))
                .forEach(agent -> reasons.add(label(agent) + ": " + PAUSED));
        List<String> declined = job.getDeclinedAgentIds().stream().map(id -> agents.findById(id)
                .map(AgentMacroService::label).orElse("komputer")).toList();
        StringBuilder message = new StringBuilder("Żaden komputer sklepu nie jest wolny.");
        if (!declined.isEmpty()) {
            message.append(" Anulowane albo bez odpowiedzi: ").append(String.join(", ", declined)).append('.');
        }
        if (!reasons.isEmpty()) {
            message.append(' ').append(String.join("; ", reasons)).append('.');
        }
        if (declined.isEmpty() && reasons.isEmpty()) {
            message.append(" Sklep nie ma komputera z agentem.");
        }
        // Pliki nowych artykułów (np. z automatu dostaw z bazy rano, gdy jeden komputer robi aktualizację danych,
        // a reszta jest wyłączona) czekają w kolejce na wolny komputer; kończy je tylko „Anuluj” przy komputerze.
        boolean waitsForComputer = job.getKind() == AgentMacroKind.PRODUCT_FILES && !declinedByPerson
                && !reasons.isEmpty();
        if (!queueable(job) && !waitsForComputer) {
            job.finish(AgentMacroStatus.NO_COMPUTER, message.toString(), List.of(), now);
            return;
        }
        String reason = reasons.isEmpty() ? (declined.isEmpty() ? "sklep nie ma komputera z agentem"
                : "brak wolnego komputera") : String.join("; ", reasons);
        if (declinedByPerson) {
            job.queue("anulowane na komputerze (" + String.join(", ", declined) + "), kolejna próba za "
                    + DECLINED_RETRY.toMinutes() + " min", now.plus(DECLINED_RETRY));
        } else if (job.getStatus() != AgentMacroStatus.QUEUED) {
            job.queue(reason, null);
        } else {
            job.waiting(reason);
        }
    }

    private static boolean free(AgentMachineStates.State state, Instant now) {
        return state.idleAt(now) >= FREE_AFTER.toSeconds();
    }

    /** Jak {@link #unavailable}, z poleceniami z treści makra. */
    private static String unavailableFor(AgentMacroJob job, AgentMachineStates.State state, Instant now) {
        String reason = unavailable(state, now, job.getKind());
        return reason == null && PriceChangeMacro.checksFields(job.getMacro())
                && !state.playerAtLeast(PriceChangeMacro.PLAYER_MAJOR, PriceChangeMacro.PLAYER_MINOR)
                        ? "potrzebny odtwarzacz makr RetiloDo " + PriceChangeMacro.PLAYER_VERSION + " albo nowszy"
                        : reason;
    }

    /** Powód, dla którego komputer nie może teraz wykonać makra, albo {@code null}. */
    private static String unavailable(AgentMachineStates.State state, Instant now, AgentMacroKind kind) {
        if (state == null || !state.fresh(now)) {
            return "agent nie odpowiada (wyłączony komputer albo stara wersja agenta)";
        }
        if (!state.playerRunning()) {
            return "nie działa odtwarzacz makr RetiloDo w wersji 0.64 albo nowszej (albo makra są wyłączone w agencie)";
        }
        if (kind != null && BASE_KINDS.contains(kind) && !state.playerAtLeast(BASE_PLAYER_MINOR)) {
            return "potrzebny agent 1.8.0 i odtwarzacz makr RetiloDo 0.67 albo nowsze";
        }
        if (kind == AgentMacroKind.INVOICE_CLOSE && !state.playerAtLeast(InvoiceCloseMacro.PLAYER_MINOR)) {
            return "potrzebny odtwarzacz makr RetiloDo 0." + InvoiceCloseMacro.PLAYER_MINOR + " albo nowszy";
        }
        if ((kind == AgentMacroKind.PRODUCT_FILES || kind == AgentMacroKind.SUPPLIER_ORIGIN)
                && !state.playerAtLeast(ProductFileMacro.PLAYER_MINOR)) {
            return "potrzebny odtwarzacz makr RetiloDo 0." + ProductFileMacro.PLAYER_MINOR + " albo nowszy";
        }
        if ((kind == AgentMacroKind.PENDING_LABELS || kind != null && TILLS_KINDS.contains(kind))
                && !state.playerAtLeast(PendingLabelsMacro.PLAYER_MAJOR, PendingLabelsMacro.PLAYER_MINOR)) {
            return "potrzebny odtwarzacz makr RetiloDo " + PendingLabelsMacro.PLAYER_VERSION + " albo nowszy";
        }
        if ((kind == AgentMacroKind.PROTOCOL || kind == AgentMacroKind.INVENTORY_LOAD)
                && !state.playerAtLeast(ProtocolMacro.PLAYER_MAJOR, ProtocolMacro.PLAYER_MINOR)) {
            return "potrzebny odtwarzacz makr RetiloDo " + ProtocolMacro.PLAYER_VERSION + " albo nowszy";
        }
        if (kind == AgentMacroKind.MARKET_REPORTS
                && !state.playerAtLeast(MarketMacro.PLAYER_MAJOR, MarketMacro.PLAYER_MINOR)) {
            return "potrzebny odtwarzacz makr RetiloDo " + MarketMacro.PLAYER_VERSION + " albo nowszy";
        }
        if (state.locked()) {
            return "ekran zablokowany";
        }
        if (state.busy()) {
            return "trwa inne makro";
        }
        return null;
    }

    /** Raporty z Marketu wysyła z komputera dopiero nowszy agent. */
    private static boolean agentTooOld(StoreAgent agent, AgentMacroKind kind) {
        return kind == AgentMacroKind.MARKET_REPORTS && !AgentMachineStates.versionAtLeast(agent.getLastVersion(),
                MarketMacro.AGENT_MAJOR, MarketMacro.AGENT_MINOR);
    }

    private AgentMacroApi.Computer computer(StoreAgent agent, String runningTitle, Instant now) {
        AgentMachineStates.State state = SlowComputer.state(agent, states.forOffer(agent.getId()).orElse(null));
        String reason = runningTitle != null ? "trwa makro: " + runningTitle : unavailable(state, now, null);
        boolean online = StoreAgentService.online(agent, now);
        return new AgentMacroApi.Computer(agent.getId(), agent.getName(), agent.getMachineName(), online,
                reason == null, reason == null && free(state, now), state == null ? null : state.idleAt(now),
                reason);
    }

    private static String label(StoreAgent agent) {
        return agent.getMachineName() == null ? agent.getName() : agent.getName() + " (" + agent.getMachineName() + ")";
    }

    private AgentMacroJob job(UUID storeId, UUID id) {
        return jobs.findByIdAndStoreId(id, storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono makra"));
    }

    private void announce(AgentMacroJob job) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("id", job.getId());
        fields.put("status", job.getStatus().name());
        fields.put("kind", job.getKind().name());
        // Powiadomienie o makrze zleconym przez serwer dostaje osoba, która zapisała plik.
        fields.put("userId", job.getCreatedBy() == null ? null : job.getCreatedBy().getId());
        // Reszta jest do powiadomień o końcu makra dla pozostałych osób w sklepie.
        fields.put("title", job.getTitle());
        fields.put("computer", job.getAgentId() == null ? null
                : agents.findById(job.getAgentId()).map(AgentMacroService::label).orElse(null));
        if (job.getResultMessage() != null) {
            String message = job.getResultMessage();
            fields.put("message", message.length() > MESSAGE_LENGTH ? message.substring(0, MESSAGE_LENGTH) + "…"
                    : message);
        }
        if (job.getStatus() == AgentMacroStatus.QUEUED && job.getRetryAt() != null) {
            fields.put("postponed", job.getWaitReason());
        }
        // Powiadomienie o błędzie dostaje „Wznów od kroku”.
        if (resumable(job)) {
            fields.put("resumable", true);
            if (job.getStepsDone() != null && job.getStepsTotal() > 0) {
                fields.put("resumeFrom", job.getStepsDone() + 1);
                fields.put("stepsTotal", job.getStepsTotal());
            }
        }
        live.publish(job.getStore().getId(), "agent-macro", fields);
        if (job.getStatus().ended()) {
            events.publishEvent(new MacroEnded(job.getStore().getId(), job.getId(), job.getKind(), job.getStatus()));
        }
    }

    private static String requestedBy(AgentMacroJob job) {
        return job.getCreatedBy() == null ? SERVER_REQUEST : job.getCreatedBy().getDisplayName();
    }

    private AgentMacroApi.Job response(AgentMacroJob job) {
        String computer = job.getAgentId() == null ? null
                : agents.findById(job.getAgentId()).map(AgentMacroService::label).orElse(null);
        List<String> declined = job.getDeclinedAgentIds().stream()
                .map(id -> agents.findById(id).map(AgentMacroService::label).orElse("komputer")).toList();
        return new AgentMacroApi.Job(job.getId(), job.getKind().name(), job.getTitle(), job.getStatus().name(),
                computer, requestedBy(job), job.getCreatedAt(), job.getOfferedAt(),
                job.getStartedAt(), job.getFinishedAt(), COUNTDOWN_SECONDS, declined, job.getResultMessage(),
                job.getResultCodes(), job.getItemCount(), job.getReference(),
                position(job.getStore().getId(), job.getId(), job.getStatus()), job.getWaitReason(),
                job.getStepsTotal(), job.getStepsDone(), resumable(job));
    }

    public static boolean resumable(AgentMacroJob job) {
        return resumable(job.getKind(), job.getStatus(), job.getCreatedBy() != null, job.getStepsTotal(),
                job.getStepsDone(), job.getResumedAt());
    }

    /**
     * Nieudane makro z krokami, o którym odtwarzacz powiedział, ile kroków skończył. ITM8 z cadencier zlecone przez
     * serwer wznawia się samo (automat bierze nieustawione karty), więc tylko zlecone przez osobę.
     */
    private static boolean resumable(AgentMacroKind kind, AgentMacroStatus status, boolean byPerson, int total,
            Integer done, Instant resumedAt) {
        if (kind == AgentMacroKind.INVOICE_CLOSE) {
            return resumedAt == null && (status == AgentMacroStatus.FAILED || status == AgentMacroStatus.NO_COMPUTER);
        }
        return RESUMABLE_KINDS.contains(kind) && status == AgentMacroStatus.FAILED && done != null && done < total
                && resumedAt == null
                && (byPerson || kind != AgentMacroKind.CAD_PRIORITY && kind != AgentMacroKind.PLU_PRIORITY);
    }

    /**
     * Nowe zlecenie z kroków, których nieudane makro nie skończyło (z krokiem, na którym stanęło). Zlecenie z kolejki
     * jak z przeglądarki; powiązania rodzaju (pliki, karty) przenosi wywołujący.
     */
    @Transactional
    public AgentMacroApi.Job resume(UUID storeId, UUID id, UUID userId) {
        return resume(storeId, id, userId, MacroSteps::remaining);
    }

    /**
     * Zamknięcie faktur po błędzie: to samo zlecenie od początku (makro pomija to, co już zrobiono), raz na nieudane
     * makro. Dostawy czekające na wynik przechodzą na nowe zlecenie ({@link MacroRepeated}).
     */
    @Transactional
    public AgentMacroApi.Job repeat(UUID storeId, UUID id, UUID userId, UnaryOperator<String> rebuild) {
        AgentMacroJob previous = job(storeId, id);
        if (previous.getResumedAt() != null) {
            throw ApiException.conflict("To makro już wznowiono");
        }
        if (previous.getKind() != AgentMacroKind.INVOICE_CLOSE || !resumable(previous)) {
            throw ApiException.conflict("Tego makra nie da się wznowić");
        }
        previous.resumed(Instant.now());
        AgentMacroApi.Job next = create(storeId, previous.getKind(), previous.getTitle(),
                rebuild.apply(previous.getMacro()), previous.getReference(), previous.getItemCount(),
                availableTarget(previous), userId);
        events.publishEvent(new MacroRepeated(storeId, id, next.id()));
        return next;
    }

    /** Komputer wybrany dla nieudanego makra; wyłączony od czasu błędu: wznowienie idzie tam, gdzie wybierze serwer. */
    private UUID availableTarget(AgentMacroJob previous) {
        return previous.getTargetAgentId() == null ? null : agents.findById(previous.getTargetAgentId())
                .filter(agent -> agent.getDeletedAt() == null && !agent.isPaused()).map(StoreAgent::getId).orElse(null);
    }

    /** {@code rebuild}: makro wznowienia z treści nieudanego i liczby skończonych kroków. */
    @Transactional
    public AgentMacroApi.Job resume(UUID storeId, UUID id, UUID userId,
            java.util.function.BiFunction<String, Integer, String> rebuild) {
        AgentMacroJob previous = jobs.findByIdAndStoreId(id, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono makra"));
        if (previous.getResumedAt() != null) {
            throw ApiException.conflict("To makro już wznowiono");
        }
        if (!resumable(previous)) {
            throw ApiException.conflict("Tego makra nie da się wznowić od miejsca błędu");
        }
        int done = previous.getStepsDone();
        int total = previous.getStepsTotal();
        previous.resumed(Instant.now());
        UUID target = availableTarget(previous);
        String title = RESUMED_TITLE.matcher(previous.getTitle()).replaceFirst("") + " · wznowione, krok "
                + (done + 1) + " z " + total;
        return create(storeId, previous.getKind(), title, rebuild.apply(previous.getMacro(), done),
                previous.getReference(), total - done, target, userId);
    }

    private Integer position(UUID storeId, UUID id, AgentMacroStatus status) {
        if (status != AgentMacroStatus.QUEUED) {
            return null;
        }
        int index = jobs.findQueuedIds(storeId).indexOf(id);
        return index < 0 ? null : index + 1;
    }
}
