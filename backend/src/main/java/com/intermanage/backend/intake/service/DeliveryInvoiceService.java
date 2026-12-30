package com.intermanage.backend.intake.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.component.Nip;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.intake.dto.InvoiceCandidate;
import com.intermanage.backend.intake.entity.Delivery;
import com.intermanage.backend.intake.entity.EntryState;
import com.intermanage.backend.intake.entity.IntakeStoreSettings;
import com.intermanage.backend.intake.mapper.DeliveryMapper;
import com.intermanage.backend.intake.repository.DeliveryRepository;
import com.intermanage.backend.intake.repository.IntakeStoreSettingsRepository;
import com.intermanage.backend.ksef.component.KsefInvoiceReader;
import com.intermanage.backend.ksef.dto.KsefInvoiceSummary;
import com.intermanage.backend.ksef.entity.KsefBaseSupplierCode;
import com.intermanage.backend.ksef.entity.KsefConnection;
import com.intermanage.backend.ksef.entity.KsefInvoice;
import com.intermanage.backend.ksef.repository.KsefBaseSupplierCodeRepository;
import com.intermanage.backend.ksef.repository.KsefConnectionRepository;
import com.intermanage.backend.ksef.repository.KsefInvoiceRepository;
import com.intermanage.backend.ksef.repository.KsefInvoiceSearch;
import com.intermanage.backend.ksef.repository.KsefInvoiceXmlRepository;
import com.intermanage.backend.ksef.service.KsefInvoiceService;
import com.intermanage.backend.push.service.PushService;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.repository.SupplierRepository;

/**
 * Krok 2 przyjęcia dostaw: potwierdzona dostawa dostaje fakturę KSeF sprzedawcy (po NIP-ie dostawcy, numerze
 * dokumentu i dacie), dostawa z rozbieżnością „korekta” jeszcze korektę tej faktury. Faktura należy do jednej
 * dostawy; już wprowadzona w sklepie (przyjęcie PZ) blokuje drugie wprowadzenie. Niewprowadzona dostawa po
 * {@code sla_hours} daje powiadomienie osobom z {@code DELIVERY_INTAKE:EDIT} w sklepie.
 */
@Service
public class DeliveryInvoiceService {

    /** Jak daleko wstecz automat szuka faktur dla dostaw i pilnuje SLA. */
    static final Duration LOOKBACK = Duration.ofDays(21);
    /** Faktura bywa wystawiona kilka dni przed dostawą albo po niej. */
    private static final int DAYS_BEFORE = 10;
    private static final int DAYS_AFTER = 5;
    /** Faktura z dokładnie tym numerem (faktury albo WZ) - do tylu dni po dacie dokumentu. */
    private static final int NUMBER_DAYS_AFTER = 31;
    /** Bez numeru dokumentu: jedyna faktura sprzedawcy w tylu dniach od dostawy. */
    private static final int DAYS_CLOSE = 2;
    /** Data dokumentu dalej od dnia zgłoszenia dostawy jest źle odczytana, liczy się dzień zgłoszenia. */
    private static final int DOCUMENT_DAYS_BEFORE = 60;
    private static final int DOCUMENT_DAYS_AFTER = 7;
    /** Tyle znaków numeru faktury dostawcy podaje refaktura bazy ({@code DDDNrFaDostawcy}). */
    private static final int BASE_INVOICE_CUT = 10;
    /** Okno ręcznego przypięcia: tyle faktur bez szukania i tyle wyników wyszukiwarki. */
    private static final int MANUAL_LIST = 60;
    private static final int MANUAL_SEARCH = 100;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("d.MM HH:mm");
    private static final Pattern DIGITS = Pattern.compile("\\d+");
    private static final Pattern DATE_SUFFIX =
            Pattern.compile("\\s*\\(\\d{4}-\\d{2}-\\d{2}\\)\\s*$");
    /** Oznaczenie rodzaju faktury przed numerem: „FS ”, „FV/”, „F-”. */
    private static final Pattern LETTERS_FIRST = Pattern.compile("^\\s*[A-Za-z]{1,4}[^A-Za-z0-9]*(?=\\d)");
    private static final Pattern PREFIX = Pattern.compile("^\\s*\\([A-Za-z]{1,3}\\)\\s*");

    private final DeliveryRepository deliveries;
    private final KsefInvoiceRepository invoices;
    private final KsefConnectionRepository connections;
    private final KsefBaseSupplierCodeRepository baseSupplierCodes;
    private final KsefInvoiceService ksefInvoices;
    private final KsefInvoiceXmlRepository xmlFiles;
    private final KsefInvoiceReader reader;
    private final DeliveryProgressService progress;
    private final IntakeStoreSettingsRepository storeSettings;
    private final StoreRepository stores;
    private final SupplierRepository suppliers;
    private final AppUserRepository users;
    private final PushService push;
    private final DeliveryMapper mapper;
    private final TransactionTemplate transaction;

