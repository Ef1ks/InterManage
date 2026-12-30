package com.intermanage.backend.intake.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.dataentry.entity.DataEntryPriceControlFile;
import com.intermanage.backend.dataentry.repository.DataEntryPriceControlFileRepository;
import com.intermanage.backend.document.component.DeliveryInvoiceMatch;
import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.document.repository.DocumentKsefInvoiceRepository;
import com.intermanage.backend.document.repository.DocumentRepository;
import com.intermanage.backend.intake.dto.DeliveryResponse;
import com.intermanage.backend.intake.entity.Delivery;
import com.intermanage.backend.intake.entity.DeliveryStatus;
import com.intermanage.backend.intake.entity.DiscrepancyResolution;
import com.intermanage.backend.intake.entity.EntryState;
import com.intermanage.backend.intake.entity.IntakeSupplierSettings;
import com.intermanage.backend.intake.mapper.DeliveryMapper;
import com.intermanage.backend.intake.repository.DeliveryRepository;
import com.intermanage.backend.intake.repository.IntakeSupplierSettingsRepository;
import com.intermanage.backend.ksef.entity.KsefInvoice;
import com.intermanage.backend.ksef.entity.KsefInvoiceEntry;
import com.intermanage.backend.ksef.repository.KsefInvoiceEntryRepository;
import com.intermanage.backend.ksef.repository.KsefInvoiceRepository;

/** Droga dostawy do wprowadzenia ({@link DeliveryResponse.Progress}): faktura, korekta, stan wprowadzania. */
@Service
public class DeliveryProgressService {

    public static final String READY = "READY";
    /** Zapisana w programie sklepu, czeka na godzinne makro zamknięć. */
    public static final String CLOSE_QUEUED = "CLOSE_QUEUED";
    /** Plik nowych artykułów czeka na makro albo potwierdzenie; pliku XML faktury jeszcze nie ma. */
    public static final String WAITING_ARTICLES = "WAITING_ARTICLES";
    /** W kolejce zamknięć, ale zmiana cen dostawy nie weszła jeszcze do programu sklepu (zamknięcie czeka). */
    public static final String WAITING_PRICES = "WAITING_PRICES";
    /** Ten sam dokument zgłoszony w sklepie drugi raz, a tamta dostawa ma fakturę albo zgłoszono ją wcześniej. */
    public static final String DUPLICATE = "DUPLICATE";
    /** WZ dostawy jest na fakturze, którą ma już inna dostawa sklepu (jedna faktura za kilka WZ). */
    public static final String SHARED_INVOICE = "SHARED_INVOICE";
    /** Okno szukania dostawy z fakturą za kilka WZ (od zgłoszenia w obie strony). */
    static final Duration SHARED_WINDOW = Duration.ofDays(31);
    /** Okno szukania drugiego zgłoszenia tego samego dokumentu (od daty zgłoszenia w obie strony). */
    static final Duration DUPLICATE_WINDOW = Duration.ofDays(14);
    /** Krótszy numer (po samych literach i cyfrach) nie wystarcza, żeby uznać dwie dostawy za tę samą. */
    static final int DUPLICATE_MIN_LENGTH = 4;

    private final KsefInvoiceRepository invoices;
    private final KsefInvoiceEntryRepository entries;
    private final IntakeSupplierSettingsRepository supplierSettings;
    private final DocumentRepository documents;
    private final DocumentKsefInvoiceRepository links;
    private final DeliveryInvoiceMatch numberMatch;
    private final DeliveryMapper mapper;
    private final DataEntryPriceControlFileRepository priceFiles;
    private final DeliveryRepository deliveries;

    public DeliveryProgressService(KsefInvoiceRepository invoices, KsefInvoiceEntryRepository entries,
            IntakeSupplierSettingsRepository supplierSettings, DocumentRepository documents,
            DocumentKsefInvoiceRepository links, DeliveryInvoiceMatch numberMatch, DeliveryMapper mapper,
            DataEntryPriceControlFileRepository priceFiles, DeliveryRepository deliveries) {
        this.invoices = invoices;
        this.entries = entries;
        this.supplierSettings = supplierSettings;
        this.documents = documents;
        this.links = links;
        this.numberMatch = numberMatch;
        this.mapper = mapper;
        this.priceFiles = priceFiles;
        this.deliveries = deliveries;
    }

