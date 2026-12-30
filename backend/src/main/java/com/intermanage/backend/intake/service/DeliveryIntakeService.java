package com.intermanage.backend.intake.service;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.ai.component.AiUsageMeter;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.component.ObjectStorage;
import com.intermanage.backend.common.component.PdfPages;
import com.intermanage.backend.common.component.PrivateObjectStorage;
import com.intermanage.backend.common.component.ScanFiles;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.intake.component.DeliveryDocumentReader;
import com.intermanage.backend.intake.dto.DeliveryPage;
import com.intermanage.backend.intake.dto.DeliveryPhotoResponse;
import com.intermanage.backend.intake.dto.DeliveryRequest;
import com.intermanage.backend.intake.dto.DeliveryResponse;
import com.intermanage.backend.intake.dto.DeliveryScanResponse;
import com.intermanage.backend.intake.entity.Delivery;
import com.intermanage.backend.intake.entity.DeliveryCategory;
import com.intermanage.backend.intake.entity.DeliveryKind;
import com.intermanage.backend.intake.entity.DeliveryPhoto;
import com.intermanage.backend.intake.entity.DeliveryPhotoKind;
import com.intermanage.backend.intake.entity.DeliveryStatus;
import com.intermanage.backend.intake.entity.EntryState;
import com.intermanage.backend.intake.mapper.DeliveryMapper;
import com.intermanage.backend.intake.repository.DeliveryPhotoRepository;
import com.intermanage.backend.intake.repository.DeliveryRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.repository.SupplierRepository;

/**
 * Przyjęcie dostaw: zgłoszenie z telefonu (zdjęcia, dostawca z odczytu AI, rozbieżności, temperatura) i potwierdzenie
 * drugiej linii. Na razie tylko w sklepie w trybie testowym ({@code stores.test_mode}).
 */
@Service
public class DeliveryIntakeService {

    private static final Logger log = LoggerFactory.getLogger(DeliveryIntakeService.class);

    /** Zdjęcia dostaw żyją 60 dni (w R2 reguła cyklu życia na prefiksie {@link #KEY_PREFIX}). */
    public static final Duration PHOTO_TTL = Duration.ofDays(60);
    public static final String KEY_PREFIX = "dostawy/";
    static final Duration PHOTO_URL_VALIDITY = Duration.ofMinutes(20);
    /** Zdjęcia wysłane bez dostawy (telefon jej nie wysłał) znikają po dobie. */
    static final Duration ORPHAN_TTL = Duration.ofDays(1);
    /** Ile dni wstecz pokazuje lista dostaw. */
    static final int DEFAULT_DAYS = 30;
    /** Norma przyjęcia: towar chłodzony najwyżej 8 °C, mrożony najwyżej -15 °C (-18 °C z tolerancją transportu). */
    public static final BigDecimal CHILLED_MAX = new BigDecimal("8");
    public static final BigDecimal FROZEN_MAX = new BigDecimal("-15");
    /** Dostaw na jednej stronie listy „Nowe dostawy” (karty ze zdjęciami są duże). */
    static final int PAGE_SIZE = 20;
    static final Set<String> VIEWS = Set.of("NEW", "OPEN", "ENTERED", "COST", "FREE", "BASE", "CANCELLED");
    private static final Sort NEWEST = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final DeliveryRepository deliveries;
    private final DeliveryPhotoRepository photos;
    private final StoreRepository stores;
    private final SupplierRepository suppliers;
    private final AppUserRepository users;
    private final DeliveryDocumentReader reader;
    private final PrivateObjectStorage storage;
    private final DeliveryMapper mapper;
    private final TransactionTemplate transaction;
    private final DeliveryProgressService progress;
    private final ApplicationEventPublisher events;

    /** Druga linia potwierdziła dostawę: po zapisie serwer szuka jej faktury. */
    public record DeliveryConfirmed(UUID storeId, UUID deliveryId) {
    }

    /** Magazynier zgłosił nową dostawę z telefonu (ponowiona wysyłka tej samej dostawy już nie). */
    public record DeliverySubmitted(UUID storeId, UUID deliveryId) {
    }

