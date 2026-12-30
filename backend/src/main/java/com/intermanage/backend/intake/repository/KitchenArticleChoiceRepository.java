package com.intermanage.backend.intake.repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.intake.entity.KitchenArticleChoice;

public interface KitchenArticleChoiceRepository extends JpaRepository<KitchenArticleChoice, UUID> {

    @Query("""
            select c from KitchenArticleChoice c
            where c.storeId = :storeId and c.sellerNip = :sellerNip and c.ean in :eans and c.replacedAt is null""")
    List<KitchenArticleChoice> findActive(UUID storeId, String sellerNip, Collection<String> eans);

    /**
     * Artykuły z {@code itm8s} w podrodzinie {@code subfamily} bez sprzedaży od {@code since}. Sklep bez raportu
     * sprzedaży od {@code reported} nie daje żadnego: brak sprzedaży nic wtedy nie znaczy.
     */
    @Query(value = """
            select p.itm8 from products p
            where p.store_id = :storeId and p.itm8 in (:itm8s) and p.subfamily_code = :subfamily
              and exists (select 1 from sales r where r.store_id = :storeId and r.sale_date >= :reported)
              and not exists (select 1 from sales s where s.store_id = :storeId and s.itm8 = p.itm8
                              and s.sale_date >= :since and s.quantity > 0)
            """, nativeQuery = true)
    List<String> findUnsold(UUID storeId, Collection<String> itm8s, String subfamily, LocalDate since,
            LocalDate reported);

    interface SupplierArticle {
        String getItm8();

        String getName();
    }

    /** Artykuły podrodziny przyjęte (PZ) od dostawcy o kodzie {@code supplierCode} od {@code since}, po nazwie. */
    @Query(value = """
            select distinct p.itm8 as itm8, p.name as name
            from documents d
            join document_lines l on l.document_id = d.id and l.quantity > 0
            join products p on p.store_id = d.store_id and p.itm8 = l.itm8 and p.subfamily_code = :subfamily
            where d.store_id = :storeId and d.type = 'PZ' and d.document_date >= :since
              and ltrim(d.supplier_code, '0') = ltrim(:supplierCode, '0')
            order by p.name
            """, nativeQuery = true)
    List<SupplierArticle> findOfSupplier(UUID storeId, String supplierCode, String subfamily, LocalDateTime since);
}
