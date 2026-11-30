package com.intermanage.backend.meat.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import com.intermanage.backend.product.entity.Product;

/** Mięso z kartoteki sklepu: rejony 24 (mięso, wędzarnia, z przyprawami i dodatkami z 2401) i 46 (drób). */
public interface MeatCatalogRepository extends Repository<Product, UUID> {

    @Query("""
            select p from Product p where p.store.id = :storeId and p.regionCode in ('24', '46')
            order by p.brand, p.name""")
    List<Product> findMeat(UUID storeId);

    /** Artykuły przypięte do nazw składników (i wyrobów) receptur rzeźni, np. przyprawy spoza rejonu 24. */
    @Query("""
            select distinct l.product from DeliRecipeLink l
            where l.storeId = :storeId and l.deletedAt is null""")
    List<Product> findRecipeIngredients(UUID storeId);

    @Query("select p from Product p where p.store.id = :storeId and p.id in :ids")
    List<Product> findInStore(UUID storeId, List<UUID> ids);
}
