package com.intermanage.backend.product.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.product.entity.ProductCodeLink;

/** Zlecone dopięcia kodów EAN i to, do kogo kod należy teraz w kartotece. */
public interface ProductCodeLinkRepository extends JpaRepository<ProductCodeLink, UUID> {

    /** Artykuł, do którego kod jest przypisany teraz: główny EAN z najnowszego raportu albo obowiązujący multikod. */
    interface Owner {
        /** EAN bez zer wiodących. */
        String getEanKey();

        String getItm8();

        String getName();
    }

    /**
     * {@code keys}: EAN-y bez zer wiodących. Główny EAN liczy się tylko przy artykule z najnowszego raportu
     * ({@code newestReport}): usunięty w systemie sklepu artykuł kodu już nie trzyma.
     */
    @Query(value = """
            select ltrim(p.ean, '0') as ean_key, p.itm8, p.name
              from products p
             where p.store_id = :storeId and ltrim(p.ean, '0') in (:keys)
               and p.last_seen_import_id = :newestReport
            union
            select ltrim(c.ean, '0'), c.itm8, coalesce(p.name, c.name)
              from product_codes c
              left join products p on p.store_id = c.store_id and p.itm8 = c.itm8
             where c.store_id = :storeId and c.current and ltrim(c.ean, '0') in (:keys)
            """, nativeQuery = true)
    List<Owner> findOwners(UUID storeId, Collection<String> keys, UUID newestReport);

    @EntityGraph(attributePaths = "createdBy")
    @Query("""
            select l from ProductCodeLink l
            where l.storeId = :storeId and l.cancelledAt is null
            order by case when l.doneAt is null then 0 else 1 end, l.createdAt desc, l.id desc""")
    List<ProductCodeLink> findActive(UUID storeId, Limit limit);

    @EntityGraph(attributePaths = "createdBy")
    @Query("""
            select l from ProductCodeLink l
            where l.storeId = :storeId and l.ean in :eans and l.cancelledAt is null
            order by l.createdAt desc, l.id desc""")
    List<ProductCodeLink> findActiveByEans(UUID storeId, Collection<String> eans);

    Optional<ProductCodeLink> findByIdAndStoreId(UUID id, UUID storeId);
}
