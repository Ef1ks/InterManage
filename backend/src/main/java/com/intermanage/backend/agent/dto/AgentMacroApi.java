package com.intermanage.backend.agent.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import com.intermanage.backend.importguide.entity.ImportReportKind;

/** Makra na komputerach sklepu: żądania i odpowiedzi agenta i przeglądarki. */
public final class AgentMacroApi {

    private AgentMacroApi() {
    }

    // --- Agent ---

    /** Stan komputera przy czekaniu na makra. */
    public record Poll(Integer idleSeconds, Boolean locked, Boolean playerRunning, Boolean busy,
            @Size(max = 20) String playerVersion) {
    }

    /**
     * Czekanie na makro (od agenta 1.9.0): stan komputera, {@code handled} = makro, które agent już odlicza albo
     * wykonuje, {@code timeout} w sekundach. Pomoc zdalna (agent od 1.16.0, {@code AgentRemoteHelp}): {@code anydeskId}
     * z konfiguracji AnyDeska, {@code anydeskReady} = AutoJob od 0.91 działa i uruchomi AnyDeska,
     * {@code remoteHelpHandled} = ostatnia wykonana prośba o uruchomienie.
     */
    public record Wait(Integer idleSeconds, Boolean locked, Boolean playerRunning, Boolean busy,
            @Size(max = 20) String playerVersion, UUID handled, Integer timeout, @Size(max = 20) String anydeskId,
            Boolean anydeskReady, UUID remoteHelpHandled) {

        public Wait(Integer idleSeconds, Boolean locked, Boolean playerRunning, Boolean busy, String playerVersion,
                UUID handled, Integer timeout) {
            this(idleSeconds, locked, playerRunning, busy, playerVersion, handled, timeout, null, null, null);
        }

        public Poll state() {
            return new Poll(idleSeconds, locked, playerRunning, busy, playerVersion);
        }
    }

    /**
     * Stan komputera (agent od 1.18.0, {@code POST /api/store-agent/machine-state}): zgłaszany tylko przy zmianie i po
     * każdym połączeniu strumienia, a ważny, dopóki strumień agenta działa. Pola jak w {@link Wait}.
     */
    public record MachineState(Integer idleSeconds, Boolean locked, Boolean playerRunning, Boolean busy,
            @Size(max = 20) String playerVersion, @Size(max = 20) String anydeskId, Boolean anydeskReady,
            UUID remoteHelpHandled) {

        public Poll state() {
            return new Poll(idleSeconds, locked, playerRunning, busy, playerVersion);
        }
    }

    /**
     * Makro zaproponowane temu komputerowi albo {@code null}. {@code dataUpdate}: dzisiejsze dane sklepu są kompletne
     * (tylko w odpowiedzi bez makra; agent od 1.15.0 pokazuje raz dziennie powiadomienie). {@code remoteHelp}: prośba
     * o uruchomienie AnyDeska (agent od 1.16.0 odsyła ją potem jako {@code remoteHelpHandled}).
     */
    public record PollResponse(Offer offer, AgentApi.DataUpdate dataUpdate, UUID remoteHelp) {

        public PollResponse(Offer offer) {
            this(offer, null, null);
        }

        public PollResponse(Offer offer, AgentApi.DataUpdate dataUpdate) {
            this(offer, dataUpdate, null);
        }
    }

    /**
     * {@code holdOnInput}: ruch myszy albo klawiatury zaczyna odliczanie od nowa (agent od 1.11.0). {@code ignoreLock}: makro
     * rusza też przy zablokowanym ekranie (powolny komputer, agent od 1.23.0).
     */
    public record Offer(UUID id, String title, String requestedBy, int countdownSeconds, boolean holdOnInput,
            boolean ignoreLock) {
    }

