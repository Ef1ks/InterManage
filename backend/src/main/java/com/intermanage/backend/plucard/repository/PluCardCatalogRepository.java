package com.intermanage.backend.plucard.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import com.intermanage.backend.product.entity.Product;

/** Artykuły wagowe sklepu (EAN z kodem wagi 24), wśród których AI szuka towaru z etykiety. */
public interface PluCardCatalogRepository extends Repository<Product, UUID> {

    /** Wszystkie artykuły wagowe sklepu, bez względu na aktywność w kartotece, po nazwie. */
    @Query("""
            select p from Product p where p.store.id = :storeId and p.ean like '24%'
            order by p.name""")
    List<Product> findScaleArticles(UUID storeId);

    @Query("select p from Product p where p.store.id = :storeId and p.id in :ids")
    List<Product> findInStore(UUID storeId, List<UUID> ids);

    /** ITM8 artykułów sklepu z tym EAN-em głównym (kod wagowy: te same pierwsze 7 cyfr). */
    @Query("""
            select p.itm8 from Product p where p.store.id = :storeId and p.itm8 is not null
            and (p.ean in :eans or (length(p.ean) = 13 and substring(p.ean, 1, 7) in :prefixes))""")
    List<String> findItm8ByEan(UUID storeId, Collection<String> eans, Collection<String> prefixes);

    /** ITM8 z multikodów sklepu (obowiązujące kody), jak {@link #findItm8ByEan}. */
    @Query("""
            select c.itm8 from ProductCode c where c.storeId = :storeId and c.current = true
            and (c.ean in :eans or (length(c.ean) = 13 and substring(c.ean, 1, 7) in :prefixes))""")
    List<String> findItm8ByCode(UUID storeId, Collection<String> eans, Collection<String> prefixes);
}
