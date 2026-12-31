package com.intermanage.backend.intake.repository;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.intake.entity.Delivery;
import com.intermanage.backend.intake.entity.DeliveryCategory;
import com.intermanage.backend.intake.entity.DeliveryKind;
import com.intermanage.backend.intake.entity.DeliveryStatus;
import com.intermanage.backend.intake.entity.EntryState;
import com.intermanage.backend.supplier.entity.Supplier;

import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;

public interface DeliveryRepository extends JpaRepository<Delivery, UUID>, JpaSpecificationExecutor<Delivery> {

    /** Strona listy „Nowe dostawy” z dostawcą i osobami od razu (bez zapytania na każdą kartę). */
    @Override
    @EntityGraph(attributePaths = {"supplier", "createdBy", "confirmedBy", "cancelledBy"})
    Page<Delivery> findAll(Specification<Delivery> spec, Pageable pageable);

    static Specification<Delivery> inStore(UUID storeId) {
        return (root, query, cb) -> cb.equal(root.get("storeId"), storeId);
    }

    /**
     * Zakładka listy: NEW do potwierdzenia, OPEN potwierdzone niewprowadzone, ENTERED wprowadzone przez serwer,
     * CANCELLED anulowane. Te trzy pierwsze tylko ze zwykłymi dostawami; COST, FREE i BASE to nieanulowane dostawy tej
     * kategorii, potwierdzone i nie.
     */
    static Specification<Delivery> inView(String view) {
        return (root, query, cb) -> {
            Predicate active = cb.isNull(root.get("cancelledAt"));
            Predicate standard = cb.equal(root.get("category"), DeliveryCategory.STANDARD);
            Predicate confirmed = cb.equal(root.get("status"), DeliveryStatus.CONFIRMED);
            Predicate entered = cb.equal(root.get("entryState"), EntryState.ENTERED);
            return switch (view) {
                case "NEW" -> cb.and(active, standard, cb.equal(root.get("status"), DeliveryStatus.NEW));
                case "OPEN" -> cb.and(active, standard, confirmed,
                        cb.or(cb.isNull(root.get("entryState")), cb.not(entered)));
                case "ENTERED" -> cb.and(active, standard, confirmed, entered);
                case "COST", "FREE", "BASE" -> cb.and(active,
                        cb.equal(root.get("category"), DeliveryCategory.valueOf(view)));
                case "CANCELLED" -> cb.isNotNull(root.get("cancelledAt"));
                default -> throw new IllegalArgumentException(view);
            };
        };
    }

    /**
     * Etap potwierdzonej dostawy w zakładce „Do wprowadzenia”: WAITING_INVOICE bez faktury, READY z fakturą przed
     * wprowadzaniem (też czeka na korektę albo faktura już wprowadzona), PREVIEW, IN_PROGRESS (zapis i zamykanie),
     * PROBLEM (błąd albo wprowadzanie ręczne).
     */
    static Specification<Delivery> inStage(String stage) {
        return (root, query, cb) -> {
            if (stage == null || stage.isBlank()) {
                return null;
            }
            return switch (stage) {
                case "WAITING_INVOICE" -> cb.and(cb.isNull(root.get("entryState")),
                        cb.isNull(root.get("ksefInvoiceId")));
                case "READY" -> cb.and(cb.isNull(root.get("entryState")), cb.isNotNull(root.get("ksefInvoiceId")));
                case "PREVIEW" -> cb.equal(root.get("entryState"), EntryState.PREVIEW);
                case "IN_PROGRESS" -> root.get("entryState").in(EntryState.SAVING, EntryState.CLOSING);
                case "PROBLEM" -> root.get("entryState").in(EntryState.FAILED, EntryState.MANUAL);
                default -> null;
            };
        };
    }

    static Specification<Delivery> ofKind(DeliveryKind kind) {
        return (root, query, cb) -> kind == null ? null : cb.equal(root.get("kind"), kind);
    }

