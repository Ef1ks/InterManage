package com.intermanage.backend.intake.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.ai.component.AiUsageMeter;
import com.intermanage.backend.intake.component.DeliveryInvoicePicker;
import com.intermanage.backend.intake.component.DeliveryPhotoContent;
import com.intermanage.backend.intake.entity.Delivery;
import com.intermanage.backend.intake.entity.DeliveryPhoto;
import com.intermanage.backend.intake.entity.DeliveryPhotoKind;
import com.intermanage.backend.intake.repository.DeliveryPhotoRepository;
import com.intermanage.backend.intake.repository.DeliveryRepository;
import com.intermanage.backend.ksef.component.KsefInvoiceReader;
import com.intermanage.backend.ksef.entity.KsefInvoice;
import com.intermanage.backend.ksef.repository.KsefInvoiceRepository;
import com.intermanage.backend.ksef.repository.KsefInvoiceXmlRepository;
import com.intermanage.backend.ksef.service.KsefInvoiceService;

/**
 * Faktura dostawy wybrana przez AI, gdy numer i data nie wystarczą (kilka dostaw od jednego dostawcy, WZ bez numeru na
 * fakturze): zdjęcie dokumentu z telefonu i najbliższe wolne faktury sprzedawcy z pozycjami z XML idą do modelu
 * ({@link DeliveryInvoicePicker}). Przypięcie tylko przy pewnym wyborze; to samo zdjęcie z tymi samymi fakturami nie idzie
 * do modelu drugi raz ({@code deliveries.invoice_ai_key}). Model wołany poza transakcją.
 */
@Service
public class DeliveryInvoiceAiService {

    private static final Logger log = LoggerFactory.getLogger(DeliveryInvoiceAiService.class);
    /** Najwięcej faktur w jednym zapytaniu, pozycji z faktury i zapytań w jednym przebiegu automatu. */
    static final int CANDIDATES = 5;
    private static final int LINES = 60;
    /** Najwięcej stron dokumentu w jednym zapytaniu. */
    private static final int PAGES = 4;
    private static final int PER_RUN = 10;
    private static final int DAYS_BEFORE = 10;
    private static final int DAYS_AFTER = 5;

    enum Outcome {
        SKIPPED, NO_MATCH, MATCHED
    }

    private record Question(UUID storeId, String key, List<DeliveryInvoicePicker.Photo> photos, List<UUID> invoiceIds,
            List<DeliveryInvoicePicker.Candidate> candidates) {
    }

    private final DeliveryInvoiceService invoiceService;
    private final DeliveryRepository deliveries;
    private final DeliveryPhotoRepository photos;
    private final KsefInvoiceRepository invoices;
    private final KsefInvoiceXmlRepository xmlFiles;
    private final KsefInvoiceReader reader;
    private final KsefInvoiceService ksefInvoices;
    private final DeliveryInvoicePicker picker;
    private final DeliveryPhotoContent photoContent;
    private final TransactionTemplate transaction;

    public DeliveryInvoiceAiService(DeliveryInvoiceService invoiceService, DeliveryRepository deliveries,
            DeliveryPhotoRepository photos, KsefInvoiceRepository invoices, KsefInvoiceXmlRepository xmlFiles,
            KsefInvoiceReader reader, KsefInvoiceService ksefInvoices, DeliveryInvoicePicker picker, DeliveryPhotoContent photoContent,
            TransactionTemplate transaction) {
        this.invoiceService = invoiceService;
        this.deliveries = deliveries;
        this.photos = photos;
        this.invoices = invoices;
        this.xmlFiles = xmlFiles;
        this.reader = reader;
        this.ksefInvoices = ksefInvoices;
        this.picker = picker;
        this.photoContent = photoContent;
        this.transaction = transaction;
    }

    /**
     * Po potwierdzeniu od razu szukamy faktury (zwykle jest już w KSeF), poza transakcją potwierdzenia: najpierw
     * numerem i datą, bez wyniku AI ze zdjęcia.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterConfirmed(DeliveryIntakeService.DeliveryConfirmed event) {
        Thread.ofVirtual().name("delivery-invoice-" + event.deliveryId()).start(() -> {
            try {
                invoiceService.matchOne(event.deliveryId());
                pick(event.deliveryId());
            } catch (RuntimeException e) {
                log.warn("Dopasowanie faktury do dostawy {}", event.deliveryId(), e);
            }
        });
    }

    /** Dostawy bez faktury po dopasowaniu numerem i datą (automat co 5 minut); zwraca liczbę dopasowanych. */
    public int pickAll() {
        if (!picker.available()) {
            return 0;
        }
        List<UUID> ids = transaction.execute(status -> deliveries
                .findWithoutInvoice(Instant.now().minus(DeliveryInvoiceService.LOOKBACK)).stream()
                .map(Delivery::getId).toList());
        int matched = 0;
        int asked = 0;
        for (UUID id : ids) {
            if (asked >= PER_RUN) {
                break;
            }
            Outcome outcome = pick(id);
            if (outcome != Outcome.SKIPPED) {
                asked++;
            }
            if (outcome == Outcome.MATCHED) {
                matched++;
            }
        }
        return matched;
    }