    public DeliveryIntakeService(DeliveryRepository deliveries, DeliveryPhotoRepository photos, StoreRepository stores,
            SupplierRepository suppliers, AppUserRepository users, DeliveryDocumentReader reader,
            PrivateObjectStorage storage, DeliveryMapper mapper, TransactionTemplate transaction,
            DeliveryProgressService progress, ApplicationEventPublisher events) {
        this.progress = progress;
        this.events = events;
        this.deliveries = deliveries;
        this.photos = photos;
        this.stores = stores;
        this.suppliers = suppliers;
        this.users = users;
        this.reader = reader;
        this.storage = storage;
        this.mapper = mapper;
        this.transaction = transaction;
    }

    /**
     * Zdjęcie dokumentu: zapis i od razu odczyt sprzedawcy małym modelem. Odczyt idzie poza transakcją; gdy się nie
     * uda, zdjęcie zostaje, a magazynier wybiera dostawcę sam.
     */
    public DeliveryScanResponse scan(UUID storeId, MultipartFile file, UUID userId) {
        Store store = testStore(storeId);
        byte[] content = ScanFiles.content(file);
        String type = imageType(content);
        UUID photoId = transaction.execute(status -> save(storeId, DeliveryPhotoKind.DOCUMENT, type, content, userId));
        DeliveryDocumentReader.Reading reading = null;
        boolean failed = false;
        if (reader.available()) {
            try {
                reading = AiUsageMeter.call(AiUsageMeter.scope(storeId, userId), () -> reader.read(content, type));
            } catch (Exception e) {
                log.warn("Nie udało się odczytać dokumentu dostawy {}", photoId, e);
                failed = true;
            }
        } else {
            failed = true;
        }
        DeliveryDocumentReader.Reading read = reading;
        boolean readFailed = failed;
        return transaction.execute(status -> {
            DeliveryPhoto photo = photos.findById(photoId).orElseThrow();
            Supplier supplier = null;
            if (read != null) {
                String nip = read.sellerNip() != null && !read.sellerNip().equals(store.getNip()) ? read.sellerNip()
                        : null;
                photo.read(nip, read.sellerName(), read.documentNumber(), read.documentDate());
                photo.rotate(read.rotation());
                supplier = match(storeId, nip, read.sellerName());
            }
            return mapper.toScan(photo, supplier, readFailed);
        });
    }

    /**
     * Zdjęcie palety albo otwartej paczki; też dokumentu bez odczytu AI (zrobione bez sieci i wysłane z kolejki, gdy
     * magazynier już wybrał dostawcę).
     */
    @Transactional
    public DeliveryPhotoResponse photo(UUID storeId, MultipartFile file, DeliveryPhotoKind kind, UUID userId) {
        testStore(storeId);
        if (kind == null) {
            throw ApiException.badRequest("Podaj, co jest na zdjęciu");
        }
        byte[] content = ScanFiles.content(file);
        return new DeliveryPhotoResponse(save(storeId, kind, imageType(content), content, userId));
    }