    public DeliveryInvoiceService(DeliveryRepository deliveries, KsefInvoiceRepository invoices,
            KsefConnectionRepository connections, KsefBaseSupplierCodeRepository baseSupplierCodes,
            KsefInvoiceService ksefInvoices, KsefInvoiceXmlRepository xmlFiles, KsefInvoiceReader reader,
            DeliveryProgressService progress, IntakeStoreSettingsRepository storeSettings,
            StoreRepository stores, SupplierRepository suppliers, AppUserRepository users, PushService push, DeliveryMapper mapper, TransactionTemplate transaction) {
        this.deliveries = deliveries;
        this.invoices = invoices;
        this.connections = connections;
        this.baseSupplierCodes = baseSupplierCodes;
        this.ksefInvoices = ksefInvoices;
        this.xmlFiles = xmlFiles;
        this.reader = reader;
        this.progress = progress;
        this.storeSettings = storeSettings;
        this.stores = stores;
        this.suppliers = suppliers;
        this.users = users;
        this.push = push;
        this.mapper = mapper;
        this.transaction = transaction;
    }

    /**
     * Dopasowanie numerem i datą jednej dostawy we własnej transakcji (po potwierdzeniu, zanim zapyta AI, patrz
     * {@link DeliveryInvoiceAiService#afterConfirmed}).
     */
    public void matchOne(UUID deliveryId) {
        transaction.executeWithoutResult(status -> deliveries.findById(deliveryId).ifPresent(this::match));
    }

    /** Wszystkie potwierdzone dostawy bez faktury i bez korekty; zwraca liczbę dopasowanych. */
    @Transactional
    public int matchAll() {
        Instant from = Instant.now().minus(LOOKBACK);
        int matched = 0;
        for (Delivery delivery : deliveries.findWithoutInvoice(from)) {
            if (match(delivery)) {
                matched++;
            }
        }
        for (Delivery delivery : deliveries.findWaitingForCorrection(from)) {
            if (matchCorrection(delivery)) {
                matched++;
            }
        }
        enterShared(deliveries.findWithoutInvoice(from));
        return matched;
    }

    /**
     * Dostawa z WZ na fakturze innej, już wprowadzonej dostawy weszła razem z nią, więc też jest wprowadzona. Z
     * rozbieżnością ilości albo z samymi cyframi w numerze (bywają numerem innej faktury) czeka na człowieka.
     */
    private void enterShared(List<Delivery> waiting) {
        Map<UUID, List<Delivery>> byStore = waiting.stream()
                .filter(delivery -> delivery.getEntryState() == null && delivery.isQuantitiesMatch()
                        && DeliveryProgressService.certainNote(delivery))
                .collect(Collectors.groupingBy(Delivery::getStoreId));
        byStore.forEach((storeId, ofStore) -> {
            Map<UUID, Delivery> shared = progress.sharedInvoices(storeId, ofStore);
            for (Delivery delivery : ofStore) {
                Delivery other = shared.get(delivery.getId());
                if (other != null && other.getEntryState() == EntryState.ENTERED) {
                    delivery.entered();
                }
            }
        });
    }

