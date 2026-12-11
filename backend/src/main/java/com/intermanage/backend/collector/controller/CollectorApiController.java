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

import com.intermanage.backend.agent.service.ProtocolMacroService;
import com.intermanage.backend.collector.component.CollectorProgram;
import com.intermanage.backend.collector.service.CollectorCatalogService;
import com.intermanage.backend.collector.service.CollectorFileService;
import com.intermanage.backend.collector.entity.CollectorFile;
import com.intermanage.backend.collector.entity.CollectorPromotion;
import com.intermanage.backend.collector.service.CollectorListService;
import com.intermanage.backend.collector.service.CollectorLogService;
import com.intermanage.backend.collector.service.CollectorNightSyncService;
import com.intermanage.backend.collector.service.CollectorPromotionService;
import com.intermanage.backend.collector.service.StoreCollectorService;
import com.intermanage.backend.collector.service.StorePrinterService;
import com.intermanage.backend.collector.service.StoreCollectorService.CollectorContext;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.store.entity.ProtocolKind;
import com.intermanage.backend.shelf.service.ShelfCollectorService;

/**
 * API kolektora (Windows CE, {@code collector/}): bez logowania i CSRF (wyjątek w {@code SecurityConfig}), kolektor
 * przedstawia się kluczem {@code Authorization: Bearer <klucz>}. Odpowiedzi to zwykły tekst {@code klucz=wartość} w
 * liniach, bo Compact Framework nie ma JSON-a.
 *
 * <pre>
 * POST /api/collector/pair     code, device, version (formularz) → key, store, storeName, name, time
 * GET  /api/collector/status   → time, catalog (wersja danych), printers (wersja listy drukarek), night (noce z łączeniem
 *                                od 22:00 do 5:00, RRRRMMDD-RRRRMMDD albo pusto), store, storeName, name, shelf (daty
 *                                ważności włączone: 1|0, kolektor od 1.16.0 nie pyta już /shelf/status), shelfv (wersja
 *                                danych dat ważności, pusto gdy wyłączone: kolektor od 1.16.0 pobiera /shelf/data tylko
 *                                po jej zmianie), check (co ile
 *                                minut kolektor na podstawce sprawdza serwer, od 1.16.0)
 * GET  /api/collector/printers → printers (wersja), count, printer.N.mac|name|model|pin (drukarki Bluetooth sklepu)
 * GET  /api/collector/catalog  → plik kartoteki spakowany zlib; nagłówki X-Catalog-Version, X-Catalog-Size, X-Catalog-Sha256
 * POST /api/collector/synced   version (formularz): kolektor zapisał dane tej wersji
 * POST /api/collector/log      log (formularz): dziennik kolektora do sprawdzenia zdalnie
 * POST /api/collector/lists   id, started, name, output (1-6 protokół, order, inventory; opcjonalnie), lines: lista;
 *                             ta sama drugi raz jest pomijana, z output od razu plik do kolejki plików sklepu → output=ok|opis
 * POST /api/collector/promotions id, started, start, macro (1 = ustaw makrem), lines: promocje → macro=ok|opis
 * GET  /api/collector/program  → version, files i przy każdym pliku .size i .sha256 (nowa wersja programu)
 * GET  /api/collector/program/{plik}?version=  plik tej wersji (409, gdy serwer ma już inną)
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

    public CollectorApiController(StoreCollectorService collectors, CollectorCatalogService catalog,
            CollectorProgram program, CollectorListService lists, CollectorPromotionService promotions,
            StorePrinterService printers, CollectorLogService logs, CollectorFileService files,
            CollectorNightSyncService nights, ShelfCollectorService shelf, ProtocolMacroService protocolMacros) {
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
        values.put("night", nights.forCollector(collector.storeId()));
        String shelfVersion = shelf.dataVersion(collector);
        values.put("shelf", shelfVersion.isEmpty() ? "0" : "1");
        values.put("shelfv", shelfVersion);
        values.put("check", String.valueOf(CHECK_MINUTES));
        program.version().ifPresent(latest -> values.put("program", latest));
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
            @RequestParam(required = false) String print, @RequestParam String lines) {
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
        lists.receive(collector, id, started, name, lines);
        Map<String, String> values = describe(collector);
        if (protocol != null || file != null) {
            // Lista jest już przyjęta: błąd pliku (np. protokół wyłączony w sklepie) nie może cofnąć wysyłki, bo kolektor
            // ponawiałby ją bez końca; dostaje opis, a plik da się zrobić w Danych z kolektorów.
            String outcome;
            String protocolFile = null;
            try {
                if (protocol != null) {
                    protocolFile = lists.protocolFromCollector(collector, id, protocol);
                } else {
                    files.fromCollector(collector, id, file);
                }
                outcome = "ok";
            } catch (ApiException e) {
                outcome = e.getMessage();
            }
            values.put("output", outcome.replaceAll("\\s+", " "));
            // Kolektor od 1.17.0: protokół od razu w Mercalys na komputerze sklepu, `print` = liczba kopii (0 = bez
            // wydruku). Powtórzona wysyłka (plik już był) nie zleca drugiego makra.
            if (protocolFile != null && print != null && !print.isBlank()) {
                values.put("macro", protocolMacro(collector, protocolFile, print));
            }
        }
        return text(values);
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
        values.put("version", program.version()
                .orElseThrow(() -> ApiException.notFound("Nie ma programu do pobrania")));
        values.put("files", String.join(",", program.files().keySet()));
        program.files().forEach((name, file) -> {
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
        if (!program.version().filter(version::equals).isPresent()) {
            throw ApiException.conflict("Jest już inna wersja programu");
        }
        CollectorProgram.ProgramFile file = program.files().get(name);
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