    @Transactional(readOnly = true)
    public Map<UUID, DeliveryResponse.Progress> progress(UUID storeId, Collection<Delivery> deliveries) {
        if (deliveries.isEmpty()) {
            return Map.of();
        }
        Set<UUID> invoiceIds = deliveries.stream()
                .flatMap(delivery -> Stream.of(delivery.getKsefInvoiceId(), delivery.getCorrectionInvoiceId()))
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, KsefInvoice> byId = invoiceIds.isEmpty() ? Map.of()
                : invoices.findAllById(invoiceIds).stream()
                        .collect(Collectors.toMap(KsefInvoice::getId, Function.identity()));
        Set<UUID> entered = entered(storeId, invoiceIds);
        Map<UUID, IntakeSupplierSettings> settings = supplierSettings.findInStore(storeId).stream()
                .collect(Collectors.toMap(setting -> setting.getSupplier().getId(), Function.identity()));
        Set<UUID> priceFileIds = deliveries.stream().map(Delivery::getPriceFileId).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Set<UUID> pricesPending = priceFileIds.isEmpty() ? Set.of()
                : priceFiles.findAllById(priceFileIds).stream().filter(file -> !file.isLoaded() && !file.isDeleted())
                        .map(DataEntryPriceControlFile::getId).collect(Collectors.toSet());
        Map<UUID, Delivery> duplicates = duplicates(storeId, deliveries);
        Map<UUID, Delivery> shared = sharedInvoices(storeId, deliveries.stream()
                .filter(delivery -> !duplicates.containsKey(delivery.getId())).toList());
        Map<UUID, KsefInvoice> duplicateInvoices = byId;
        Set<UUID> missing = Stream.concat(duplicates.values().stream(), shared.values().stream())
                .map(Delivery::getKsefInvoiceId).filter(Objects::nonNull)
                .filter(id -> !byId.containsKey(id)).collect(Collectors.toSet());
        if (!missing.isEmpty()) {
            duplicateInvoices = new HashMap<>(byId);
            for (KsefInvoice invoice : invoices.findAllById(missing)) {
                duplicateInvoices.put(invoice.getId(), invoice);
            }
        }
        Map<UUID, DeliveryResponse.Progress> result = new HashMap<>();
        for (Delivery delivery : deliveries) {
            KsefInvoice invoice = delivery.getKsefInvoiceId() == null ? null : byId.get(delivery.getKsefInvoiceId());
            KsefInvoice correction = delivery.getCorrectionInvoiceId() == null ? null
                    : byId.get(delivery.getCorrectionInvoiceId());
            IntakeSupplierSettings setting = delivery.getSupplier() == null ? null
                    : settings.get(delivery.getSupplier().getId());
            String stage = stage(delivery, invoice != null && entered.contains(invoice.getId()));
            // Dostawa bez zmian cen nie ma pliku, a puste Set.of() rzuca NPE przy contains(null).
            if (CLOSE_QUEUED.equals(stage) && delivery.getPriceFileId() != null
                    && pricesPending.contains(delivery.getPriceFileId())) {
                stage = WAITING_PRICES;
            }
            DeliveryResponse.Duplicate duplicate = other(duplicates.get(delivery.getId()), duplicateInvoices);
            DeliveryResponse.Duplicate sharedInvoice = other(shared.get(delivery.getId()), duplicateInvoices);
            if ("WAITING_INVOICE".equals(stage) && (duplicate != null || sharedInvoice != null)) {
                stage = duplicate != null ? DUPLICATE : SHARED_INVOICE;
            }
            result.put(delivery.getId(), mapper.toProgress(delivery, stage,
                    invoice == null ? null : mapper.toInvoice(invoice),
                    correction == null ? null : mapper.toInvoice(correction),
                    setting != null && setting.isAutoEntry(), duplicate, sharedInvoice));
        }
        return result;
    }

    private static DeliveryResponse.Duplicate other(Delivery other, Map<UUID, KsefInvoice> invoiceById) {
        if (other == null) {
            return null;
        }
        KsefInvoice invoice = other.getKsefInvoiceId() == null ? null : invoiceById.get(other.getKsefInvoiceId());
        return new DeliveryResponse.Duplicate(other.getId(), other.getCreatedBy().getDisplayName(),
                other.getCreatedAt(), invoice == null ? null : invoice.getInvoiceNumber(),
                other.getEntryState() == EntryState.ENTERED);
    }

