package com.intermanage.backend.collector.controller;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import com.intermanage.backend.agent.service.ProtocolMacroService;
import com.intermanage.backend.collector.component.CollectorProgram;
import com.intermanage.backend.collector.service.CollectorCatalogService;
import com.intermanage.backend.collector.service.CollectorFileService;
import com.intermanage.backend.collector.entity.CollectorFile;
import com.intermanage.backend.collector.entity.CollectorListOutput;
import com.intermanage.backend.collector.entity.CollectorPromotion;
import com.intermanage.backend.collector.service.CollectorListService;
import com.intermanage.backend.collector.service.CollectorLogService;
import com.intermanage.backend.collector.service.CollectorNightSyncService;
import com.intermanage.backend.collector.service.CollectorPromotionService;
import com.intermanage.backend.collector.service.CollectorTransferService;
import com.intermanage.backend.collector.service.StoreCollectorService;
import com.intermanage.backend.collector.service.StorePrinterService;
import com.intermanage.backend.collector.service.StoreCollectorService.CollectorContext;
import com.intermanage.backend.common.component.QrSvg;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.inventory.service.InventoryLoadService;
import com.intermanage.backend.inventory.service.StoreInventoryService;
import com.intermanage.backend.store.entity.ProtocolKind;
import com.intermanage.backend.shelf.service.ShelfCollectorService;
import com.intermanage.backend.store.entity.Store;

/**
 * API kolektora (Windows CE {@code collector/} i Android {@code collector-android/}): bez logowania i CSRF (wyjątek w {@code SecurityConfig}), kolektor
 * przedstawia się kluczem {@code Authorization: Bearer <klucz>}. Odpowiedzi to zwykły tekst {@code klucz=wartość} w
 * liniach, bo Compact Framework nie ma JSON-a.
 *
 * <pre>
 * POST /api/collector/pair     code, device, version (formularz) → key, store, storeName, name, time
 * GET  /api/collector/status   → time, catalog (wersja danych), printers (wersja listy drukarek), tstores (wersja
 *                                listy sklepów do MM, pusto = nie ma żadnego), night (noce z łączeniem
 *                                od 22:00 do 5:00, RRRRMMDD-RRRRMMDD albo pusto), store, storeName, name, shelf (daty
 *                                ważności włączone: 1|0, kolektor od 1.16.0 nie pyta już /shelf/status), shelfv (wersja
 *                                danych dat ważności, pusto gdy wyłączone: kolektor od 1.16.0 pobiera /shelf/data tylko
 *                                po jej zmianie), check (co ile
 *                                minut kolektor na podstawce sprawdza serwer, od 1.16.0)
 * GET  /api/collector/printers → printers (wersja), count, printer.N.mac|name|model|pin (drukarki Bluetooth sklepu)
 * GET  /api/collector/transfer-stores → tstores (wersja), count, store.N.number|name (sklepy, na które można zrobić MM)
 * GET  /api/collector/catalog  → plik kartoteki spakowany zlib; nagłówki X-Catalog-Version, X-Catalog-Size, X-Catalog-Sha256
 * POST /api/collector/synced   version (formularz): kolektor zapisał dane tej wersji
 * POST /api/collector/log      log (formularz): dziennik kolektora do sprawdzenia zdalnie
 * POST /api/collector/lists   id, started, name, output (1-6 protokół, order, inventory; opcjonalnie), target (numer
 *                             sklepu przy MM, output=6), lines: lista;
 *                             ta sama drugi raz jest pomijana, z output od razu plik do kolejki plików sklepu → output=ok|opis
 * POST /api/collector/promotions id, started, start, macro (1 = ustaw makrem), lines: promocje → macro=ok|opis
 * GET  /api/collector/program  → version, files i przy każdym pliku .size i .sha256 (nowa wersja programu)
 * GET  /api/collector/program/{plik}?version=  plik tej wersji (409, gdy serwer ma już inną)
 *                              (Android przedstawia się wersją android/1.0.0 i dostaje swój program)
 * GET  /api/collector/android  aplikacja na Androida, bez klucza; /android/qr = kod QR z tym adresem
 * GET  /api/collector/setup    instalator, bez klucza (pobiera się go na komputerze, zanim kolektor jest połączony)
 * </pre>
 */
@RestController
@RequestMapping("/api/collector")
public class CollectorApiController {

