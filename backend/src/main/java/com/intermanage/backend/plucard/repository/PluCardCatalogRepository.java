package com.intermanage.backend.plucard.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import com.intermanage.backend.product.entity.Product;

/** Artykuły wagowe sklepu (EAN z kodem wagi 24), wśród których AI szuka towaru z etykiety. */
public interface PluCardCatalogRepository extends Repository<Product, UUID> {

    @Query("""
            select p from Product p where p.store.id = :storeId and p.ean like '24%'
            and (p.active is null or p.active = true)
            order by p.name""")
    List<Product> findScaleArticles(UUID storeId);

    @Query("select p from Product p where p.store.id = :storeId and p.id in :ids")
    List<Product> findInStore(UUID storeId, List<UUID> ids);
}