    /**
     * Potwierdzone dostawy bez faktury, których numer WZ jest na fakturze przypiętej już do innej dostawy sklepu
     * (2026-12-11, Snacks and Dried Fish: FV/26/12/M/3946 za WZ 8858 i 8863). Faktura należy do jednej dostawy i
     * wchodzi z nią w całości, więc na tę nie ma co czekać. Też dostawy już oznaczone z tego powodu jako wprowadzone.
     * Wynik: id dostawy → dostawa z fakturą.
     */
    @Transactional(readOnly = true)
    public Map<UUID, Delivery> sharedInvoices(UUID storeId, Collection<Delivery> found) {
        List<Delivery> withoutInvoice = found.stream()
                .filter(delivery -> !delivery.isCancelled() && delivery.getStatus() == DeliveryStatus.CONFIRMED)
                .filter(delivery -> delivery.getKsefInvoiceId() == null && (delivery.getEntryState() == null
                        || delivery.getEntryState() == EntryState.ENTERED)).toList();
        Map<UUID, Delivery> result = sharedByAi(withoutInvoice);
        List<Delivery> waiting = withoutInvoice.stream().filter(delivery -> !result.containsKey(delivery.getId()))
                .filter(delivery -> DeliveryInvoiceService.sellerNip(delivery) != null
                        && delivery.getDocumentNumber() != null
                        && !DeliveryInvoiceService.looksLikeInvoice(delivery.getDocumentNumber())).toList();
        if (waiting.isEmpty()) {
            return result;
        }
        Instant from = waiting.stream().map(Delivery::getCreatedAt).min(Comparator.naturalOrder()).orElseThrow()
                .minus(SHARED_WINDOW);
        Instant to = waiting.stream().map(Delivery::getCreatedAt).max(Comparator.naturalOrder()).orElseThrow()
                .plus(SHARED_WINDOW);
        List<DeliveryRepository.LinkedNote> notes = deliveries.findLinkedNotes(storeId,
                waiting.stream().map(DeliveryInvoiceService::sellerNip).collect(Collectors.toSet()), from, to);
        Map<UUID, UUID> otherOf = new HashMap<>();
        for (Delivery delivery : waiting) {
            notes.stream().filter(note -> note.getSellerNip().equals(DeliveryInvoiceService.sellerNip(delivery)))
                    .filter(note -> DeliveryInvoiceService.sameNumber(note.getNote(), delivery.getDocumentNumber()))
                    .findFirst().ifPresent(note -> otherOf.put(delivery.getId(), note.getDeliveryId()));
        }
        if (otherOf.isEmpty()) {
            return result;
        }
        Map<UUID, Delivery> others = deliveries.findAllById(Set.copyOf(otherOf.values())).stream()
                .collect(Collectors.toMap(Delivery::getId, Function.identity()));
        otherOf.forEach((id, other) -> result.put(id, others.get(other)));
        return result;
    }

    /**
     * Refaktura bazy nie podaje numerów WZ, więc to, że obejmuje też tę WZ, rozpoznało AI ze zdjęcia
     * ({@link Delivery#getSharedInvoiceId()}). Liczy się, póki inna dostawa ma tę fakturę.
     */
    private Map<UUID, Delivery> sharedByAi(List<Delivery> withoutInvoice) {
        Map<UUID, Delivery> result = new HashMap<>();
        Set<UUID> invoiceIds = withoutInvoice.stream().map(Delivery::getSharedInvoiceId).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (invoiceIds.isEmpty()) {
            return result;
        }
        Map<UUID, Delivery> byInvoice = deliveries.findByInvoices(invoiceIds).stream()
                .filter(delivery -> invoiceIds.contains(delivery.getKsefInvoiceId()))
                .collect(Collectors.toMap(Delivery::getKsefInvoiceId, Function.identity(), (first, second) -> first));
        for (Delivery delivery : withoutInvoice) {
            Delivery other = delivery.getSharedInvoiceId() == null ? null
                    : byInvoice.get(delivery.getSharedInvoiceId());
            if (other != null) {
                result.put(delivery.getId(), other);
            }
        }
        return result;
    }

    /** Numer z literami („WZ/26/12/8858”) to na pewno WZ; same cyfry („66/12/2026”) bywają też numerem faktury. */
    static boolean certainNote(Delivery delivery) {
        return delivery.getDocumentNumber() != null && delivery.getDocumentNumber().matches(".*\\p{L}.*");
    }