    /**
     * Faktura dostawy: najpierw ta z numerem dokumentu z telefonu (numer faktury albo WZ na fakturze), a bez niego
     * jedyna wolna faktura sprzedawcy w {@value #DAYS_CLOSE} dniach od dostawy, tylko gdy dostawa jest jedyną otwartą
     * od tego sprzedawcy (patrz {@link #byDateAllowed}). Inaczej czeka na ręczne przypięcie.
     */
    boolean match(Delivery delivery) {
        if (delivery.getKsefInvoiceId() != null || delivery.isCancelled() || !delivery.isForEntry()
                || delivery.getEntryState() == EntryState.ENTERED) {
            return false;
        }
        String companyNip = companyNip(delivery.getStoreId());
        fixSupplier(delivery, companyNip);
        String sellerNip = sellerNip(delivery);
        if (companyNip == null || sellerNip == null) {
            return false;
        }
        LocalDate day = day(delivery);
        List<KsefInvoice> found = ofSeller(delivery.getStoreId(), companyNip, sellerNip, day.minusDays(DAYS_BEFORE),
                day.plusDays(DAYS_AFTER)).stream().filter(invoice -> !invoice.isCorrection()).toList();
        Set<UUID> taken = taken(found);
        List<KsefInvoice> free = found.stream().filter(invoice -> !taken.contains(invoice.getId())).toList();
        String number = delivery.getDocumentNumber();
        KsefInvoice chosen = free.stream().filter(invoice -> invoiceNumberMatches(invoice, number))
                .findFirst().orElse(null);
        if (chosen == null) {
            // Same cyfry to numer faktury bez „FS” albo numer WZ. U sprzedawcy, który numeruje je równolegle
            // (2026-12-11, Berthold: FS 90 za WZ 89, FS 91 za WZ 90), numer pasujący do obu zostaje dla AI i człowieka.
            List<KsefInvoice> bare = free.stream().filter(invoice -> bareNumberMatches(invoice, number))
                    .filter(invoice -> Math.abs(invoice.getIssueDate().toEpochDay() - day.toEpochDay()) <= DAYS_CLOSE)
                    .toList();
            if (bare.isEmpty()) {
                chosen = free.stream().filter(invoice -> noteMatches(invoice, number)).findFirst().orElse(null);
            } else if (bare.size() == 1 && found.stream().noneMatch(invoice -> noteMatches(invoice, number))) {
                chosen = bare.getFirst();
            } else {
                return false;
            }
        }
        if (chosen == null && hasNumber(number)) {
            // Faktura zbiorcza bywa wystawiona tygodnie po WZ (2026-12-14: WZ z 2.12, faktura z 12.12). Dokładny numer
            // jest pewny, więc szuka go dalej niż dopasowanie po dacie.
            List<KsefInvoice> later = ofSeller(delivery.getStoreId(), companyNip, sellerNip,
                    day.plusDays(DAYS_AFTER + 1), day.plusDays(NUMBER_DAYS_AFTER)).stream()
                    .filter(invoice -> !invoice.isCorrection()).toList();
            Set<UUID> takenLater = taken(later);
            chosen = later.stream().filter(invoice -> !takenLater.contains(invoice.getId()))
                    .filter(invoice -> exactNumberMatches(invoice, number)).findFirst().orElse(null);
        }
        if (chosen == null) {
            // Skrócony numer („31042” zamiast „IFSYH2600031042”) tylko wtedy, gdy pasuje do jednej faktury.
            List<KsefInvoice> shortened = free.stream().filter(invoice -> shortNumberMatches(invoice, number)).toList();
            if (shortened.size() == 1) {
                chosen = shortened.getFirst();
            }
        }
        if (chosen == null && !progress.reportedAgain(delivery) && byDateAllowed(delivery, sellerNip, found, day)) {
            boolean withNumber = hasNumber(delivery.getDocumentNumber());
            List<KsefInvoice> close = free.stream()
                    .filter(invoice -> Math.abs(invoice.getIssueDate().toEpochDay() - day.toEpochDay()) <= DAYS_CLOSE)
                    // Faktura z innymi numerami WZ jest za inną dostawę.
                    .filter(invoice -> !withNumber || invoice.getDeliveryNotes().isEmpty())
                    // Refaktura bazy nie ma numeru WZ, a baza fakturuje każdą WZ dostawcy osobno (2026-12-19, ARTEK:
                    // WZ 14755 dostała refakturę za inną WZ z dnia wcześniej): tylko numerem, przez AI albo ręcznie.
                    .filter(invoice -> !rebilledByBase(invoice, sellerNip))
                    .toList();
            if (close.size() == 1) {
                chosen = close.getFirst();
            }
        }
        if (chosen == null) {
            return false;
        }
        delivery.invoice(chosen.getId(), null);
        if (DeliveryProgressService.needsCorrection(delivery)) {
            matchCorrection(delivery);
        }
        return true;
    }

    /**
     * Dostawa spoza listy bez poprawnego NIP-u nie znajdzie żadnej faktury, więc najpierw ustalamy dostawcę: NIP źle
     * odczytany w jednej cyfrze (2026-12-16, Zoo-Centrum: 7511994624 zamiast 7811994624), potem jedyny dostawca z listy
     * o tej nazwie (2026-12-10, Mlekovita bez NIP-u, na liście słowa w innej kolejności), na końcu jedyny sprzedawca o
     * tej nazwie z faktur KSeF firmy z tych dni.
     */
    private void fixSupplier(Delivery delivery, String companyNip) {
        if (delivery.getSupplier() != null || Nip.isValid(nip(delivery.getSupplierNip()))) {
            return;
        }
        UUID storeId = delivery.getStoreId();
        String name = delivery.getSupplierName();
        Supplier supplier = suppliers.findByMisreadNip(storeId, nip(delivery.getSupplierNip())).stream().findFirst()
                .orElse(null);
        if (supplier == null) {
            List<Supplier> byName = suppliers.findByStore(storeId).stream()
                    .filter(other -> SupplierNames.same(other.getName(), name)).toList();
            supplier = byName.size() == 1 ? byName.getFirst() : null;
        }
        if (supplier != null) {
            delivery.supplier(supplier, null, null, true);
            return;
        }
        if (companyNip == null) {
            return;
        }
        LocalDate day = day(delivery);
        List<String> sellers = invoices.findSellers(companyNip, day.minusDays(DAYS_BEFORE),
                        day.plusDays(NUMBER_DAYS_AFTER)).stream()
                .filter(seller -> SupplierNames.same(seller.getName(), name))
                .map(KsefInvoiceRepository.Seller::getNip).distinct().toList();
        if (sellers.size() == 1) {
            suppliers.findByNip(storeId, sellers.getFirst()).stream().findFirst().ifPresentOrElse(
                    listed -> delivery.supplier(listed, null, null, true),
                    () -> delivery.supplier(null, name, sellers.getFirst(), false));
        }
    }

    /**
     * Dostawa zgłoszona drugi raz, jej WZ jest na pewno na fakturze innej dostawy albo weszła razem z nią: nie ma o co
     * pytać AI.
     */
    boolean onInvoiceOfOther(Delivery delivery) {
        return delivery.getEntryState() == EntryState.ENTERED || progress.reportedAgain(delivery)
                || DeliveryProgressService.certainNote(delivery)
                && !progress.sharedInvoices(delivery.getStoreId(), List.of(delivery)).isEmpty();
    }