    /**
     * Wysłanie dostawy z kolejki telefonu. Ta sama dostawa wysłana drugi raz (ponowienie po zerwanym połączeniu)
     * zwraca zapisaną.
     */
    @Transactional
    public DeliveryResponse submit(UUID storeId, DeliveryRequest request, AppUserPrincipal principal) {
        testStore(storeId);
        Delivery existing = deliveries.findById(request.id()).orElse(null);
        if (existing != null) {
            if (!existing.getStoreId().equals(storeId)) {
                throw ApiException.conflict("Ta dostawa jest już zapisana w innym sklepie");
            }
            return response(existing, photos.findByDeliveries(List.of(existing.getId())), principal);
        }
        Supplier supplier = null;
        if (request.supplierId() != null) {
            supplier = suppliers.findInStore(storeId, request.supplierId())
                    .orElseThrow(() -> field("supplierId", "Nie ma takiego dostawcy w sklepie"));
        }
        String name = blankToNull(request.supplierName());
        String nip = nip(request.supplierNip());
        String description = blankToNull(request.description());
        if (request.kind() == DeliveryKind.INVOICE) {
            throw field("kind", "Dostawę z faktury tworzy sama faktura z KSeF");
        }
        if (request.kind() == DeliveryKind.DOCUMENT && supplier == null && name == null) {
            throw field("supplierName", "Wybierz dostawcę z listy albo wpisz jego nazwę");
        }
        if (request.kind() == DeliveryKind.COURIER && supplier == null && name == null && description == null) {
            throw field("description", "Wpisz, co przyszło, albo wybierz dostawcę");
        }
        boolean quantitiesMatch = !Boolean.FALSE.equals(request.quantitiesMatch());
        if (!quantitiesMatch) {
            if (request.discrepancyResolution() == null) {
                throw field("discrepancyResolution", "Wybierz, czy będzie korekta, czy faktura z mniejszą ilością");
            }
            if (blankToNull(request.discrepancyNote()) == null) {
                throw field("discrepancyNote", "Opisz, czego brakuje albo co jest uszkodzone");
            }
        }
        List<DeliveryPhoto> attached = attachable(storeId, request.photoIds());
        if (attached.isEmpty()) {
            throw field("photoIds", "Dodaj zdjęcie dostawy");
        }
        Delivery delivery = new Delivery(request.id(), storeId, request.kind(),
                users.getReferenceById(principal.getId()));
        if (request.category() != null) {
            delivery.categorize(request.category());
        }
        delivery.supplier(supplier, supplier != null ? null : name, supplier != null ? null : nip,
                supplier != null && Boolean.TRUE.equals(request.supplierRecognized()));
        delivery.document(blankToNull(request.documentNumber()), request.documentDate());
        delivery.describe(description);
        delivery.quantities(quantitiesMatch, blankToNull(request.discrepancyNote()),
                request.discrepancyResolution());
        delivery.temperatures(scale(request.chilledTemperature()), scale(request.frozenTemperature()));
        Delivery saved = deliveries.saveAndFlush(delivery);
        Map<UUID, Integer> rotations = request.photoRotations() == null ? Map.of() : request.photoRotations();
        attached.forEach(photo -> {
            photo.attach(saved);
            Integer rotation = rotations.get(photo.getId());
            if (rotation != null) {
                photo.rotate(rotation(rotation));
            }
        });
        events.publishEvent(new DeliverySubmitted(storeId, saved.getId()));
        return response(saved, attached, principal);
    }

    /** Plik skanu: zdjęcie albo PDF. */
    public record ScannedFile(String contentType, byte[] content) {
    }

    /** WZ zeskanowany w Zakupie mięsa: id skanu, pliki (strony po kolei) i odczyt (dostawca z listy albo nazwa i NIP z dokumentu). */
    public record ScannedDocument(UUID id, UUID storeId, List<ScannedFile> files, UUID supplierId,
            String supplierName, String supplierNip, String documentNumber, LocalDate documentDate, UUID userId) {
    }

    /**
     * Dostawa „Do potwierdzenia” z WZ zeskanowanego w Zakupie mięsa (2026-12-18), tylko w sklepie w trybie testowym.
     * Id dostawy = id skanu. Zakład mięsny jest dostawcą, a fakturę wystawia baza SCA PR, więc fakturę przypina
     * refaktura bazy z kodem zakładu (okno „Kody z bazy”), jak u Krainy Ciast. Bez dostawcy i nazwy albo gdy ten
     * dokument tego dostawcy jest już zgłoszony (skan drugi raz, zgłoszenie z telefonu) dostawa nie powstaje.
     * Zdjęcie idzie do dostawy bez zmian, a z PDF-a każda strona jako osobne zdjęcie.
     */
    public void fromScannedDocument(ScannedDocument scan) {
        Store store = stores.findById(scan.storeId()).orElse(null);
        if (store == null || !store.isTestMode()) {
            return;
        }
        List<ScannedImage> pages = images(scan.id(), scan.files());
        transaction.executeWithoutResult(status -> {
            if (deliveries.existsById(scan.id())) {
                return;
            }
            Supplier supplier = scan.supplierId() == null ? null
                    : suppliers.findInStore(scan.storeId(), scan.supplierId()).orElse(null);
            String name = supplier != null ? null : blankToNull(scan.supplierName());
            String nip = supplier != null ? null : DeliveryInvoiceService.nip(scan.supplierNip());
            String number = blankToNull(scan.documentNumber());
            if (supplier == null && name == null || reported(scan.storeId(), supplier, nip, number)) {
                return;
            }
            Delivery delivery = new Delivery(scan.id(), scan.storeId(), DeliveryKind.DOCUMENT,
                    users.getReferenceById(scan.userId()));
            delivery.supplier(supplier, name, nip, supplier != null);
            delivery.document(number, scan.documentDate());
            Delivery saved = deliveries.saveAndFlush(delivery);
            attach(saved, pages, scan.userId());
        });
    }

