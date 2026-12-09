package com.intermanage.backend.plucard.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.plucard.entity.PluPriorityRun;

public interface PluPriorityRunRepository extends JpaRepository<PluPriorityRun, UUID> {

    /** Nieusunięte zlecenia dla artykułów sklepu, od najnowszego. */
    @EntityGraph(attributePaths = "createdBy")
    @Query("""
            select r from PluPriorityRun r
            where r.store.id = :storeId and r.deletedAt is null and r.itm8 in :itm8s order by r.createdAt desc""")
    List<PluPriorityRun> findActive(UUID storeId, Collection<String> itm8s);

    @Query("select r from PluPriorityRun r where r.store.id = :storeId and r.id in :ids")
    List<PluPriorityRun> findInStore(UUID storeId, Collection<UUID> ids);

    List<PluPriorityRun> findByJobIdAndDeletedAtIsNull(UUID jobId);

    List<PluPriorityRun> findByJobIdAndDeletedAtIsNotNull(UUID jobId);

    /** Artykuły, których zlecenie ktoś cofnął po tej chwili: automat nie zleca ich od razu z powrotem. */
    @Query("""
            select r.itm8 from PluPriorityRun r
            where r.store.id = :storeId and r.deletedBy is not null and r.deletedAt > :since""")
    Set<String> findWithdrawnSince(UUID storeId, Instant since);

    interface Counts {
        /** Artykuły rejonów z najnowszego raportu kartoteki. */
        int getTotal();

        /** Z kodem PLU (na EAN-ie priorytetowym, bo raport podaje PLU tego EAN-u). */
        int getWithPlu();

        /** Bez wartości PLU, bo raport kartoteki był bez tej kolumny. */
        int getUnknown();
    }

    @Query(value = """
            select count(*) as total, count(*) filter (where p.plu <> '') as "withPlu",
                   count(*) filter (where p.plu is null) as unknown
            from products p
            where p.store_id = :storeId and p.last_seen_import_id = :importId and p.region_code in (:regions)
            """, nativeQuery = true)
    Counts count(UUID storeId, UUID importId, Collection<String> regions);

    interface Missing {
        String getItm8();

        String getEan();

        String getName();

        String getBrand();

        String getNomenclature();

        String getSubfamilyCode();

        Boolean getActive();

        BigDecimal getStock();

        BigDecimal getSalePrice();

        /** Inne obowiązujące kody wagi artykułu z multikodów (13 cyfr od 2), po przecinku; tam bywa stare PLU. */
        String getOtherEans();
    }

    /**
     * Artykuły rejonów z najnowszego raportu kartoteki z pustym PLU (raport z kolumną PLU zapisuje pustą komórkę jako
     * pusty tekst; {@code null} = raport bez tej kolumny, wtedy nic nie wiadomo). Raport podaje PLU EAN-u
     * priorytetowego, więc puste PLU to brak PLU albo PLU na innym kodzie.
     */
    @Query(value = """
            select p.itm8 as itm8, p.ean as ean, p.name as name, p.brand as brand, p.nomenclature as nomenclature,
                   p.subfamily_code as "subfamilyCode", p.active as active, p.stock as stock,
                   p.sale_price as "salePrice",
                   (select string_agg(distinct ltrim(c.ean, '0'), ',') from product_codes c
                    where c.store_id = p.store_id and c.itm8 = p.itm8 and c.current
                      and ltrim(c.ean, '0') ~ '^2[0-9]{12}$' and ltrim(c.ean, '0') <> ltrim(p.ean, '0'))
                       as "otherEans"
            from products p
            where p.store_id = :storeId and p.last_seen_import_id = :importId and p.region_code in (:regions)
              and p.plu = ''
            order by p.name, p.itm8
            """, nativeQuery = true)
    List<Missing> findMissing(UUID storeId, UUID importId, Collection<String> regions);
}