    /** Korekta faktury dostawy (pierwsza wolna, najstarsza). */
    boolean matchCorrection(Delivery delivery) {
        if (delivery.getKsefInvoiceId() == null || delivery.getCorrectionInvoiceId() != null) {
            return false;
        }
        KsefInvoice invoice = invoices.findById(delivery.getKsefInvoiceId()).orElse(null);
        if (invoice == null) {
            return false;
        }
        List<KsefInvoice> corrections = invoices.findCorrectionsOf(invoice.getNip(), List.of(invoice.getKsefNumber()),
                List.of(invoice.getInvoiceNumber().toUpperCase(Locale.ROOT)));
        Set<UUID> taken = taken(corrections);
        KsefInvoice chosen = corrections.stream().filter(correction -> !taken.contains(correction.getId()))
                .min(Comparator.comparing(KsefInvoice::getIssueDate)).orElse(null);
        if (chosen == null) {
            return false;
        }
        delivery.correction(chosen.getId());
        return true;
    }

    /**
     * Faktury do ręcznego przypięcia: z {@code query} wyszukiwarka faktur sklepu (numer, sprzedawca, NIP) bez
     * ograniczenia dat, bo data dokumentu bywa źle odczytana albo faktura przychodzi dużo później; bez niego
     * faktury sprzedawcy dostawy z całej historii, {@link #MANUAL_LIST} najbliższych dnia dostawy.
     */
    @Transactional(readOnly = true)
    public List<InvoiceCandidate> candidates(UUID storeId, UUID deliveryId, String query) {
        Delivery delivery = load(storeId, deliveryId);
        List<KsefInvoice> found;
        LocalDate day = day(delivery);
        if (query != null && !query.isBlank()) {
            List<UUID> ids = ksefInvoices.ids(storeId, new KsefInvoiceSearch.Filter(query.strip(),
                    null, null, KsefInvoiceSearch.Entered.ALL, KsefInvoiceSearch.Kind.ALL,
                    null, true), null, MANUAL_SEARCH);
            Map<UUID, KsefInvoice> byId = invoices.findAllById(ids).stream()
                    .collect(Collectors.toMap(KsefInvoice::getId, invoice -> invoice));
            found = ids.stream().map(byId::get).filter(invoice -> invoice != null).toList();
        } else {
            String companyNip = companyNip(storeId);
            String sellerNip = sellerNip(delivery);
            found = companyNip == null || sellerNip == null ? List.of()
                    : Stream.concat(lateRebilled(storeId, companyNip, sellerNip, day, 0).stream(),
                            closestOfSeller(storeId, companyNip, sellerNip, day).stream()).distinct().toList();
        }
        Map<UUID, LocalDate> takenBy = new HashMap<>();
        if (!found.isEmpty()) {
            deliveries.findByInvoices(found.stream().map(KsefInvoice::getId).toList()).stream()
                    .filter(other -> !other.getId().equals(deliveryId))
                    .forEach(other -> {
                        LocalDate date = other.getCreatedAt().atZone(StoreTime.ZONE).toLocalDate();
                        if (other.getKsefInvoiceId() != null) {
                            takenBy.put(other.getKsefInvoiceId(), date);
                        }
                        if (other.getCorrectionInvoiceId() != null) {
                            takenBy.put(other.getCorrectionInvoiceId(), date);
                        }
                    });
        }
        Set<UUID> entered = progress.entered(storeId, found.stream().map(KsefInvoice::getId).toList());
        Map<UUID, KsefInvoiceSummary> summaries = ksefInvoices
                .summariesOf(storeId, found.stream().map(KsefInvoice::getId).toList()).stream()
                .collect(Collectors.toMap(KsefInvoiceSummary::id, summary -> summary));
        Map<UUID, KsefInvoiceService.BuyerStore> buyers = ksefInvoices.buyerStores(storeId, found);
        return found.stream()
                .map(invoice -> {
                    KsefInvoiceService.BuyerStore buyer = buyers.get(invoice.getId());
                    return mapper.toCandidate(invoice, numberMatches(invoice, delivery.getDocumentNumber()),
                            takenBy.get(invoice.getId()), entered.contains(invoice.getId()), supplyDate(invoice),
                            buyer == null ? null : buyer.label(), buyer != null && !buyer.id().equals(storeId),
                            summaries.get(invoice.getId()));
                })
                // Refaktura bazy przychodzi kilka dni po dostawie, więc bliżej jest ta z datą dostawy z WZ.
                .sorted(Comparator.comparing(InvoiceCandidate::numberMatches).reversed()
                        .thenComparing(InvoiceCandidate::otherStore)
                        .thenComparing(candidate -> daysFrom(day, candidate.supplyDate() != null
                                ? candidate.supplyDate() : candidate.issueDate())))
                .toList();
    }