    private static final String BEARER = "Bearer ";
    /** Wersja programu kolektora w każdym żądaniu. */
    private static final String VERSION_HEADER = "X-Collector-Version";
    /** Czas sklepu: po wyczyszczeniu kolektor ma zły zegar i ustawia go z tej odpowiedzi. */
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    /** Bez tego typu przeglądarka Androida nie otworzy pobranego pliku jako aplikacji. */
    private static final MediaType ANDROID_APP = MediaType.parseMediaType("application/vnd.android.package-archive");
    private static final MediaType SVG = MediaType.parseMediaType("image/svg+xml");
    private static final MediaType TEXT = new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8);
    /**
     * Co ile minut kolektor na podstawce sprawdza serwer (kolektor od 1.16.0; starszy co 5 minut). Kartoteka zmienia się
     * po imporcie raportu, a listy z kolektora idą od razu po zapisie, więc nie trzeba częściej: każde pytanie to wpis
     * w logach sieci sklepu.
     */
    static final int CHECK_MINUTES = 30;

    private final StoreCollectorService collectors;
    private final CollectorCatalogService catalog;
    private final CollectorProgram program;
    private final CollectorListService lists;
    private final CollectorPromotionService promotions;
    private final StorePrinterService printers;
    private final CollectorLogService logs;
    private final CollectorFileService files;
    private final CollectorNightSyncService nights;
    private final ShelfCollectorService shelf;
    private final ProtocolMacroService protocolMacros;
    private final InventoryLoadService inventoryLoads;
    private final StoreInventoryService inventories;
    private final CollectorTransferService transfers;

    public CollectorApiController(StoreCollectorService collectors, CollectorCatalogService catalog,
            CollectorProgram program, CollectorListService lists, CollectorPromotionService promotions,
            StorePrinterService printers, CollectorLogService logs, CollectorFileService files,
            CollectorNightSyncService nights, ShelfCollectorService shelf, ProtocolMacroService protocolMacros,
            InventoryLoadService inventoryLoads, StoreInventoryService inventories,
            CollectorTransferService transfers) {
        this.transfers = transfers;
        this.inventoryLoads = inventoryLoads;
        this.inventories = inventories;
        this.protocolMacros = protocolMacros;
        this.nights = nights;
        this.shelf = shelf;
        this.logs = logs;
        this.files = files;
        this.printers = printers;
        this.lists = lists;
        this.promotions = promotions;
        this.program = program;
        this.collectors = collectors;
        this.catalog = catalog;
    }

    @PostMapping("/pair")
    public ResponseEntity<String> pair(@RequestParam String code, @RequestParam(required = false) String device,
            @RequestParam(required = false) String version) {
        StoreCollectorService.Pairing pairing = collectors.pair(code, device, version);
        Map<String, String> values = describe(pairing.collector());
        values.put("key", pairing.key());
        return text(values);
    }

    @GetMapping("/status")
    public ResponseEntity<String> status(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = VERSION_HEADER, required = false) String version) {
        CollectorContext collector = collector(authorization, version);
        Map<String, String> values = describe(collector);
        values.put("catalog", catalog.version(collector.storeId()));
        values.put("printers", printers.version(collector.storeId()));
        values.put("tstores", CollectorTransferService.version(transfers.targets(collector.storeId())));
        values.put("night", nights.forCollector(collector.storeId()));
        // Trwająca inwentura na ekran trybu inwentaryzacji (numer i nazwa; pusta = żadna nie trwa).
        values.put("inventory", inventories.label(collector.storeId()));
        String shelfVersion = shelf.dataVersion(collector);
        values.put("shelf", shelfVersion.isEmpty() ? "0" : "1");
        values.put("shelfv", shelfVersion);
        values.put("check", String.valueOf(CHECK_MINUTES));
        program.forCollector(version).ifPresent(latest -> values.put("program", latest.version()));
        return text(values);
    }

    /** Drukarki Bluetooth sklepu; kolektor pobiera listę, gdy zmieni się jej wersja w {@code /status}. */
    @GetMapping("/printers")
    public ResponseEntity<String> printers(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = VERSION_HEADER, required = false) String version) {
        CollectorContext collector = collector(authorization, version);
        List<StorePrinterService.CollectorPrinter> list = printers.forCollector(collector.storeId());
        Map<String, String> values = describe(collector);
        values.put("printers", StorePrinterService.version(list));
        values.put("count", String.valueOf(list.size()));
        for (int i = 0; i < list.size(); i++) {
            StorePrinterService.CollectorPrinter printer = list.get(i);
            String prefix = "printer." + (i + 1) + ".";
            values.put(prefix + "mac", printer.mac());
            values.put(prefix + "name", printer.name());
            values.put(prefix + "model", printer.model());
            values.put(prefix + "pin", printer.pin());
        }
        return text(values);
    }

    /** Sklepy na pytanie „Na jaki sklep?” przy MM; kolektor pobiera listę po zmianie jej wersji w {@code /status}. */
    @GetMapping("/transfer-stores")
    public ResponseEntity<String> transferStores(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = VERSION_HEADER, required = false) String version) {
        CollectorContext collector = collector(authorization, version);
        List<Store> list = transfers.targets(collector.storeId());
        Map<String, String> values = describe(collector);
        values.put("tstores", CollectorTransferService.version(list));
        values.put("count", String.valueOf(list.size()));
        for (int i = 0; i < list.size(); i++) {
            String prefix = "store." + (i + 1) + ".";
            values.put(prefix + "number", list.get(i).getNumber());
            values.put(prefix + "name", list.get(i).getName());
        }
        return text(values);
    }

    @GetMapping("/catalog")
    public ResponseEntity<byte[]> catalog(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = VERSION_HEADER, required = false) String version) {
        CollectorCatalogService.CatalogFile file = catalog.file(collector(authorization, version).storeId());
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                // Plik jest już spakowany, a kolektor liczy postęp z Content-Length.
                .header(HttpHeaders.CACHE_CONTROL, "no-store, no-transform")
                .header("X-Catalog-Version", file.version())
                .header("X-Catalog-Size", String.valueOf(file.plainSize()))
                .header("X-Catalog-Sha256", file.sha256())
                .body(file.content());
    }

    @PostMapping("/synced")
    public ResponseEntity<String> synced(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = VERSION_HEADER, required = false) String programVersion,
            @RequestParam String version) {
        CollectorContext collector = collector(authorization, programVersion);
        collectors.synced(collector, version);
        return text(describe(collector));
    }

    /** Dziennik kolektora ({@code dziennik.txt}) wysłany z Menu → Wyślij dziennik. */
    @PostMapping("/log")
    public ResponseEntity<String> log(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = VERSION_HEADER, required = false) String programVersion,
            @RequestParam String log) {
        CollectorContext collector = collector(authorization, programVersion);
        logs.receive(collector, programVersion, log);
        return text(describe(collector));
    }

    @PostMapping("/lists")
    public ResponseEntity<String> list(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = VERSION_HEADER, required = false) String programVersion,
            @RequestParam UUID id, @RequestParam(required = false) String started,
            @RequestParam(required = false) String name, @RequestParam(required = false) String output,
            @RequestParam(required = false) String print, @RequestParam(required = false) String target,
            @RequestParam String lines) {
        CollectorContext collector = collector(authorization, programVersion);
        // Co zrobić z listy od razu: 1-6 protokół (numer pliku PROTO), order = zamówienie, inventory = inwentaryzacja.
        ProtocolKind protocol = null;
        CollectorFile.Kind file = null;
        if ("order".equals(output)) {
            file = CollectorFile.Kind.ORDER;
        } else if ("inventory".equals(output)) {
            file = CollectorFile.Kind.INVENTORY;
        } else {
            protocol = CollectorListService.protocolKind(output);
        }
        CollectorListOutput wanted = protocol != null ? CollectorListOutput.of(protocol)
                : file == null ? null : CollectorListOutput.valueOf(file.name());
        boolean received = lists.receive(collector, id, started, name, lines);
        // Powtórzona wysyłka, z której wszystko już powstało, nie daje drugiego powiadomienia.
        boolean news = received || wanted != null && !lists.hasOutput(id, wanted);
        Map<String, String> values = describe(collector);
        if (protocol == ProtocolKind.TRANSFER) {
            values.putAll(transfer(collector, id, target, print));
        } else if (protocol != null || file != null) {
            // Lista jest już przyjęta: błąd pliku (np. protokół wyłączony w sklepie) nie może cofnąć wysyłki, bo kolektor
            // ponawiałby ją bez końca; dostaje opis, a plik da się zrobić w Danych z kolektorów.
            String outcome;
            String protocolFile = null;
            UUID inventory = null;
            boolean macro = print != null && !print.isBlank();
            try {
                if (protocol != null) {
                    protocolFile = lists.protocolFromCollector(collector, id, protocol);
                } else {
                    // Kolektor od 1.20.0: inwentaryzacja od razu do trwającej inwentury makrem.
                    boolean waiting = file == CollectorFile.Kind.INVENTORY && macro;
                    UUID created = files.fromCollector(collector, id, file, waiting);
                    inventory = waiting ? created : null;
                }
                outcome = "ok";
            } catch (ApiException e) {
                outcome = e.getMessage();
            }
            values.put("output", outcome.replaceAll("\\s+", " "));
            // Kolektor od 1.17.0: protokół od razu w Mercalys na komputerze sklepu, `print` = liczba kopii (0 = bez
            // wydruku). Powtórzona wysyłka (plik już był) nie zleca drugiego makra.
            if (protocolFile != null && macro) {
                values.put("macro", protocolMacro(collector, protocolFile, print));
            }
            if (inventory != null) {
                values.put("macro", inventoryMacro(collector, inventory, print));
            }
        }
        if (news) {
            lists.announce(collector, id, wanted == null ? null : ordered(collector, wanted, values));
        }
        return text(values);
    }

    private CollectorListService.Ordered ordered(CollectorContext collector, CollectorListOutput output,
            Map<String, String> answer) {
        String outcome = answer.get("output");
        return new CollectorListService.Ordered(output, "ok".equals(outcome) ? null : outcome, answer.get("macro"),
                output == CollectorListOutput.INVENTORY ? inventories.label(collector.storeId()) : null);
    }

    /** MM ma zawsze komplet plików i makro; {@code output} mówi, co trzeba dokończyć w aplikacji. */
    private Map<String, String> transfer(CollectorContext collector, UUID listId, String target, String print) {
        String outcome;
        try {
            int copies = print == null || print.isBlank() ? 0 : Integer.parseInt(print.strip());
            outcome = transfers.fromCollector(collector, listId, target, copies);
        } catch (NumberFormatException e) {
            outcome = "nieznana liczba kopii";
        } catch (ApiException e) {
            outcome = e.getMessage();
        }
        Map<String, String> values = new LinkedHashMap<>();
        values.put("output", outcome.replaceAll("\\s+", " "));
        if (print != null && !print.isBlank()) {
            values.put("macro", values.get("output"));
        }
        return values;
    }

    private String protocolMacro(CollectorContext collector, String fileName, String print) {
        try {
            int copies = Integer.parseInt(print.strip());
            protocolMacros.fromCollector(collector.storeId(), fileName, copies, collector.name());
            return "ok";
        } catch (NumberFormatException e) {
            return "nieznana liczba kopii";
        } catch (ApiException e) {
            return e.getMessage().replaceAll("\\s+", " ");
        }
    }

    /** „ok” albo powód, dla którego plik czeka w Intermanage (np. brak trwającej inwentury). */
    private String inventoryMacro(CollectorContext collector, UUID fileId, String print) {
        try {
            inventoryLoads.fromCollector(collector.storeId(), fileId, Integer.parseInt(print.strip()),
                    collector.name());
            return "ok";
        } catch (NumberFormatException e) {
            return "nieznana liczba kopii";
        } catch (ApiException e) {
            return e.getMessage().replaceAll("\\s+", " ");
        }
    }

    /**
     * Promocje z kolektora. Z {@code macro=1} od razu makro na komputerze sklepu; gdy nie ruszy, kolektor dostaje opis
     * w {@code macro}, a promocje i tak czekają w Intermanage (Kolektory, Promocje z kolektorów).
     */
    @PostMapping("/promotions")
    public ResponseEntity<String> promotion(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = VERSION_HEADER, required = false) String programVersion,
            @RequestParam UUID id, @RequestParam(required = false) String started,
            @RequestParam(required = false) String start, @RequestParam(required = false) String macro,
            @RequestParam String lines) {
        CollectorContext collector = collector(authorization, programVersion);
        CollectorPromotion promotion = promotions.receive(collector, id, started, start, "1".equals(macro), lines);
        String outcome = "";
        if (CollectorPromotionService.macroPending(promotion)) {
            try {
                promotions.runMacro(collector.storeId(), id, null, null);
                outcome = "ok";
            } catch (ApiException e) {
                promotions.macroFailed(collector.storeId(), id, e.getMessage());
                outcome = e.getMessage();
            }
        } else if (promotion.isMacroRequested()) {
            outcome = promotion.getMacroError() != null ? promotion.getMacroError() : "ok";
        }
        Map<String, String> values = describe(collector);
        values.put("macro", outcome.replaceAll("\\s+", " "));
        return text(values);
    }

    @GetMapping("/program")
    public ResponseEntity<String> program(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = VERSION_HEADER, required = false) String version) {
        collector(authorization, version);
        Map<String, String> values = new LinkedHashMap<>();
        CollectorProgram.Release release = program.forCollector(version)
                .orElseThrow(() -> ApiException.notFound("Nie ma programu do pobrania"));
        values.put("version", release.version());
        values.put("files", String.join(",", release.files().keySet()));
        release.files().forEach((name, file) -> {
            values.put(name + ".size", String.valueOf(file.content().length));
            values.put(name + ".sha256", file.sha256());
        });
        return text(values);
    }

    @GetMapping("/program/{name}")
    public ResponseEntity<byte[]> programFile(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = VERSION_HEADER, required = false) String programVersion,
            @PathVariable String name, @RequestParam String version) {
        collector(authorization, programVersion);
        CollectorProgram.Release release = program.forCollector(programVersion)
                .filter(latest -> latest.version().equals(version))
                .orElseThrow(() -> ApiException.conflict("Jest już inna wersja programu"));
        CollectorProgram.ProgramFile file = release.files().get(name);
        if (file == null) {
            throw ApiException.notFound("Nie ma takiego pliku programu");
        }
        return binary(file.content()).body(file.content());
    }

    @GetMapping("/setup")
    public ResponseEntity<byte[]> setup() {
        byte[] content = program.setup().orElseThrow(() -> ApiException.notFound("Nie ma instalatora"));
        return binary(content)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(CollectorProgram.SETUP).build().toString())
                .body(content);
    }

    /** Aplikacja na Androida: kolektor otwiera ten adres z kodu QR, zanim jest połączony ze sklepem. */
    @GetMapping("/android")
    public ResponseEntity<byte[]> android() {
        byte[] content = program.androidApp().orElseThrow(() -> ApiException.notFound("Nie ma aplikacji"));
        return ResponseEntity.ok().contentType(ANDROID_APP).contentLength(content.length)
                .header(HttpHeaders.CACHE_CONTROL, "no-store, no-transform")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(CollectorProgram.ANDROID).build().toString())
                .body(content);
    }

    /** Kod QR z adresem aplikacji na tym serwerze (beta daje swoją). */
    @GetMapping("/android/qr")
    public ResponseEntity<String> androidQr(
            @RequestHeader(value = "X-Forwarded-Proto", required = false) String scheme) {
        // Przed serwerem stoi nginx: bez jego nagłówka adres miałby http.
        ServletUriComponentsBuilder address = ServletUriComponentsBuilder.fromCurrentContextPath();
        if ("https".equals(scheme)) {
            address.scheme(scheme).port(null);
        }
        return ResponseEntity.ok().contentType(SVG).header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(QrSvg.of(address.path("/api/collector/android").toUriString()));
    }

    private static ResponseEntity.BodyBuilder binary(byte[] content) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).contentLength(content.length)
                .header(HttpHeaders.CACHE_CONTROL, "no-store, no-transform");
    }

    private CollectorContext collector(String authorization, String version) {
        return collectors.authenticate(authorization != null && authorization.startsWith(BEARER)
                ? authorization.substring(BEARER.length()) : null, version);
    }

    private static Map<String, String> describe(CollectorContext collector) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("time", TIME.format(LocalDateTime.now(StoreTime.ZONE)));
        values.put("store", collector.storeNumber());
        values.put("storeName", collector.storeName());
        values.put("name", collector.name());
        return values;
    }

    private static ResponseEntity<String> text(Map<String, String> values) {
        return ResponseEntity.ok().contentType(TEXT).header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(values.entrySet().stream()
                        .map(entry -> entry.getKey() + "=" + entry.getValue().replaceAll("[\\r\\n]+", " "))
                        .collect(Collectors.joining("\n")) + "\n");
    }
}