    /**
     * Treść makra po odliczaniu; {@code openLine}: pierwsze polecenie, do którego agent dokłada hasło Mercalys;
     * {@code requiredFiles}: pliki, które przed startem muszą leżeć w folderze (sprawdza agent od 1.10.0).
     */
    public record Start(String macro, String openLine, String kind, boolean collectsCodes, int timeoutMinutes,
            List<Upload> uploads, List<String> requiredFiles) {
    }

    /** Plik zapisany przez makro, który agent wysyła po nim ({@code POST .../macro-jobs/{id}/files}). */
    public record Upload(String key, String path) {
    }

    public record Decline(@Size(max = 500) String reason) {
    }

    public record Finish(@NotNull Boolean ok, @Size(max = 4000) String message, @Size(max = 5000) List<String> codes) {
    }

    // --- Przeglądarka ---

    public record Computer(UUID id, String name, String machineName, boolean online, boolean available, boolean free,
            Integer idleSeconds, String reason) {
    }

    public record Itm8CollectRequest(@NotNull UUID deliveryId, UUID agentId) {
    }

    public record Itm8ApplyRequest(@NotNull UUID deliveryId, @NotNull @Size(min = 1, max = 2000) List<String> codes,
            UUID agentId) {
    }

    /** Kody PLU dla nowych kodów 24: sekcja wagi, format etykiety, typ PLU, termin spożycia w dniach (opcjonalny). */
    public record PluCodesRequest(
            @NotNull @Size(min = 1, max = 200, message = "Zaznacz od 1 do 200 artykułów") @Valid
            List<@NotNull EanDeposit> items,
            @NotNull @Pattern(regexp = "[12]", message = "Sekcja wagi to 1 albo 2") String section,
            @NotNull @Pattern(regexp = "\\d{1,2}", message = "Format etykiety to 1-2 cyfry") String labelFormat,
            @NotNull @Pattern(regexp = "[12]", message = "Typ PLU to 1 albo 2") String pluType,
            @Min(value = 1, message = "Termin spożycia: co najmniej 1 dzień") @Max(999) Integer shelfLifeDays,
            UUID agentId) {
    }

    /** Same kaucje: każdy artykuł z kodem z listy opakowań zwrotnych. */
    public record DepositsRequest(
            @NotNull @Size(min = 1, max = 500, message = "Zaznacz od 1 do 500 artykułów") @Valid
            List<@NotNull EanDeposit> items, UUID agentId) {

        @AssertTrue(message = "Wybierz kaucję dla zaznaczonych artykułów")
        public boolean isEachDepositSet() {
            return items == null || items.stream().allMatch(item -> item == null || item.deposit() != null);
        }
    }

    /** Przeniesienie stanów z tabeli: ilość na minusie schodzi ze stanu, na plusie na niego wchodzi. */
    public record StockTransferRequest(
            @NotNull @Size(min = 2, max = 300, message = "Przeniesienie ma od 2 do 300 pozycji") @Valid
            List<@NotNull StockTransferItem> items, UUID agentId) {
    }

    public record StockTransferItem(
            @NotNull @Pattern(regexp = "\\d{1,13}", message = "Nieprawidłowy EAN") String ean,
            @NotNull BigDecimal quantity) {
    }

    /** EAN (tylko cyfry: idzie do linii makra) i kod kaucji ({@code null} = bez kaucji). */
    public record EanDeposit(
            @NotNull @Pattern(regexp = "\\d{8,14}", message = "Nieprawidłowy EAN") String ean,
            @Min(1) @Max(999) Short deposit) {
    }

    /** Ceny promocji z plików .PRO, które strona zapisała w folderze sklepu. */
    public record ProImportRequest(@NotNull @Size(min = 1, max = 20, message = "Wybierz od 1 do 20 plików") @Valid
    List<@NotNull ProImportFile> files, UUID agentId) {
    }

    /**
     * Promocje z Ustaw promocje (tryb makra): kod operacji losuje strona, {@code start} pusty albo przed dziś = dziś.
     */
    public record PromoEntryRequest(
            @NotNull @Pattern(regexp = "\\d{1,10}", message = "Kod operacji to od 1 do 10 cyfr") String code,
            LocalDate start,
            @NotNull @Size(min = 1, max = 500, message = "Dodaj od 1 do 500 artykułów") @Valid
            List<@NotNull PromoEntryItem> items, UUID agentId) {
    }