    /**
     * Ręczne przypięcie faktury albo korekty ({@code invoiceId} korekty idzie do pola korekty); pusty odpina fakturę.
     * Faktura innej dostawy daje 409. Zmiana faktury kasuje podgląd zmian, a dostawy w trakcie zapisu nie da się zmienić.
     */
    @Transactional
    public void link(UUID storeId, UUID deliveryId, UUID invoiceId, AppUserPrincipal principal) {
        Delivery delivery = load(storeId, deliveryId);
        EntryState state = delivery.getEntryState();
        if (state == EntryState.SAVING || state == EntryState.CLOSING || state == EntryState.ENTERED) {
            throw ApiException.conflict("Dostawa jest już wprowadzana. Faktury nie da się zmienić");
        }
        if (invoiceId == null) {
            delivery.invoice(null, principal.getId());
            delivery.resetEntry();
            return;
        }
        ksefInvoices.summary(storeId, invoiceId);
        KsefInvoice invoice = invoices.findById(invoiceId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono faktury"));
        deliveries.findByInvoices(List.of(invoiceId)).stream()
                .filter(other -> !other.getId().equals(deliveryId)).findFirst()
                .ifPresent(other -> {
                    throw ApiException.conflict("Ta faktura jest już przypięta do dostawy z "
                            + other.getCreatedAt().atZone(StoreTime.ZONE).format(TIME));
                });
        if (invoice.isCorrection()) {
            if (delivery.getKsefInvoiceId() == null) {
                throw ApiException.badRequest("Najpierw przypnij fakturę, potem jej korektę");
            }
            delivery.correction(invoiceId);
        } else {
            delivery.invoice(invoiceId, principal.getId());
            if (DeliveryProgressService.needsCorrection(delivery)) {
                matchCorrection(delivery);
            }
        }
        delivery.resetEntry();
    }

    /**
     * SLA: dostawy niewprowadzone po {@code sla_hours} od zgłoszenia, każda raz. Powiadomienie dostają konta z
     * {@code DELIVERY_INTAKE:EDIT} w sklepie (kilka dostaw sklepu w jednym powiadomieniu).
     */
    @Transactional
    public int notifyOverdue() {
        Instant now = Instant.now();
        List<Delivery> overdue = deliveries.findOverdue(now.minus(LOOKBACK), now.minus(Duration.ofHours(1)));
        Map<UUID, List<Delivery>> byStore = overdue.stream()
                .collect(Collectors.groupingBy(Delivery::getStoreId, LinkedHashMap::new, Collectors.toList()));
        int sent = 0;
        for (Map.Entry<UUID, List<Delivery>> entry : byStore.entrySet()) {
            int hours = storeSettings.findById(entry.getKey()).map(IntakeStoreSettings::getSlaHours)
                    .orElse(IntakeStoreSettings.DEFAULT_SLA_HOURS);
            Instant limit = now.minus(Duration.ofHours(hours));
            // Dostawa z WZ na fakturze innej dostawy nie czeka na nic swojego: pilnuje się tamtej.
            Set<UUID> shared = progress.sharedInvoices(entry.getKey(), entry.getValue()).keySet();
            List<Delivery> late = entry.getValue().stream().filter(d -> d.getCreatedAt().isBefore(limit))
                    .filter(d -> !shared.contains(d.getId())).toList();
            if (late.isEmpty()) {
                continue;
            }
            List<UUID> recipients = editors(entry.getKey());
            Store store = stores.findById(entry.getKey()).orElseThrow();
            List<String> lines = new ArrayList<>();
            for (Delivery delivery : late) {
                delivery.slaNotified();
                lines.add(name(delivery) + " (" + delivery.getCreatedAt().atZone(StoreTime.ZONE).format(TIME) + ")");
            }
            if (!recipients.isEmpty()) {
                push.notify(recipients, "Dostawy czekają ponad " + hours + " h · sklep " + store.getNumber(),
                        "Niewprowadzone: " + String.join(", ", lines.subList(0, Math.min(lines.size(), 5)))
                                + (lines.size() > 5 ? " i " + (lines.size() - 5) + " więcej" : ""),
                        Map.of("url", "/delivery-intake"));
                sent++;
            }
        }
        return sent;
    }

    /** Konta z {@code DELIVERY_INTAKE:EDIT} w sklepie (ranga w sklepie, właściciele). */
    public List<UUID> editors(UUID storeId) {
        List<UUID> result = new ArrayList<>();
        for (AppUser user : users.findActiveWithStoreAccess(storeId)) {
            if (AppUserPrincipal.from(user).forStore(storeId).has("DELIVERY_INTAKE:EDIT")) {
                result.add(user.getId());
            }
        }
        return result;
    }

    static String name(Delivery delivery) {
        if (delivery.getSupplier() != null) {
            return delivery.getSupplier().getName();
        }
        return delivery.getSupplierName() != null ? delivery.getSupplierName() : "dostawa bez dostawcy";
    }

    /** Faktury z listy, które ma już inna (nieanulowana) dostawa. */
    Set<UUID> taken(List<KsefInvoice> found) {
        if (found.isEmpty()) {
            return Set.of();
        }
        Set<UUID> ids = found.stream().map(KsefInvoice::getId).collect(Collectors.toSet());
        return deliveries.findByInvoices(ids).stream()
                .flatMap(d -> java.util.stream.Stream.of(d.getKsefInvoiceId(), d.getCorrectionInvoiceId()))
                .filter(ids::contains).collect(Collectors.toSet());
    }

    /**
     * Dopasowanie po samej dacie tylko wtedy, gdy nie ma czego pomylić. Nie, gdy od tego sprzedawcy jest w sklepie inna
     * otwarta dostawa (bez faktury) z tych samych dni: piekarnia przywozi kilka razy dziennie, a jedyna wolna faktura
     * to wtedy często faktura tej drugiej. Nie też, gdy dostawa ma numer WZ, a sprzedawca podaje numery WZ na fakturach:
     * faktura z tym numerem jeszcze nie przyszła.
     */
    private boolean byDateAllowed(Delivery delivery, String sellerNip, List<KsefInvoice> sellerInvoices,
            LocalDate day) {
        // AI porównało już zdjęcie dokumentu z fakturami sprzedawcy i żadnej nie przypięło: sama data jest słabsza od
        // tej odpowiedzi (2026-12-19, ARTEK: AI „brak faktury”, 5 minut później data przypięła cudzą). Nowa faktura
        // zmienia zestaw, więc AI zapyta znowu.
        if (delivery.getInvoiceAiKey() != null) {
            return false;
        }
        if (hasNumber(delivery.getDocumentNumber())
                && sellerInvoices.stream().anyMatch(invoice -> !invoice.getDeliveryNotes().isEmpty())) {
            return false;
        }
        return deliveries.findSince(delivery.getStoreId(), Instant.now().minus(LOOKBACK)).stream()
                .filter(other -> !other.getId().equals(delivery.getId()))
                .filter(other -> !other.isCancelled() && other.isForEntry() && other.getKsefInvoiceId() == null)
                .filter(other -> sellerNip.equals(sellerNip(other)))
                .noneMatch(other -> Math.abs(day(other).toEpochDay() - day.toEpochDay()) <= 2L * DAYS_CLOSE);
    }

    /**
     * Numer dokumentu z telefonu to numer faktury albo WZ podany na fakturze. Dostawcy piszą WZ po swojemu
     * („DD nr 14803/10/2026/DD (2026-10-21)”, „WZ/0345/12/2026”), a telefon czyta numer z samej WZ, więc oprócz
     * dokładnej zgodności (bez spacji i znaków) liczy się ten sam ciąg liczb w tej samej kolejności.
     */
    static boolean numberMatches(KsefInvoice invoice, String documentNumber) {
        return exactNumberMatches(invoice, documentNumber) || shortNumberMatches(invoice, documentNumber)
                || bareNumberMatches(invoice, documentNumber);
    }

    private static boolean exactNumberMatches(KsefInvoice invoice, String documentNumber) {
        return invoiceNumberMatches(invoice, documentNumber) || noteMatches(invoice, documentNumber);
    }

    /** Numer faktury tylko dokładnie: „2039/10/2026/FA” i WZ „2039/10/2026/WZ” to różne dokumenty. */
    private static boolean invoiceNumberMatches(KsefInvoice invoice, String documentNumber) {
        return hasNumber(documentNumber) && (plain(documentNumber).equals(plain(invoice.getInvoiceNumber()))
                || plain(withoutPrefix(documentNumber)).equals(plain(withoutPrefix(invoice.getInvoiceNumber())))
                || baseInvoiceMatches(invoice.getBaseSupplierInvoice(), documentNumber));
    }

    /**
     * Refaktura bazy podaje numer faktury dostawcy ucięty do 10 znaków („1505/MAG/1” za „1505/MAG/12/2026”), więc
     * numer z telefonu ma się od niego zaczynać; krótszy numer tylko dokładnie.
     */
    static boolean baseInvoiceMatches(String baseSupplierInvoice, String documentNumber) {
        String base = plain(withoutPrefix(baseSupplierInvoice));
        String number = plain(withoutPrefix(documentNumber));
        if (base.length() < 4 || number.length() < base.length()) {
            return false;
        }
        return baseSupplierInvoice.strip().length() >= BASE_INVOICE_CUT ? number.startsWith(base) : number.equals(base);
    }

    /** Numer WZ z faktury; „FS 90/12/2026” to numer faktury, nie „WZ 90/12/2026”. */
    private static boolean noteMatches(KsefInvoice invoice, String documentNumber) {
        return hasNumber(documentNumber) && invoice.getDeliveryNotes().stream()
                .anyMatch(note -> looksLikeInvoice(documentNumber) ? plain(note).equals(plain(documentNumber))
                        : sameNumber(note, documentNumber));
    }

    private static boolean bareNumberMatches(KsefInvoice invoice, String documentNumber) {
        return bareNumber(invoice.getInvoiceNumber(), documentNumber);
    }

    /** Numer z telefonu to ten numer faktury: bez przedrostka w nawiasie albo bez liter z przodu. */
    static boolean isInvoiceNumber(String invoiceNumber, String documentNumber) {
        return hasNumber(documentNumber)
                && plain(withoutPrefix(documentNumber)).equals(plain(withoutPrefix(invoiceNumber)))
                || bareNumber(invoiceNumber, documentNumber);
    }

    /**
     * Numer z telefonu to numer faktury bez liter z przodu: „90/12/2026” i „FS 90/12/2026”. Co najmniej dwie liczby;
     * litery dalej w numerze muszą być w obu („263/MAG/12/2026” i „FS 263/MAG/12/2026”, Adkonis 2026-12-18), bo
     * „25401/12/2026” to nie „FS 25401/12/MAG/2026”.
     */
    public static boolean bareNumber(String invoiceNumber, String documentNumber) {
        if (invoiceNumber == null || documentNumber == null || !plain(documentNumber).matches("\\d[A-Z0-9]{3,}")) {
            return false;
        }
        String rest = LETTERS_FIRST.matcher(withoutPrefix(invoiceNumber)).replaceFirst("");
        List<String> groups = numberGroups(documentNumber);
        return groups.size() >= 2 && groups.equals(numberGroups(rest))
                && plain(rest).replaceAll("\\d", "").equals(plain(documentNumber).replaceAll("\\d", ""));
    }

    /** Numer zaczyna się jak numer faktury: FS, FV, FA, F/…, „Faktura …”. */
    static boolean looksLikeInvoice(String documentNumber) {
        return documentNumber != null && plain(withoutPrefix(documentNumber)).startsWith("F");
    }

    /** Numer z telefonu to sam numer kolejny z numeru faktury albo WZ na fakturze (patrz {@link #shortNumber}). */
    private static boolean shortNumberMatches(KsefInvoice invoice, String documentNumber) {
        return shortNumber(invoice.getInvoiceNumber(), documentNumber)
                || invoice.getDeliveryNotes().stream().anyMatch(note -> shortNumber(note, documentNumber));
    }

    /**
     * Telefon (i człowiek) czyta z dokumentu sam numer kolejny: „31042” zamiast „IFSYH2600031042” (Mlekovita: rok,
     * zera, numer) albo „WZ/31042/12/2026”. Liczy się, gdy numer z telefonu to same cyfry (co najmniej 4 bez zer
     * wiodących), a pełny numer ma dokładnie jedną taką liczbę: równą albo z rokiem (2 lub 4 cyfry) i co najmniej
     * jednym zerem przed nią, a pozostałe liczby wyglądają na datę (do 2 cyfr albo rok 20xx).
     */
    public static boolean shortNumber(String full, String documentNumber) {
        String digits = plain(documentNumber).replaceFirst("^0+(?=\\d)", "");
        if (digits.length() < 4 || !digits.chars().allMatch(Character::isDigit)) {
            return false;
        }
        // Rok bez zer za nim („1231042”) to inna liczba, nie „31042”.
        Pattern sequence = Pattern.compile("(?:(?:\\d{2}|20\\d{2})0+)?" + digits);
        int found = 0;
        for (String group : numberGroups(withoutDate(full))) {
            if (sequence.matcher(group).matches()) {
                found++;
            } else if (group.length() > 2 && !(group.length() == 4 && group.startsWith("20"))) {
                return false;
            }
        }
        return found == 1;
    }

    static boolean sameNumber(String a, String b) {
        String plainA = plain(withoutDate(a));
        String plainB = plain(withoutDate(b));
        if (plainA.length() < 3 || plainB.length() < 3) {
            return false;
        }
        if (plainA.equals(plainB)) {
            return true;
        }
        List<String> groupsA = numberGroups(withoutDate(a));
        return groupsA.stream().mapToInt(String::length).sum() >= 4 && groupsA.equals(numberGroups(withoutDate(b)));
    }

    /** Liczby z numeru bez zer wiodących: „WZ/0345/12/2026” → [345, 12, 2026]. */
    private static List<String> numberGroups(String value) {
        List<String> groups = new ArrayList<>();
        Matcher matcher = DIGITS.matcher(value == null ? "" : value);
        while (matcher.find()) {
            String group = matcher.group().replaceFirst("^0+(?=\\d)", "");
            groups.add(group);
        }
        return groups;
    }

    /** Data w nawiasie po numerze WZ („… (2026-10-21)”) nie jest częścią numeru. */
    private static String withoutDate(String value) {
        return value == null ? null : DATE_SUFFIX.matcher(value).replaceFirst("");
    }

    /**
     * Przedrostek w nawiasie przed numerem („(S)FS-993/26/12/ZGKR”, Bruno Tassi 2026-12-14): odczyt zdjęcia go gubi,
     * a człowiek go nie przepisuje, więc numer bez niego też jest tym numerem.
     */
    public static String withoutPrefix(String value) {
        return value == null ? null : PREFIX.matcher(value).replaceFirst("");
    }

    private static boolean hasNumber(String documentNumber) {
        return plain(documentNumber).length() >= 3;
    }

    static String plain(String value) {
        return value == null ? "" : value.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    String companyNip(UUID storeId) {
        return connections.findById(storeId).map(KsefConnection::getNip).orElse(null);
    }

    /**
     * Faktury sprzedawcy z okresu widoczne w sklepie dostawy. Sklepy firmy mają jeden NIP, a sprzedawca rozróżnia je
     * IDWew: faktura z IDWew innego sklepu nie może przypiąć się do tej dostawy (wprowadzenie dałoby „Nie znaleziono
     * faktury”).
     */
    List<KsefInvoice> ofSeller(UUID storeId, String companyNip, String sellerNip, LocalDate from, LocalDate to) {
        List<KsefInvoice> found = new ArrayList<>(invoices.findOfSeller(companyNip, sellerNip, from, to));
        // Towar dostawcy fakturowany przez bazę (refaktura SCA PR z jego kodem, przypisanym do NIP-u dostawcy w oknie
        // „Kody z bazy” Wprowadzania danych; 2026-12-18, Kraina Ciast): faktura jest od bazy, nie od dostawcy.
        Set<String> codes = baseCodes(companyNip, sellerNip);
        if (!codes.isEmpty()) {
            invoices.findBaseRebilled(companyNip, from, to).stream()
                    .filter(invoice -> codes.contains(KsefBaseSupplierCode.normalize(invoice.getBaseSupplierCode())))
                    .filter(invoice -> !found.contains(invoice))
                    .forEach(found::add);
            found.sort(Comparator.comparing(KsefInvoice::getIssueDate).reversed());
        }
        return ksefInvoices.visibleInStore(storeId, found);
    }

    /** Faktury i refaktury bazy sprzedawcy bez ograniczenia dat, najbliższe dnia dostawy (ręczne przypięcie). */
    private List<KsefInvoice> closestOfSeller(UUID storeId, String companyNip, String sellerNip, LocalDate day) {
        Set<String> codes = baseCodes(companyNip, sellerNip);
        // Zapas na faktury innych sklepów firmy, które odpadają po IDWew.
        return ksefInvoices.visibleInStore(storeId, invoices.findClosestOfSeller(companyNip, sellerNip,
                        codes.isEmpty() ? Set.of("-") : codes, day, MANUAL_LIST * 3))
                .stream().limit(MANUAL_LIST).toList();
    }

    /** Kody dostawcy w bazie (bez zer wiodących) przypisane do jego NIP-u w oknie „Kody z bazy”. */
    private Set<String> baseCodes(String companyNip, String sellerNip) {
        return baseSupplierCodes.findByNipAndDeletedAtIsNull(companyNip).stream()
                .filter(code -> sellerNip.equals(nip(code.getSupplierNip())))
                .map(KsefBaseSupplierCode::getCode).collect(Collectors.toSet());
    }

    /**
     * Refaktury bazy wystawione później niż {@code afterDays} dni po dostawie, ale za towar z tego dnia: zwykle przychodzą
     * po 1-3 dniach, bywa po 8 i więcej (2026-12-29, Waldi: refaktura 0956386413 za WZ 21565 i 21575 z 21.12), a datę
     * dostawy podają w XML.
     */
    List<KsefInvoice> lateRebilled(UUID storeId, String companyNip, String sellerNip, LocalDate day, int afterDays) {
        return ofSeller(storeId, companyNip, sellerNip, day.plusDays(afterDays + 1L), day.plusDays(NUMBER_DAYS_AFTER))
                .stream().filter(invoice -> !invoice.isCorrection() && rebilledByBase(invoice, sellerNip))
                .filter(invoice -> {
                    LocalDate supply = supplyDate(invoice);
                    return supply != null && daysFrom(day, supply) <= DAYS_CLOSE;
                }).toList();
    }

    /** Data dostawy z XML faktury; {@code null}, gdy jej nie podaje albo XML nie jest pobrany. */
    LocalDate supplyDate(KsefInvoice invoice) {
        return xmlFiles.findById(invoice.getId()).map(xml -> {
            try {
                KsefInvoiceReader.Invoice read = reader.read(xml.getContent());
                return read.saleDate() != null ? read.saleDate() : read.periodFrom();
            } catch (KsefInvoiceReader.InvalidInvoiceException e) {
                return null;
            }
        }).orElse(null);
    }

    static long daysFrom(LocalDate day, LocalDate date) {
        return Math.abs(date.toEpochDay() - day.toEpochDay());
    }

    /** Refaktura bazy (SCA PR) za towar dostawcy, a nie faktura samej bazy dla dostawy od bazy. */
    static boolean rebilledByBase(KsefInvoice invoice, String sellerNip) {
        return invoice.getBaseSupplierCode() != null && !invoice.getBaseSupplierCode().isBlank()
                && !sellerNip.equals(nip(invoice.getSellerNip()));
    }

    static String sellerNip(Delivery delivery) {
        return nip(delivery.getSupplier() != null && delivery.getSupplier().getNip() != null
                ? delivery.getSupplier().getNip() : delivery.getSupplierNip());
    }

    /** NIP z samych cyfr; inaczej niż 10 cyfr = {@code null}. */
    static String nip(String value) {
        String digits = value == null ? "" : value.replaceAll("\\D", "");
        return digits.length() == 10 ? digits : null;
    }

    /**
     * Dzień dostawy do szukania faktur: data dokumentu, a gdy jej nie ma albo jest daleko od dnia zgłoszenia (AI źle
     * odczytało rok, np. 2020 zamiast 2026), dzień zgłoszenia dostawy.
     */
    static LocalDate day(Delivery delivery) {
        LocalDate created = delivery.getCreatedAt().atZone(StoreTime.ZONE).toLocalDate();
        LocalDate document = delivery.getDocumentDate();
        boolean plausible = document != null && !document.isBefore(created.minusDays(DOCUMENT_DAYS_BEFORE))
                && !document.isAfter(created.plusDays(DOCUMENT_DAYS_AFTER));
        return plausible ? document : created;
    }

    private Delivery load(UUID storeId, UUID id) {
        return deliveries.findInStore(storeId, id).orElseThrow(() -> ApiException.notFound("Nie znaleziono dostawy"));
    }
}
