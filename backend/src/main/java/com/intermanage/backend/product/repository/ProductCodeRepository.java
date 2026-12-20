package com.intermanage.backend.product.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.product.entity.ProductCode;

/** Obowiązujące kody z multikodów: wszystkie EAN-y artykułów sklepu, nie tylko główny z kartoteki. */
public interface ProductCodeRepository extends JpaRepository<ProductCode, UUID> {

    @Query("select c from ProductCode c where c.storeId = :storeId and c.current and c.ean in :eans")
    List<ProductCode> findCurrentByEans(UUID storeId, Collection<String> eans);

    @Query("select c from ProductCode c where c.storeId = :storeId and c.current and c.itm8 in :itm8s")
    List<ProductCode> findCurrentByItm8s(UUID storeId, Collection<String> itm8s);

    /**
     * Kody priorytetowe artykułów, które w kartotece i w multikodach są na sztuki, od najczęściej sprzedawanych; bez
     * podanych artykułów.
     */
    @Query("""
            select c from ProductCode c join Product p on p.store.id = c.storeId and p.itm8 = c.itm8
            where c.storeId = :storeId and c.current and c.prio and lower(c.saleUnit) in ('szt', 'szt.')
                and lower(p.unit) in ('szt', 'szt.') and p.active and p.salePrice > 0 and c.itm8 not in :except
            order by p.rotation desc nulls last, c.itm8""")
    List<ProductCode> findSoldByPiece(UUID storeId, Collection<String> except, Limit limit);
}