    /**
     * Dostawy zgłoszone drugi raz: bez faktury i bez rozpoczętego wprowadzania, a w sklepie jest inna (nieanulowana)
     * dostawa z tym samym numerem dokumentu (same litery i cyfry, bez wielkości liter) zgłoszona w
     * {@link #DUPLICATE_WINDOW}, która ma fakturę albo wprowadzanie, a gdy obie czekają, zgłoszona wcześniej. Dostawy
     * znanych, różnych sprzedawców (NIP) nie są duplikatem. Przykład: Specjał F6826C/21303 zgłoszony dwa razy w minutę,
     * raz z dostawcą wpisanym ręcznie bez NIP-u; druga dostała fakturę, a pierwsza wisiała „czeka na fakturę”.
     * Liczy się też numer faktury przypiętej już do innej dostawy (2026-12-18, Adkonis: pierwsze zgłoszenie z numerem
     * zamówienia „Zk 420/12/2026” dostało FS 263/MAG/12/2026, drugie podało „263/MAG/12/2026”). Wynik: id dostawy →
     * tamta dostawa.
     */
    private Map<UUID, Delivery> duplicates(UUID storeId, Collection<Delivery> found) {
        List<Delivery> waiting = found.stream().filter(DeliveryProgressService::waitingForInvoice)
                .filter(delivery -> numberKey(delivery.getDocumentNumber()) != null).toList();
        if (waiting.isEmpty()) {
            return Map.of();
        }
        Instant from = waiting.stream().map(Delivery::getCreatedAt).min(Comparator.naturalOrder()).orElseThrow()
                .minus(DUPLICATE_WINDOW);
        Instant to = waiting.stream().map(Delivery::getCreatedAt).max(Comparator.naturalOrder()).orElseThrow()
                .plus(DUPLICATE_WINDOW);
        Map<String, List<Delivery>> byNumber = deliveries.findNumberedBetween(storeId, from, to).stream()
                .filter(delivery -> numberKey(delivery.getDocumentNumber()) != null)
                .collect(Collectors.groupingBy(delivery -> numberKey(delivery.getDocumentNumber())));
        Map<UUID, Delivery> result = new HashMap<>();
        for (Delivery delivery : waiting) {
            byNumber.getOrDefault(numberKey(delivery.getDocumentNumber()), List.of()).stream()
                    .filter(other -> isDuplicateOf(delivery, other))
                    .min(Comparator.comparing((Delivery other) -> waitingForInvoice(other))
                            .thenComparing(Delivery::getCreatedAt))
                    .ifPresent(other -> result.put(delivery.getId(), other));
        }
        addByInvoiceNumber(storeId, waiting, from, to, result);
        return result;
    }

    /** Dostawa zgłoszona drugi raz (patrz {@link #duplicates}): nie bierze faktury po dacie ani przez AI. */
    @Transactional(readOnly = true)
    public boolean reportedAgain(Delivery delivery) {
        return !duplicates(delivery.getStoreId(), List.of(delivery)).isEmpty();
    }

    /** Numer z samych cyfr pomijamy: bywa numerem WZ, a nie tej faktury (Berthold: FS 90 za WZ 89). */
    private void addByInvoiceNumber(UUID storeId, List<Delivery> waiting, Instant from, Instant to,
            Map<UUID, Delivery> result) {
        List<Delivery> left = waiting.stream().filter(delivery -> !result.containsKey(delivery.getId()))
                .filter(delivery -> certainNote(delivery) && sellerNip(delivery) != null).toList();
        if (left.isEmpty()) {
            return;
        }
        List<DeliveryRepository.LinkedInvoice> linked = deliveries.findLinkedInvoices(storeId,
                left.stream().map(DeliveryProgressService::sellerNip).collect(Collectors.toSet()), from, to);
        Map<UUID, UUID> otherOf = new HashMap<>();
        for (Delivery delivery : left) {
            linked.stream().filter(row -> row.getSellerNip().equals(sellerNip(delivery)))
                    .filter(row -> DeliveryInvoiceService.isInvoiceNumber(row.getInvoiceNumber(),
                            delivery.getDocumentNumber()))
                    .findFirst().ifPresent(row -> otherOf.put(delivery.getId(), row.getDeliveryId()));
        }
        if (otherOf.isEmpty()) {
            return;
        }
        Map<UUID, Delivery> others = deliveries.findAllById(Set.copyOf(otherOf.values())).stream()
                .collect(Collectors.toMap(Delivery::getId, Function.identity()));
        otherOf.forEach((id, other) -> result.put(id, others.get(other)));
    }

    static boolean isDuplicateOf(Delivery delivery, Delivery other) {
        if (other.getId().equals(delivery.getId()) || other.isCancelled()) {
            return false;
        }
        if (Duration.between(delivery.getCreatedAt(), other.getCreatedAt()).abs().compareTo(DUPLICATE_WINDOW) > 0) {
            return false;
        }
        String nip = sellerNip(delivery);
        String otherNip = sellerNip(other);
        if (nip != null && otherNip != null && !nip.equals(otherNip)) {
            return false;
        }
        if (!waitingForInvoice(other)) {
            return true;
        }
        int order = other.getCreatedAt().compareTo(delivery.getCreatedAt());
        return order < 0 || order == 0 && other.getId().compareTo(delivery.getId()) < 0;
    }