    /** Artykuł promocji: EAN, cena promocji, koniec i kod stawki VAT w Mercalys (1, 2, 6; pusty = nieznany). */
    public record PromoEntryItem(
            @NotNull @Pattern(regexp = "\\d{8,14}", message = "Nieprawidłowy EAN") String ean,
            @NotNull @DecimalMin(value = "0.01", message = "Cena promocji musi być większa od zera")
            @Digits(integer = 6, fraction = 2, message = "Nieprawidłowa cena promocji") BigDecimal price,
            @NotNull LocalDate dateTo,
            @Pattern(regexp = "[126]", message = "Nieprawidłowy kod stawki VAT") String vatCode) {
    }

    /**
     * Plik cen promocji. Nazwa i ścieżka idą do linii makra, więc bez {@code |} i końców linii (dołożyłyby polecenia).
     */
    public record ProImportFile(
            @NotNull @Pattern(regexp = "\\d{1,10}", message = "Kod taryfy to od 1 do 10 cyfr") String code,
            @NotNull @Pattern(regexp = "[^|\r\n]{1,60}", message = "Nieprawidłowa nazwa pliku") String name,
            @NotNull LocalDate dateFrom, @NotNull LocalDate dateTo,
            @NotNull @Pattern(regexp = "[^|\r\n]{1,260}", message = "Nieprawidłowa ścieżka pliku") String path) {

        @AssertTrue(message = "Koniec promocji przed początkiem")
        public boolean isPeriodValid() {
            return dateFrom == null || dateTo == null || !dateTo.isBefore(dateFrom);
        }
    }

    /** Kody MEA z listy „Do wpisania” sklepu. */
    public record MeaCodesRequest(@NotNull @Size(min = 1, max = 200, message = "Zaznacz od 1 do 200 kodów MEA")
    List<@NotNull String> codes, UUID agentId) {
    }

    /**
     * Faktury z kolejki zamknięć, już zatwierdzone na stronie ({@code confirmed}), bo zamknięcia nie da się cofnąć;
     * {@code print} = bony do drukarki domyślnej komputera sklepu.
     */
    public record InvoiceCloseRequest(@NotNull @Size(min = 1, max = 200, message = "Zaznacz od 1 do 200 faktur")
    List<@NotNull UUID> ids, boolean print, boolean confirmed, UUID agentId) {
    }

    /**
     * Korekta bonu z okna makra korekty, zatwierdzona na stronie ({@code confirmed}), bo zakończenia protokołu nie da
     * się cofnąć. {@code invoiceId}: faktura korygująca z KSeF (pusta przy korekcie bonu bez faktury),
     * {@code protocolType}: 7, 8, 9 albo 10 (zwrot do dostawcy z bonu starszego niż półtora roku, wtedy z
     * {@code supplierCode} i ilościami zwracanymi), {@code print}: PDF korekty do drukarki domyślnej komputera sklepu.
     */
    public record CorrectionRequest(UUID invoiceId, @NotNull String protocolType, boolean print, boolean confirmed,
            @NotNull @Size(min = 1, max = 300, message = "Korekta ma od 1 do 300 pozycji")
            List<@NotNull @Valid CorrectionItem> items, UUID agentId, String supplierCode) {
    }

    /**
     * Protokół z pliku PROTO zapisanego przed chwilą w folderze protokołów: {@code copies} = liczba kopii wydruku
     * (0 = bez wydruku).
     */
    public record ProtocolRequest(@NotNull @Size(max = 120) String fileName, int copies, UUID agentId) {
    }