    /**
     * Zdjęcia do dostawy ze skanu, która powstała bez nich (PDF sprzed 2026-12-19). {@code false} = dostawa ma już
     * zdjęcia albo pliku nie da się pokazać.
     */
    public boolean addScannedPages(UUID deliveryId, List<ScannedFile> files) {
        List<ScannedImage> pages = images(deliveryId, files);
        if (pages.isEmpty()) {
            return false;
        }
        return Boolean.TRUE.equals(transaction.execute(status -> {
            Delivery delivery = deliveries.findById(deliveryId).orElse(null);
            if (delivery == null || !photos.findByDeliveries(List.of(deliveryId)).isEmpty()) {
                return false;
            }
            attach(delivery, pages, delivery.getCreatedBy().getId());
            return true;
        }));
    }

    private record ScannedImage(String contentType, byte[] content) {
    }

    private static List<ScannedImage> images(UUID scanId, List<ScannedFile> files) {
        return files.stream().flatMap(file -> images(scanId, file.contentType(), file.content()).stream()).toList();
    }

    /** Skan jako zdjęcia: zdjęcie bez zmian, PDF po stronie. PDF, którego nie da się otworzyć = bez zdjęć. */
    private static List<ScannedImage> images(UUID scanId, String contentType, byte[] content) {
        if (contentType == null) {
            return List.of();
        }
        if (contentType.startsWith("image/")) {
            return List.of(new ScannedImage(contentType, content));
        }
        try {
            return PdfPages.jpegs(content).stream().map(page -> new ScannedImage("image/jpeg", page)).toList();
        } catch (IOException | RuntimeException e) {
            log.warn("Nie udało się zamienić skanu {} na zdjęcia dostawy", scanId, e);
            return List.of();
        }
    }

    private void attach(Delivery delivery, List<ScannedImage> pages, UUID userId) {
        for (ScannedImage page : pages) {
            UUID photoId = save(delivery.getStoreId(), DeliveryPhotoKind.DOCUMENT, page.contentType(),
                    page.content(), userId);
            photos.findById(photoId).orElseThrow().attach(delivery);
        }
    }

    /** Ten numer dokumentu tego sprzedawcy zgłoszony w ostatnich 14 dniach (bez anulowanych). */
    private boolean reported(UUID storeId, Supplier supplier, String nip, String number) {
        if (number == null) {
            return false;
        }
        String sellerNip = supplier != null ? DeliveryInvoiceService.nip(supplier.getNip()) : nip;
        Instant now = Instant.now();
        return deliveries.findNumberedBetween(storeId, now.minus(Duration.ofDays(14)), now.plusSeconds(60)).stream()
                .filter(other -> supplier != null && other.getSupplier() != null
                        && other.getSupplier().getId().equals(supplier.getId())
                        || sellerNip != null && sellerNip.equals(DeliveryInvoiceService.sellerNip(other)))
                .anyMatch(other -> DeliveryInvoiceService.sameNumber(number, other.getDocumentNumber()));
    }

    @Transactional(readOnly = true)
    public List<DeliveryResponse> list(UUID storeId, Integer days, AppUserPrincipal principal) {
        testStore(storeId);
        int range = days == null ? DEFAULT_DAYS : Math.clamp(days, 1, 366);
        List<Delivery> found = deliveries.findSince(storeId, Instant.now().minus(Duration.ofDays(range)));
        return responses(found, principal);
    }