    /** Tylko z rozbieżnością ilości albo z temperaturą poza normą. */
    static Specification<Delivery> withIssue(boolean discrepancy, boolean temperature,
            java.math.BigDecimal chilledMax, java.math.BigDecimal frozenMax) {
        return (root, query, cb) -> {
            Predicate result = null;
            if (discrepancy) {
                result = cb.isFalse(root.get("quantitiesMatch"));
            }
            if (temperature) {
                Predicate alert = cb.or(cb.greaterThan(root.get("chilledTemperature"), chilledMax),
                        cb.greaterThan(root.get("frozenTemperature"), frozenMax));
                result = result == null ? alert : cb.and(result, alert);
            }
            return result;
        };
    }

    /** Zgłoszone od {@code from} (włącznie) do {@code to} (bez). */
    static Specification<Delivery> createdBetween(Instant from, Instant to) {
        return (root, query, cb) -> {
            Predicate after = from == null ? null : cb.greaterThanOrEqualTo(root.get("createdAt"), from);
            Predicate before = to == null ? null : cb.lessThan(root.get("createdAt"), to);
            if (after == null) {
                return before;
            }
            return before == null ? after : cb.and(after, before);
        };
    }

    /**
     * Każde słowo jako fragment: nazwy lub NIP-u dostawcy (z listy albo wpisanego), numeru dokumentu, opisu,
     * uwagi o rozbieżności albo osoby, która zgłosiła; bez wielkości liter.
     */
    static Specification<Delivery> matching(String text) {
        return (root, query, cb) -> {
            if (text == null || text.isBlank()) {
                return null;
            }
            Join<Delivery, Supplier> supplier = root.join("supplier", JoinType.LEFT);
            Join<Delivery, AppUser> createdBy = root.join("createdBy", JoinType.LEFT);
            return cb.and(Arrays.stream(text.trim().toLowerCase().split("\\s+"))
                    .map(word -> "%" + word.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%")
                    .map(pattern -> cb.or(
                            cb.like(cb.lower(supplier.get("name")), pattern, '\\'),
                            cb.like(cb.lower(supplier.get("nip")), pattern, '\\'),
                            cb.like(cb.lower(root.get("supplierName")), pattern, '\\'),
                            cb.like(cb.lower(root.get("supplierNip")), pattern, '\\'),
                            cb.like(cb.lower(root.get("documentNumber")), pattern, '\\'),
                            cb.like(cb.lower(root.get("description")), pattern, '\\'),
                            cb.like(cb.lower(root.get("discrepancyNote")), pattern, '\\'),
                            cb.like(cb.lower(createdBy.get("displayName")), pattern, '\\')))
                    .toArray(Predicate[]::new));
        };
    }

    @Query("select d from Delivery d where d.id = :id and d.storeId = :storeId")
    @EntityGraph(attributePaths = {"supplier", "createdBy", "confirmedBy", "cancelledBy"})
    Optional<Delivery> findInStore(UUID storeId, UUID id);

    /** Dostawy sklepu od {@code from}, najnowsze najpierw. */
    @Query("select d from Delivery d where d.storeId = :storeId and d.createdAt >= :from order by d.createdAt desc")
    @EntityGraph(attributePaths = {"supplier", "createdBy", "confirmedBy", "cancelledBy"})
    List<Delivery> findSince(UUID storeId, Instant from);

    /** Dostawy sklepu z numerem dokumentu zgłoszone w okresie (bez anulowanych), do rozpoznania zgłoszonej drugi raz. */
    @Query("""
            select d from Delivery d where d.storeId = :storeId and d.cancelledAt is null
            and d.documentNumber is not null and d.createdAt >= :from and d.createdAt < :to""")
    @EntityGraph(attributePaths = {"supplier", "createdBy"})
    List<Delivery> findNumberedBetween(UUID storeId, Instant from, Instant to);

    /** Dostawy z temperaturą w okresie, do rejestru temperatur, najstarsze najpierw (bez anulowanych). */
    @Query("""
            select d from Delivery d where d.storeId = :storeId and d.cancelledAt is null
            and d.createdAt >= :from and d.createdAt < :to
            and (d.chilledTemperature is not null or d.frozenTemperature is not null)
            order by d.createdAt""")
    @EntityGraph(attributePaths = {"supplier", "createdBy"})
    List<Delivery> findWithTemperatures(UUID storeId, Instant from, Instant to);

    /** Potwierdzone dostawy sklepów w trybie testowym bez faktury (do dopasowania), od {@code from}. */
    @Query("""
            select d from Delivery d where d.cancelledAt is null and d.ksefInvoiceId is null
            and d.category = com.intermanage.backend.intake.entity.DeliveryCategory.STANDARD
            and d.status = com.intermanage.backend.intake.entity.DeliveryStatus.CONFIRMED and d.createdAt >= :from
            and d.storeId in (select s.id from Store s where s.testMode = true)""")
    @EntityGraph(attributePaths = {"supplier"})
    List<Delivery> findWithoutInvoice(Instant from);

    /** Dostawy z rozbieżnością „korekta”, które mają fakturę, a jeszcze nie korektę. */
    @Query("""
            select d from Delivery d where d.cancelledAt is null and d.ksefInvoiceId is not null
            and d.correctionInvoiceId is null and d.quantitiesMatch = false
            and d.category = com.intermanage.backend.intake.entity.DeliveryCategory.STANDARD
            and d.discrepancyResolution = com.intermanage.backend.intake.entity.DiscrepancyResolution.CORRECTION
            and d.createdAt >= :from and d.storeId in (select s.id from Store s where s.testMode = true)""")
    List<Delivery> findWaitingForCorrection(Instant from);

    /** Niewprowadzone dostawy sklepów testowych zgłoszone przed {@code before}, jeszcze bez powiadomienia SLA. */
    @Query("""
            select d from Delivery d where d.cancelledAt is null and d.slaNotifiedAt is null
            and d.category = com.intermanage.backend.intake.entity.DeliveryCategory.STANDARD
            and (d.entryState is null or d.entryState <> com.intermanage.backend.intake.entity.EntryState.ENTERED)
            and d.createdAt < :before and d.createdAt >= :from
            and d.storeId in (select s.id from Store s where s.testMode = true)""")
    @EntityGraph(attributePaths = {"supplier"})
    List<Delivery> findOverdue(Instant from, Instant before);

    /** Zwykłe dostawy sklepu, których wprowadzanie stoi: podgląd do sprawdzenia, błąd albo wprowadzenie ręczne. */
    @Query("""
            select d from Delivery d where d.storeId = :storeId and d.cancelledAt is null and d.createdAt >= :from
            and d.category = com.intermanage.backend.intake.entity.DeliveryCategory.STANDARD
            and d.entryState in (com.intermanage.backend.intake.entity.EntryState.PREVIEW,
                com.intermanage.backend.intake.entity.EntryState.FAILED,
                com.intermanage.backend.intake.entity.EntryState.MANUAL)
            order by d.createdAt""")
    @EntityGraph(attributePaths = {"supplier"})
    List<Delivery> findStopped(UUID storeId, Instant from);

    /** Numery WZ na fakturach przypiętych do dostaw sklepu zgłoszonych w okresie (faktura za kilka WZ). */
    @Query("""
            select d.id as deliveryId, i.sellerNip as sellerNip, n as note
            from Delivery d join KsefInvoice i on i.id = d.ksefInvoiceId join i.deliveryNotes n
            where d.storeId = :storeId and d.cancelledAt is null and i.sellerNip in :sellerNips
            and d.createdAt >= :from and d.createdAt < :to""")
    List<LinkedNote> findLinkedNotes(UUID storeId, Collection<String> sellerNips, Instant from, Instant to);

    interface LinkedNote {
        UUID getDeliveryId();

        String getSellerNip();

        String getNote();
    }

    /** Numery faktur przypiętych do dostaw sklepu zgłoszonych w okresie (drugie zgłoszenie z numerem faktury). */
    @Query("""
            select d.id as deliveryId, i.sellerNip as sellerNip, i.invoiceNumber as invoiceNumber
            from Delivery d join KsefInvoice i on i.id = d.ksefInvoiceId
            where d.storeId = :storeId and d.cancelledAt is null and i.sellerNip in :sellerNips
            and d.createdAt >= :from and d.createdAt < :to""")
    List<LinkedInvoice> findLinkedInvoices(UUID storeId, Collection<String> sellerNips, Instant from, Instant to);

    interface LinkedInvoice {
        UUID getDeliveryId();

        String getSellerNip();

        String getInvoiceNumber();
    }

    /** Dostawy (bez anulowanych) z tą fakturą albo korektą, do blokady podwójnego przypięcia. */
    @Query("""
            select d from Delivery d where d.cancelledAt is null
            and (d.ksefInvoiceId in :invoiceIds or d.correctionInvoiceId in :invoiceIds)""")
    List<Delivery> findByInvoices(Collection<UUID> invoiceIds);

    /**
     * Faktury, z których sklep miał już dostawę „z faktury”, także anulowaną: anulowana nie wraca co 5 minut jako nowa.
     */
    @Query("""
            select d.ksefInvoiceId from Delivery d where d.storeId = :storeId
            and d.kind = com.intermanage.backend.intake.entity.DeliveryKind.INVOICE
            and d.ksefInvoiceId in :invoiceIds""")
    List<UUID> findInvoiceKindInvoices(UUID storeId, Collection<UUID> invoiceIds);

    Optional<Delivery> findByXmlQueueItemId(UUID xmlQueueItemId);

    List<Delivery> findByCloseJobId(UUID closeJobId);

    List<Delivery> findByPriceFileId(UUID priceFileId);

    /** Dostawy w kolejce zamknięć (wszystkie sklepy), od najdawniej czekającej. */
    @Query("""
            select d from Delivery d where d.closeQueuedAt is not null
            and d.entryState = com.intermanage.backend.intake.entity.EntryState.SAVING
            order by d.closeQueuedAt""")
    List<Delivery> findQueuedForClose();

    Optional<Delivery> findByDepositJobId(UUID depositJobId);

    /** Dostawy w trakcie wprowadzania albo przerwane (zapis, zamykanie, błąd), do sprawdzenia, czy faktura już weszła. */
    @Query("""
            select d from Delivery d where d.cancelledAt is null and d.ksefInvoiceId is not null
            and d.entryState in (com.intermanage.backend.intake.entity.EntryState.SAVING,
                com.intermanage.backend.intake.entity.EntryState.CLOSING,
                com.intermanage.backend.intake.entity.EntryState.FAILED)""")
    List<Delivery> findUnfinishedEntries();

    /**
     * Dostawy sklepu z plikiem nowych artykułów, które czekają na makro CADBEZP: plik XML faktury powstaje dopiero po
     * nim, bo program sklepu wczytuje fakturę z folderu sam, a bez artykułów wczytałby ją z błędami.
     */
    @Query("""
            select d from Delivery d where d.storeId = :storeId
            and d.entryState = com.intermanage.backend.intake.entity.EntryState.SAVING
            and d.productFileItemId is not null and d.xmlQueueItemId is null""")
    List<Delivery> findWaitingForProductFile(UUID storeId);

    /** Potwierdzone dostawy z fakturą, gotowe do automatu (dostawca z automatem sprawdza serwis). */
    @Query("""
            select d from Delivery d where d.cancelledAt is null and d.ksefInvoiceId is not null
            and d.entryState is null and d.supplier is not null
            and d.category = com.intermanage.backend.intake.entity.DeliveryCategory.STANDARD
            and d.status = com.intermanage.backend.intake.entity.DeliveryStatus.CONFIRMED and d.createdAt >= :from
            and d.storeId in (select s.id from Store s where s.testMode = true)""")
    @EntityGraph(attributePaths = {"supplier"})
    List<Delivery> findReadyForEntry(Instant from);

    /** Trafność automatu: dostawy wprowadzone przez serwer i te bez poprawek w podglądzie, po dostawcy. */
    @Query("""
            select d.supplier.id as supplierId, count(d) as entered,
            sum(case when d.entryEdits = 0 then 1 else 0 end) as withoutEdits
            from Delivery d where d.storeId = :storeId and d.cancelledAt is null and d.supplier is not null
            and d.ksefInvoiceId is not null
            and d.entryState = com.intermanage.backend.intake.entity.EntryState.ENTERED
            group by d.supplier.id""")
    List<SupplierAccuracy> accuracy(UUID storeId);

    interface SupplierAccuracy {
        UUID getSupplierId();

        long getEntered();

        long getWithoutEdits();
    }
}
