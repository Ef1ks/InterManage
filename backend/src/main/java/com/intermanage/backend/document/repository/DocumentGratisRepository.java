package com.intermanage.backend.document.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.document.entity.DocumentGratis;

public interface DocumentGratisRepository extends JpaRepository<DocumentGratis, UUID> {

    @Query("""
            select g from DocumentGratis g join fetch g.supplier left join fetch g.registeredBy
            where g.document.id = :documentId and g.deletedAt is null""")
    Optional<DocumentGratis> findActive(UUID documentId);

    /** Gratisy dokumentów ze strony listy, jednym zapytaniem. */
    @Query("""
            select g from DocumentGratis g join fetch g.supplier left join fetch g.registeredBy
            where g.document.id in :documentIds and g.deletedAt is null""")
    List<DocumentGratis> findActive(Collection<UUID> documentIds);

    /** Ostatnio cofnięty gratis dokumentu (do "Przywróć"). */
    Optional<DocumentGratis> findFirstByDocumentIdAndDeletedAtIsNotNullOrderByDeletedAtDesc(UUID documentId);

    /** Część jednego gratisu w rejonie nomenklatury (pusty kod = linie bez nomenklatury), z dostawcą i dokumentem. */
    interface RegionGratis {
        LocalDate getMonth();

        String getRegionCode();

        String getKind();

        UUID getSupplierId();

        String getSupplierCode();

        String getSupplierName();

        UUID getDocumentId();

        String getDocumentNumber();

        String getDocumentType();

        LocalDate getDocumentDate();

        BigDecimal getSaleValueGross();
    }

    /**
     * Aktywne gratisy sklepu w miesiącach [from, to] (pierwsze dni miesięcy) po miesiącu gratisu (wybranym albo
     * z daty dokumentu), rejonie nomenklatury linii i dokumencie. Wartością jest sprzedaż brutto linii.
     */
    @Query(value = """
            with gratis as (
                select g.document_id, g.kind, g.supplier_id, d.number, d.type,
                       cast(d.document_date as date) as document_date,
                       coalesce(g.report_month, cast(date_trunc('month', d.document_date) as date)) as month
                from document_gratis g
                join documents d on d.id = g.document_id
                where d.store_id = :storeId and g.deleted_at is null
            )
            select g.month as month, coalesce(left(replace(l.nomenclature_code, ' ', ''), 2), '') as region_code,
                   g.kind as kind, g.supplier_id as supplier_id, s.code as supplier_code, s.name as supplier_name,
                   g.document_id as document_id, g.number as document_number, g.type as document_type,
                   g.document_date as document_date, coalesce(sum(l.sale_value_gross), 0) as sale_value_gross
            from gratis g
            join suppliers s on s.id = g.supplier_id
            join document_lines l on l.document_id = g.document_id
            where g.month between :from and :to
            group by 1, 2, 3, 4, 5, 6, 7, 8, 9, 10
            """, nativeQuery = true)
    List<RegionGratis> sumByRegionAndDocument(UUID storeId, LocalDate from, LocalDate to);

    /** Gratisy jednego rodzaju w sklepie: wartość i liczba dokumentów. */
    interface StoreValue {
        UUID getStoreId();

        String getKind();

        BigDecimal getSaleValueGross();

        long getDocumentCount();
    }

    /** Jak {@link #sumByRegionAndDocument}, ale suma na sklep i rodzaj, dla kilku sklepów naraz. */
    @Query(value = """
            select d.store_id as store_id, g.kind as kind, coalesce(sum(l.sale_value_gross), 0) as sale_value_gross,
                   count(distinct d.id) as document_count
            from document_gratis g
            join documents d on d.id = g.document_id
            left join document_lines l on l.document_id = d.id
            where d.store_id in :storeIds and g.deleted_at is null
              and coalesce(g.report_month, cast(date_trunc('month', d.document_date) as date)) between :from and :to
            group by 1, 2
            """, nativeQuery = true)
    List<StoreValue> sumByStore(Collection<UUID> storeIds, LocalDate from, LocalDate to);

    /** Gratis jednego dostawcy z miesiącem rozliczenia i wartością (sprzedaż brutto dokumentu). */
    interface SupplierGratis {
        UUID getSupplierId();

        UUID getDocumentId();

        String getDocumentNumber();

        String getDocumentType();

        LocalDate getDocumentDate();

        LocalDate getMonth();

        boolean getManualMonth();

        BigDecimal getSaleValueGross();
    }

    /**
     * Aktywne gratisy jednego rodzaju od dostawców {@code supplierIds} w sklepie, z miesiącem rozliczenia (wybranym
     * ręcznie albo z daty dokumentu) w [from, to] (pierwsze dni miesięcy), od najnowszego miesiąca.
     */
    @Query(value = """
            select g.supplier_id as supplier_id, d.id as document_id, d.number as document_number,
                   d.type as document_type, cast(d.document_date as date) as document_date,
                   coalesce(g.report_month, cast(date_trunc('month', d.document_date) as date)) as month,
                   g.report_month is not null as manual_month, d.sale_value_gross as sale_value_gross
            from document_gratis g
            join documents d on d.id = g.document_id
            where d.store_id = :storeId and g.deleted_at is null and g.kind = :kind
              and g.supplier_id in :supplierIds
              and coalesce(g.report_month, cast(date_trunc('month', d.document_date) as date)) between :from and :to
            order by month desc, d.document_date desc, d.number desc
            """, nativeQuery = true)
    List<SupplierGratis> findBySuppliers(UUID storeId, String kind, Collection<UUID> supplierIds, LocalDate from,
            LocalDate to);

    /** Liczba gratisów w każdym miesiącu [from, to] (dokument liczy się raz, choć ma linie w kilku rejonach). */
    interface MonthCount {
        LocalDate getMonth();

        long getDocumentCount();
    }

    @Query(value = """
            select coalesce(g.report_month, cast(date_trunc('month', d.document_date) as date)) as month,
                   count(*) as document_count
            from document_gratis g
            join documents d on d.id = g.document_id
            where d.store_id = :storeId and g.deleted_at is null
              and coalesce(g.report_month, cast(date_trunc('month', d.document_date) as date)) between :from and :to
            group by 1
            """, nativeQuery = true)
    List<MonthCount> countByMonth(UUID storeId, LocalDate from, LocalDate to);
}