    /** Filtry listy „Nowe dostawy”; puste pola nie zawężają. Okres po dniu zgłoszenia (czas sklepu). */
    public record ListFilter(String view, String query, LocalDate from, LocalDate to, DeliveryKind kind,
            boolean discrepancy, boolean temperatureAlert, String stage) {
    }

    /** Strona listy z filtrami i liczbami dostaw w zakładkach przy tych samych filtrach. */
    @Transactional(readOnly = true)
    public DeliveryPage page(UUID storeId, ListFilter filter, int page, AppUserPrincipal principal) {
        testStore(storeId);
        if (!VIEWS.contains(filter.view())) {
            throw ApiException.badRequest("Nieznana zakładka listy dostaw");
        }
        if (filter.from() != null && filter.to() != null && filter.from().isAfter(filter.to())) {
            throw ApiException.badRequest("Data od jest późniejsza niż data do");
        }
        Specification<Delivery> common = Specification.allOf(DeliveryRepository.inStore(storeId),
                DeliveryRepository.matching(filter.query()), DeliveryRepository.ofKind(filter.kind()),
                DeliveryRepository.withIssue(filter.discrepancy(), filter.temperatureAlert(), CHILLED_MAX, FROZEN_MAX),
                DeliveryRepository.createdBetween(
                        filter.from() == null ? null : filter.from().atStartOfDay(StoreTime.ZONE).toInstant(),
                        filter.to() == null ? null : filter.to().plusDays(1).atStartOfDay(StoreTime.ZONE).toInstant()));
        Specification<Delivery> shown = common.and(DeliveryRepository.inView(filter.view()));
        if ("OPEN".equals(filter.view())) {
            shown = shown.and(DeliveryRepository.inStage(filter.stage()));
        }
        int number = Math.max(page, 0);
        Page<Delivery> found = deliveries.findAll(shown, PageRequest.of(number, PAGE_SIZE, NEWEST));
        DeliveryPage.Counts counts = new DeliveryPage.Counts(
                deliveries.count(common.and(DeliveryRepository.inView("NEW"))),
                deliveries.count(common.and(DeliveryRepository.inView("OPEN"))),
                deliveries.count(common.and(DeliveryRepository.inView("ENTERED"))),
                deliveries.count(common.and(DeliveryRepository.inView("COST"))),
                deliveries.count(common.and(DeliveryRepository.inView("FREE"))),
                deliveries.count(common.and(DeliveryRepository.inView("BASE"))),
                deliveries.count(common.and(DeliveryRepository.inView("CANCELLED"))));
        return new DeliveryPage(responses(found.getContent(), principal), number, found.hasNext(), counts);
    }

    @Transactional(readOnly = true)
    public DeliveryResponse get(UUID storeId, UUID id, AppUserPrincipal principal) {
        testStore(storeId);
        Delivery delivery = load(storeId, id);
        return response(delivery, photos.findByDeliveries(List.of(id)), principal);
    }

    /** Potwierdzenie drugiej linii: inna osoba niż ta, która zgłosiła (właściciel i Aderon mogą swoją). */
    @Transactional
    public DeliveryResponse confirm(UUID storeId, UUID id, AppUserPrincipal principal) {
        testStore(storeId);
        Delivery delivery = load(storeId, id);
        if (delivery.isCancelled()) {
            throw ApiException.conflict("Dostawa jest anulowana. Przywróć ją, żeby potwierdzić");
        }
        if (delivery.getStatus() != DeliveryStatus.NEW) {
            throw ApiException.conflict("Dostawa jest już potwierdzona");
        }
        if (!mayConfirm(delivery, principal)) {
            throw ApiException.conflict("Dostawę potwierdza inna osoba niż ta, która ją zgłosiła");
        }
        delivery.confirm(users.getReferenceById(principal.getId()), Instant.now());
        events.publishEvent(new DeliveryConfirmed(storeId, id));
        return response(delivery, photos.findByDeliveries(List.of(id)), principal);
    }