    private static boolean waitingForInvoice(Delivery delivery) {
        return !delivery.isCancelled() && delivery.getKsefInvoiceId() == null && delivery.getEntryState() == null;
    }

    private static String sellerNip(Delivery delivery) {
        String nip = delivery.getSupplier() != null ? delivery.getSupplier().getNip() : delivery.getSupplierNip();
        if (nip == null) {
            return null;
        }
        String digits = nip.replaceAll("\\D", "");
        return digits.isEmpty() ? null : digits;
    }

    /**
     * Numer dokumentu do porównania: same litery i cyfry, wielkie, bez przedrostka w nawiasie („(S)FS-330946” i
     * „FS-330946” to ten sam dokument); {@code null} dla krótszego niż 4 znaki.
     */
    static String numberKey(String number) {
        if (number == null) {
            return null;
        }
        String key = DeliveryInvoiceService.withoutPrefix(number).replaceAll("[^\\p{L}\\p{N}]", "").toUpperCase(Locale.ROOT);
        return key.length() < DUPLICATE_MIN_LENGTH ? null : key;
    }

    /** Etap jednej dostawy ({@code invoiceEntered}: jej faktura jest już oznaczona jako wprowadzona w sklepie). */
    public static String stage(Delivery delivery, boolean invoiceEntered) {
        if (delivery.isCancelled()) {
            return "CANCELLED";
        }
        if (delivery.getStatus() == DeliveryStatus.NEW) {
            return "NEW";
        }
        if (delivery.getEntryState() == EntryState.SAVING && delivery.getCloseQueuedAt() != null) {
            return CLOSE_QUEUED;
        }
        if (delivery.getEntryState() == EntryState.SAVING && delivery.isWaitingForArticles()) {
            return WAITING_ARTICLES;
        }
        if (delivery.getEntryState() != null) {
            return delivery.getEntryState().name();
        }
        if (delivery.getKsefInvoiceId() == null) {
            return "WAITING_INVOICE";
        }
        if (needsCorrection(delivery) && delivery.getCorrectionInvoiceId() == null) {
            return "WAITING_CORRECTION";
        }
        return invoiceEntered ? "ALREADY_ENTERED" : READY;
    }

    public static boolean needsCorrection(Delivery delivery) {
        return !delivery.isQuantitiesMatch()
                && delivery.getDiscrepancyResolution() == DiscrepancyResolution.CORRECTION;
    }

    /**
     * Faktury z {@code invoiceIds} wprowadzone w sklepie: oznaczone ręcznie (albo po zamknięciu makrem), z przyjęciem
     * PZ z raportu dokumentów o numerze faktury albo z przypiętym dokumentem sklepu (jak filtr „wprowadzone” w KSeF).
     */
    @Transactional(readOnly = true)
    public Set<UUID> entered(UUID storeId, Collection<UUID> invoiceIds) {
        if (invoiceIds.isEmpty()) {
            return Set.of();
        }
        List<KsefInvoiceEntry.Key> keys = invoiceIds.stream().map(id -> new KsefInvoiceEntry.Key(storeId, id))
                .toList();
        Set<UUID> result = new HashSet<>();
        entries.findAllById(keys).forEach(entry -> result.add(entry.getId().invoiceId()));
        List<UUID> rest = invoiceIds.stream().filter(id -> !result.contains(id)).distinct().toList();
        if (rest.isEmpty()) {
            return result;
        }
        links.findActiveByInvoiceIds(storeId, rest).forEach(link -> result.add(link.getInvoice().getId()));
        Map<String, List<KsefInvoice>> byNumber = invoices.findAllById(rest).stream()
                .filter(invoice -> !result.contains(invoice.getId()) && invoice.getInvoiceNumber() != null)
                .collect(Collectors.groupingBy(invoice -> invoice.getInvoiceNumber().strip().toUpperCase()));
        if (byNumber.isEmpty()) {
            return result;
        }
        DeliveryInvoiceMatch.Checker sameSupplier = numberMatch.forStores(List.of(storeId));
        for (Document document : documents.findDeliveriesBySupplierDocument(storeId, byNumber.keySet())) {
            String number = document.getSupplierDocumentNumber().strip().toUpperCase();
            for (KsefInvoice invoice : byNumber.getOrDefault(number, List.of())) {
                if (sameSupplier.matches(document, invoice.getSellerNip())) {
                    result.add(invoice.getId());
                }
            }
        }
        return result;
    }
}