    Outcome pick(UUID deliveryId) {
        if (!picker.available()) {
            return Outcome.SKIPPED;
        }
        Question question = transaction.execute(status -> question(deliveryId));
        if (question == null) {
            return Outcome.SKIPPED;
        }
        DeliveryInvoicePicker.Pick pick;
        try {
            pick = AiUsageMeter.call(AiUsageMeter.scope(question.storeId(), null),
                    () -> picker.pick(question.photos(), question.candidates()));
        } catch (Exception e) {
            log.warn("Wybór faktury przez AI dla dostawy {}: {}", deliveryId, e.getMessage());
            String reason = "model niedostępny (" + e.getMessage() + "), automat spróbuje ponownie za kilka minut";
            transaction.executeWithoutResult(status -> deliveries.findById(deliveryId)
                    .ifPresent(delivery -> delivery.invoiceAiFailed(reason)));
            return Outcome.SKIPPED;
        }
        if (pick == null) {
            return Outcome.SKIPPED;
        }
        Boolean linked = transaction.execute(status -> apply(deliveryId, question, pick));
        return Boolean.TRUE.equals(linked) ? Outcome.MATCHED : Outcome.NO_MATCH;
    }

    /**
     * Zdjęcie dokumentu i faktury sprzedawcy najbliższe dacie dostawy; {@code null}, gdy nie ma o co pytać. Wolne, a
     * z refaktur bazy także przypięta już do innej dostawy z tego dnia: baza zbiera kilka WZ w jedną fakturę i nie
     * podaje ich numerów.
     */
    private Question question(UUID deliveryId) {
        Delivery delivery = deliveries.findById(deliveryId).orElse(null);
        if (delivery == null || delivery.getKsefInvoiceId() != null || delivery.isCancelled() || !delivery.isForEntry()
                || invoiceService.onInvoiceOfOther(delivery)) {
            return null;
        }
        String companyNip = invoiceService.companyNip(delivery.getStoreId());
        String sellerNip = DeliveryInvoiceService.sellerNip(delivery);
        if (companyNip == null || sellerNip == null) {
            return null;
        }
        LocalDate day = DeliveryInvoiceService.day(delivery);
        List<KsefInvoice> found = Stream.concat(
                invoiceService.ofSeller(delivery.getStoreId(), companyNip, sellerNip, day.minusDays(DAYS_BEFORE),
                        day.plusDays(DAYS_AFTER)).stream().filter(invoice -> !invoice.isCorrection()),
                invoiceService.lateRebilled(delivery.getStoreId(), companyNip, sellerNip, day, DAYS_AFTER).stream())
                .toList();
        // Refaktura bazy ma adres sklepu, więc cudzej nie ma co porównywać.
        Map<UUID, KsefInvoiceService.BuyerStore> buyers = ksefInvoices.buyerStores(delivery.getStoreId(), found);
        found = found.stream().filter(invoice -> !DeliveryInvoiceService.rebilledByBase(invoice, sellerNip)
                || !buyers.containsKey(invoice.getId())
                || buyers.get(invoice.getId()).id().equals(delivery.getStoreId())).toList();
        Set<UUID> taken = invoiceService.taken(found);
        Map<UUID, LocalDate> supplyDates = new HashMap<>();
        for (KsefInvoice invoice : found) {
            LocalDate supply = DeliveryInvoiceService.rebilledByBase(invoice, sellerNip)
                    ? invoiceService.supplyDate(invoice) : null;
            if (supply != null) {
                supplyDates.put(invoice.getId(), supply);
            }
        }
        List<KsefInvoice> free = found.stream()
                .filter(invoice -> !taken.contains(invoice.getId())
                        || DeliveryInvoiceService.rebilledByBase(invoice, sellerNip)
                        && day.equals(supplyDates.get(invoice.getId())))
                .sorted(Comparator.comparingLong((KsefInvoice invoice) -> DeliveryInvoiceService.daysFrom(day,
                        DeliveryInvoiceService.rebilledByBase(invoice, sellerNip)
                                ? supplyDates.getOrDefault(invoice.getId(), invoice.getIssueDate())
                                : invoice.getIssueDate())).thenComparing(KsefInvoice::getInvoiceNumber))
                .limit(CANDIDATES).toList();
        if (free.isEmpty()) {
            return null;
        }
        Instant now = Instant.now();
        List<DeliveryPhoto> pages = photos.findByDeliveries(List.of(deliveryId)).stream()
                .filter(p -> p.getKind() == DeliveryPhotoKind.DOCUMENT && !p.isExpired(now)).limit(PAGES).toList();
        if (pages.isEmpty()) {
            return null;
        }
        String key = key(pages, free, taken);
        if (key.equals(delivery.getInvoiceAiKey())) {
            return null;
        }
        List<DeliveryInvoicePicker.Photo> files = new java.util.ArrayList<>();
        for (DeliveryPhoto page : pages) {
            byte[] content = photoContent.load(page);
            if (content == null) {
                return null;
            }
            files.add(new DeliveryInvoicePicker.Photo(content, page.getContentType()));
        }
        List<DeliveryInvoicePicker.Candidate> candidates = new java.util.ArrayList<>();
        for (int i = 0; i < free.size(); i++) {
            KsefInvoice invoice = free.get(i);
            candidates.add(new DeliveryInvoicePicker.Candidate(i + 1, invoice.getInvoiceNumber(),
                    invoice.getIssueDate(), invoiceService.supplyDate(invoice), taken.contains(invoice.getId()),
                    invoice.getDeliveryNotes().stream().sorted().toList(),
                    invoice.getNetAmount(), invoice.getGrossAmount(), lines(invoice.getId())));
        }
        return new Question(delivery.getStoreId(), key, files,
                free.stream().map(KsefInvoice::getId).toList(), candidates);
    }