    /**
     * Czy dostawa zmieni kategorię ({@code false}: już w niej jest). Anulowaną trzeba najpierw przywrócić, a dostawa w
     * trakcie zapisu albo wprowadzona zostaje, bo jej faktura może już być w programie sklepu.
     */
    @Transactional(readOnly = true)
    public boolean changesCategory(UUID storeId, UUID id, DeliveryCategory category) {
        testStore(storeId);
        Delivery delivery = load(storeId, id);
        if (delivery.isCancelled()) {
            throw ApiException.conflict("Dostawa jest anulowana. Przywróć ją, żeby zmienić kategorię");
        }
        EntryState state = delivery.getEntryState();
        if (state == EntryState.ENTERED) {
            throw ApiException.conflict("Dostawa jest już wprowadzona. Kategorii nie da się zmienić");
        }
        if (state == EntryState.SAVING || state == EntryState.CLOSING) {
            throw ApiException.conflict("Dostawa jest właśnie wprowadzana. Zresetuj wprowadzanie, żeby zmienić kategorię");
        }
        return delivery.getCategory() != category;
    }

    /** Zmiana kategorii; potwierdzona dostawa, która wraca do zwykłych, od razu szuka faktury. */
    @Transactional
    public DeliveryResponse categorize(UUID storeId, UUID id, DeliveryCategory category, AppUserPrincipal principal) {
        Delivery delivery = load(storeId, id);
        delivery.categorize(category);
        if (delivery.isForEntry() && delivery.getStatus() == DeliveryStatus.CONFIRMED) {
            events.publishEvent(new DeliveryConfirmed(storeId, id));
        }
        return response(delivery, photos.findByDeliveries(List.of(id)), principal);
    }

    @Transactional
    public DeliveryResponse cancel(UUID storeId, UUID id, AppUserPrincipal principal) {
        testStore(storeId);
        Delivery delivery = load(storeId, id);
        if (!delivery.isCancelled()) {
            delivery.cancel(users.getReferenceById(principal.getId()), Instant.now());
        }
        return response(delivery, photos.findByDeliveries(List.of(id)), principal);
    }

    @Transactional
    public DeliveryResponse restore(UUID storeId, UUID id, AppUserPrincipal principal) {
        testStore(storeId);
        Delivery delivery = load(storeId, id);
        delivery.restore();
        return response(delivery, photos.findByDeliveries(List.of(id)), principal);
    }

    /** Obrót zdjęcia przy pokazywaniu i druku; plik się nie zmienia, więc każdy obrót da się cofnąć. */
    @Transactional
    public void rotatePhoto(UUID storeId, UUID photoId, int rotation) {
        testStore(storeId);
        photos.findInStore(storeId, photoId).orElseThrow(() -> ApiException.notFound("Nie znaleziono zdjęcia"))
                .rotate(rotation(rotation));
    }

    private static int rotation(int degrees) {
        if (degrees % 90 != 0) {
            throw ApiException.badRequest("Zdjęcie można obrócić tylko o 90, 180 albo 270 stopni");
        }
        return Math.floorMod(degrees, 360);
    }

    /** Zdjęcie do pokazania: z R2 podpisany adres, bez R2 sam plik. */
    @Transactional(readOnly = true)
    public StoredPhoto photoFile(UUID storeId, UUID photoId) {
        DeliveryPhoto photo = photos.findInStore(storeId, photoId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono zdjęcia"));
        if (photo.isExpired(Instant.now())) {
            throw ApiException.notFound("Zdjęcie usunięte po 60 dniach");
        }
        if (photo.getStorageKey() != null) {
            if (!storage.enabled()) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Serwer nie ma połączenia z plikami zdjęć");
            }
            return new StoredPhoto(photo.getContentType(), null,
                    storage.signedUrl(photo.getStorageKey(), PHOTO_URL_VALIDITY, null));
        }
        if (photo.getContent() == null) {
            throw ApiException.notFound("Zdjęcie usunięte po 60 dniach");
        }
        return new StoredPhoto(photo.getContentType(), photo.getContent(), null);
    }

    public record StoredPhoto(String contentType, byte[] content, String redirectUrl) {
    }

    /** Dostawy z temperaturą w okresie (rejestr temperatur przyjęć). */
    @Transactional(readOnly = true)
    public List<DeliveryResponse> temperatures(UUID storeId, LocalDate from, LocalDate to,
            AppUserPrincipal principal) {
        testStore(storeId);
        return responses(withTemperatures(storeId, from, to), principal);
    }

