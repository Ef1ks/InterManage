package com.intermanage.backend.product.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.product.entity.ProductDraft;

public interface ProductDraftRepository extends JpaRepository<ProductDraft, UUID> {

    @Query("select d from ProductDraft d where d.store.id = :storeId and d.matchedAt is null and d.removedAt is null")
    List<ProductDraft> findPending(UUID storeId);

    @Query("""
            select d from ProductDraft d
            where d.store.id = :storeId and d.ean in :eans and d.matchedAt is null and d.removedAt is null
            """)
    List<ProductDraft> findPendingByEans(UUID storeId, Collection<String> eans);

    List<ProductDraft> findByIdInAndStoreId(Collection<UUID> ids, UUID storeId);

    /**
     * Które z EAN-ów (bez zer wiodących) są już w kartotece sklepu: bieżący EAN artykułu, dawne pary ITM8 + EAN
     * albo obowiązujące multikody. Takie artykuły są w pliku CADBEZP jako zmienione, nie nowe.
     */
    @Query(value = """
            select k.ean from (
                select ltrim(p.ean, '0') as ean from products p where p.store_id = :storeId
                union select ltrim(e.ean, '0') from product_eans e join products p on p.id = e.product_id
                      where p.store_id = :storeId
                union select ltrim(c.ean, '0') from product_codes c where c.store_id = :storeId and c.current
            ) k where k.ean = any(cast(:eans as varchar[]))
            """, nativeQuery = true)
    List<String> findKnownEans(UUID storeId, String[] eans);

    /**
     * Które z kodów towaru na wagę (pierwsze 6 cyfr, np. 298861) sklep już ma: w kartotece, w obowiązujących
     * multikodach (także krótki kod 217347 bez zer) albo w szkicu, który czeka na raport kartoteki.
     */
    @Query(value = """
            select distinct k.code from (
                select ltrim(p.ean, '0') as ean, left(ltrim(p.ean, '0'), 6) as code from products p
                      where p.store_id = :storeId
                union all select ltrim(c.ean, '0'), left(ltrim(c.ean, '0'), 6) from product_codes c
                      where c.store_id = :storeId and c.current
                union all select d.ean, left(d.ean, 6) from product_drafts d
                      where d.store_id = :storeId and d.matched_at is null and d.removed_at is null
            ) k where k.code = any(cast(:codes as varchar[])) and k.ean ~ '^2[1-9][0-9]{4}([0-9]{6,7})?$'
            """, nativeQuery = true)
    List<String> findKnownScaleCodes(UUID storeId, String[] codes);
}