    /** Odpowiedź modelu: zapamiętane pytanie, a przy pewnym wyborze wolnej faktury jej przypięcie. */
    private boolean apply(UUID deliveryId, Question question, DeliveryInvoicePicker.Pick pick) {
        Delivery delivery = deliveries.findById(deliveryId).orElse(null);
        if (delivery == null) {
            return false;
        }
        String reason = pick.reason() == null ? null : pick.no() > 0 && !pick.certain()
                ? "Niepewne: " + pick.reason() : pick.reason();
        delivery.invoiceAiChecked(question.key(), reason);
        if (pick.no() < 1 || !pick.certain() || delivery.getKsefInvoiceId() != null || delivery.isCancelled()
                || !delivery.isForEntry()) {
            return false;
        }
        UUID invoiceId = question.invoiceIds().get(pick.no() - 1);
        List<KsefInvoice> chosen = invoices.findAllById(List.of(invoiceId));
        if (chosen.isEmpty()) {
            return false;
        }
        if (!invoiceService.taken(chosen).isEmpty()) {
            // Refaktura innej dostawy z tego dnia obejmuje też tę WZ: wejdzie razem z tamtą.
            if (question.candidates().get(pick.no() - 1).taken()) {
                delivery.sharedInvoice(invoiceId);
            }
            return false;
        }
        delivery.invoiceByAi(invoiceId, pick.reason());
        if (DeliveryProgressService.needsCorrection(delivery)) {
            invoiceService.matchCorrection(delivery);
        }
        return true;
    }

    /** Pozycje z XML (bez stanu przed korektą); puste, gdy XML jeszcze nie pobrany albo nieczytelny. */
    private List<DeliveryInvoicePicker.Line> lines(UUID invoiceId) {
        return xmlFiles.findById(invoiceId).map(xml -> {
            try {
                return reader.read(xml.getContent()).lines().stream().filter(line -> !line.beforeCorrection())
                        .limit(LINES)
                        .map(line -> new DeliveryInvoicePicker.Line(line.name(), line.quantity(), line.unit()))
                        .toList();
            } catch (RuntimeException e) {
                return List.<DeliveryInvoicePicker.Line>of();
            }
        }).orElse(List.of());
    }

    /** Zdjęcia i zestaw faktur, o które pytamy: nowa faktura albo zajęcie jednej przez inną dostawę zmienia klucz. */
    private static String key(List<DeliveryPhoto> pages, List<KsefInvoice> free, Set<UUID> taken) {
        String text = String.join(",", pages.stream().map(page -> page.getId().toString()).toList()) + ":" + String.join(",",
                free.stream().map(invoice -> invoice.getId() + (taken.contains(invoice.getId()) ? "*" : ""))
                        .sorted().toList());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