    @Transactional(readOnly = true)
    public List<Delivery> withTemperatures(UUID storeId, LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from)) {
            throw ApiException.badRequest("Podaj poprawny okres");
        }
        if (from.plusDays(400).isBefore(to)) {
            throw ApiException.badRequest("Okres najwyżej rok");
        }
        return deliveries.findWithTemperatures(storeId,
                from.atStartOfDay(StoreTime.ZONE).toInstant(),
                to.plusDays(1).atStartOfDay(StoreTime.ZONE).toInstant());
    }

    @Transactional(readOnly = true)
    public Store testStore(UUID storeId) {
        Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
        if (!store.isTestMode()) {
            throw ApiException.conflict("Przyjęcie dostaw działa na razie tylko w sklepie w trybie testowym. "
                    + "Włącza go właściciel w Ustawieniach, w sklepach.");
        }
        return store;
    }

    public static boolean temperatureAlert(Delivery delivery) {
        return delivery.getChilledTemperature() != null && delivery.getChilledTemperature().compareTo(CHILLED_MAX) > 0
                || delivery.getFrozenTemperature() != null
                        && delivery.getFrozenTemperature().compareTo(FROZEN_MAX) > 0;
    }

    /** Co noc: zdjęcia bez dostawy po dobie (dane techniczne) i pliki w bazie po 60 dniach. */
    @Scheduled(cron = "${app.intake.cleanup-cron:0 50 3 * * *}", zone = "Europe/Warsaw")
    @Transactional
    public void cleanUp() {
        Instant now = Instant.now();
        int orphans = photos.deleteOrphans(now.minus(ORPHAN_TTL));
        int expired = photos.dropExpiredContent(now);
        if (orphans > 0 || expired > 0) {
            log.info("Zdjęcia dostaw: {} bez dostawy usunięte, {} po terminie bez pliku", orphans, expired);
        }
    }

    private UUID save(UUID storeId, DeliveryPhotoKind kind, String type, byte[] content, UUID userId) {
        Instant expiresAt = Instant.now().plus(PHOTO_TTL);
        String key = null;
        byte[] stored = content;
        if (storage.enabled()) {
            key = KEY_PREFIX + storeId + "/" + UUID.randomUUID() + extension(type);
            try {
                storage.put(key, type, content);
            } catch (ObjectStorage.ObjectStorageException e) {
                log.warn("Nie udało się zapisać zdjęcia dostawy {} w R2", key, e);
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                        "Nie udało się zapisać zdjęcia na serwerze plików. Spróbuj ponownie za chwilę");
            }
            stored = null;
        }
        return photos.save(new DeliveryPhoto(storeId, kind, type, content.length, key, stored, expiresAt,
                users.getReferenceById(userId))).getId();
    }

    /** Zdjęcia z tego sklepu, jeszcze bez dostawy; cudze i już przypięte = 400. */
    private List<DeliveryPhoto> attachable(UUID storeId, List<UUID> ids) {
        List<DeliveryPhoto> found = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (UUID id : ids) {
            if (id == null || !seen.add(id)) {
                continue;
            }
            DeliveryPhoto photo = photos.findInStore(storeId, id)
                    .orElseThrow(() -> field("photoIds", "Zdjęcie nie zostało wysłane. Dodaj je jeszcze raz"));
            if (photo.getDelivery() != null) {
                throw field("photoIds", "Zdjęcie jest już przy innej dostawie");
            }
            found.add(photo);
        }
        return found;
    }

    /**
     * Dostawca po NIP-ie (też źle odczytanym w jednej cyfrze), a bez niego po tej samej nazwie
     * ({@link SupplierNames#same}).
     */
    private Supplier match(UUID storeId, String nip, String name) {
        if (nip != null) {
            List<Supplier> byNip = suppliers.findByNip(storeId, nip);
            if (byNip.isEmpty()) {
                byNip = suppliers.findByMisreadNip(storeId, nip);
            }
            if (!byNip.isEmpty()) {
                return byNip.getFirst();
            }
        }
        List<Supplier> byName = suppliers.findByStore(storeId).stream()
                .filter(supplier -> SupplierNames.same(supplier.getName(), name)).toList();
        return byName.size() == 1 ? byName.getFirst() : null;
    }

    private List<DeliveryResponse> responses(List<Delivery> found, AppUserPrincipal principal) {
        Map<UUID, List<DeliveryPhoto>> byDelivery = found.isEmpty() ? Map.of()
                : photos.findByDeliveries(found.stream().map(Delivery::getId).toList()).stream()
                        .collect(Collectors.groupingBy(photo -> photo.getDelivery().getId()));
        Map<UUID, DeliveryResponse.Progress> progressOf = found.isEmpty() ? Map.of()
                : progress.progress(found.getFirst().getStoreId(), found);
        return found.stream().map(delivery -> response(delivery, byDelivery.getOrDefault(delivery.getId(), List.of()),
                principal, progressOf.get(delivery.getId()))).toList();
    }

    /** Dostawa po zmianie w innym serwisie (faktura, wprowadzanie). */
    @Transactional(readOnly = true)
    public DeliveryResponse response(UUID storeId, UUID id, AppUserPrincipal principal) {
        return response(load(storeId, id), photos.findByDeliveries(List.of(id)), principal);
    }

    private DeliveryResponse response(Delivery delivery, List<DeliveryPhoto> deliveryPhotos,
            AppUserPrincipal principal) {
        return response(delivery, deliveryPhotos, principal,
                progress.progress(delivery.getStoreId(), List.of(delivery)).get(delivery.getId()));
    }

    private DeliveryResponse response(Delivery delivery, List<DeliveryPhoto> deliveryPhotos,
            AppUserPrincipal principal, DeliveryResponse.Progress deliveryProgress) {
        Instant now = Instant.now();
        List<DeliveryResponse.Photo> photoList = deliveryPhotos.stream()
                .map(photo -> mapper.toPhoto(photo, photo.isExpired(now) ? null
                        : "/api/stores/" + delivery.getStoreId() + "/deliveries/photos/" + photo.getId()))
                .toList();
        String status = delivery.isCancelled() ? "CANCELLED" : delivery.getStatus().name();
        boolean canConfirm = !delivery.isCancelled() && delivery.getStatus() == DeliveryStatus.NEW
                && mayConfirm(delivery, principal);
        return mapper.toResponse(delivery, status, temperatureAlert(delivery), photoList, canConfirm,
                deliveryProgress);
    }

    /** Dostawy z faktury nikt nie zgłaszał (konto przy niej to osoba, która włączyła dostawcę), więc potwierdza każdy. */
    private static boolean mayConfirm(Delivery delivery, AppUserPrincipal principal) {
        return principal.administers() || delivery.getKind() == DeliveryKind.INVOICE
                || !delivery.getCreatedBy().getId().equals(principal.getId());
    }

    private Delivery load(UUID storeId, UUID id) {
        return deliveries.findInStore(storeId, id).orElseThrow(() -> ApiException.notFound("Nie znaleziono dostawy"));
    }

    private static String imageType(byte[] content) {
        String type = ScanFiles.contentType(content);
        if (type == null || !type.startsWith("image/")) {
            throw ApiException.badRequest("Wyślij zdjęcie (JPG, PNG albo WEBP)");
        }
        return type;
    }

    private static String extension(String type) {
        return switch (type) {
            case "image/png" -> ".png";
            case "image/webp" -> ".webp";
            default -> ".jpg";
        };
    }

    /** NIP wpisany ręcznie: pusty = brak, inaczej 10 cyfr (bez sprawdzania sumy, dostawca bywa zagraniczny). */
    private static String nip(String value) {
        String digits = value == null ? "" : value.replaceAll("[\\s-]", "");
        if (digits.isEmpty()) {
            return null;
        }
        if (!digits.matches("\\d{10}")) {
            throw field("supplierNip", "NIP to 10 cyfr");
        }
        return digits;
    }

    private static BigDecimal scale(BigDecimal value) {
        return value == null ? null : value.setScale(1, RoundingMode.HALF_UP);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static ApiException field(String field, String message) {
        return ApiException.badRequest(message).withProperty("errors", Map.of(field, message));
    }
}