    /** Pozycja korekty: bon, kod artykułu (ITM8 z bonu albo EAN), ilość i cena po korekcie. */
    public record CorrectionItem(@NotNull String bonNumber, @NotNull String code, @NotNull BigDecimal quantity,
            @NotNull BigDecimal price, boolean waitForPrice) {
    }

    /**
     * Aktualizacja danych z Mercalys: wszystkie raporty z makra, tylko te, których dziś nie wgrano, albo wybrane
     * na stronie ({@code kinds}).
     */
    public enum DataUpdateMode {
        ALL,
        MISSING,
        SELECTED
    }

    /**
     * {@code kinds}: tylko przy {@link DataUpdateMode#SELECTED}, raporty z makra zaznaczone w oknie. {@code jobId}:
     * tylko przy {@link DataUpdateMode#MISSING}, nieudana aktualizacja do dokończenia (jej raporty niewgrane od
     * zlecenia, choćby były już dziś wgrane wcześniej); bez niego wszystkie niewgrane dziś.
     */
    public record DataUpdateRequest(@NotNull DataUpdateMode mode, List<@NotNull ImportReportKind> kinds,
            UUID agentId, UUID jobId) {
    }

    /** Bon dostawy z bazy („Wprowadź dostawę” i „Zatwierdź”). */
    public record BaseDeliveryRequest(@NotNull UUID deliveryId, UUID agentId) {
    }

    /** {@code expected}: plik nowych artykułów wczyta komputer sklepu, więc o nic nie pytamy. */
    public record ProductFileExpected(boolean expected) {
    }

    /**
     * Zlecenie makra. {@code queuePosition}: miejsce w kolejce sklepu (1 = następne), tylko przy {@code QUEUED};
     * {@code waitReason}: dlaczego jeszcze czeka. {@code stepsTotal}: kroki makra (0 = bez kroków),
     * {@code stepsDone}: skończone przed błędem (puste = nie wiadomo), {@code resumable}: da się wznowić od kroku
     * {@code stepsDone + 1}.
     */
    public record Job(UUID id, String kind, String title, String status, String computer, String requestedBy,
            Instant createdAt, Instant offeredAt, Instant startedAt, Instant finishedAt, int countdownSeconds,
            List<String> declined, String message, List<String> codes, int itemCount, String reference,
            Integer queuePosition, String waitReason, int stepsTotal, Integer stepsDone, boolean resumable) {
    }

    /**
     * Oczekujące etykiety i ceny na kasy co godzinę: włączone w Funkcjach agenta, trwa, następny start automatu
     * ({@code null}, gdy wyłączone), wstrzymane do jutra po błędach, wynik i koniec ostatniego makra.
     */
    public record PendingLabelsStatus(boolean enabled, boolean running, Instant nextAt, boolean pausedToday,
            String lastStatus, Instant lastFinishedAt) {
    }

    /** Co robią komputery sklepu: trwające i ostatnie makra (od najnowszego) i trwająca aktualizacja danych. */
    public record Activity(List<Job> jobs, Update update, WaitingFiles waitingFiles, SupplierOrigin supplierOrigin) {

        public Activity withWaitingFiles(WaitingFiles files) {
            return new Activity(jobs, update, files, supplierOrigin);
        }
    }

    /**
     * Pliki nowych artykułów zapisane przez agenta, które czekają na makro (np. na koniec trwającego makra sklepu). To
     * jeszcze nie zlecenie makra, więc nie ma go wśród {@code jobs}; {@code null} = nic nie czeka.
     */
    public record WaitingFiles(int count, Instant since, String requestedBy, List<String> fileNames) {
    }

    /**
     * Makro nowych artykułów stanęło i dostawcy bazy ({@code suppliers}) mogą mieć jeszcze Pochodz. 2: inne makra sklepu
     * czekają. {@code restoring}: makro przywracające czeka albo działa; {@code null} = nic nie jest wstrzymane.
     */
    public record SupplierOrigin(List<String> suppliers, Instant since, boolean restoring) {
    }

    public record Update(String computer, Instant startedAt) {
    }
}
