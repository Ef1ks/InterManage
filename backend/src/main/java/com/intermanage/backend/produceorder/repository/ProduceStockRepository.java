package com.intermanage.backend.produceorder.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import com.intermanage.backend.sales.entity.Sale;

/** Dane listy „Do przeliczenia”: sprzedaż artykułów stoiska dzień po dniu i przyjęcia towaru. */
public interface ProduceStockRepository extends Repository<Sale, Sale.Key> {

    interface DaySale {
        String getItm8();

        LocalDate getSaleDate();

        BigDecimal getQuantity();

        BigDecimal getCost();
    }

    @Query(value = """
            select s.itm8, s.sale_date, sum(s.quantity) as quantity, sum(s.cost_value) as cost
            from sales s
            where s.store_id = :storeId and s.itm8 = any (cast(:itm8s as varchar[])) and s.sale_date between :from and :to
            group by s.itm8, s.sale_date
            """, nativeQuery = true)
    List<DaySale> findDaySales(UUID storeId, String[] itm8s, LocalDate from, LocalDate to);

    interface Receipt {
        String getItm8();

        String getEan();

        String getName();

        LocalDate getDay();

        /** W jednostce artykułu; korekta na minus. */
        BigDecimal getQuantity();

        /** Zakup netto, korekta na minus. */
        BigDecimal getValue();
    }

    /**
     * Linie przyjęć (PZ) stoiska od {@code from} do końca {@code to}. Linia ma ITM8 dostawcy, więc artykuł sklepu
     * dobiera się dalej po EAN-ie albo po nazwie. O kierunku mówi wartość: ujemna to zwrot albo korekta.
     */
    @Query(value = """
            select l.itm8, l.ean, l.name, cast(d.document_date as date) as day,
                   case when l.purchase_value < 0 then -abs(l.quantity) else abs(l.quantity) end as quantity,
                   coalesce(l.purchase_value, 0) as value
            from document_lines l
            join documents d on d.id = l.document_id and d.error_marked_at is null
            where d.store_id = :storeId and d.type = 'PZ'
              and d.document_date >= cast(:from as timestamp)
              and d.document_date < cast(:to as timestamp) + interval '1 day'
              and (l.nomenclature_code like '1401%' or l.itm8 = any (cast(:itm8s as varchar[]))
                   or ltrim(l.ean, '0') = any (cast(:eans as varchar[])))
            """, nativeQuery = true)
    List<Receipt> findReceipts(UUID storeId, String[] itm8s, String[] eans, LocalDate from, LocalDate to);

    /** Ostatni dzień z przyjęciem w sklepie: bez świeżych dokumentów nie da się porównać stanu z dostawami. */
    @Query(value = "select cast(max(document_date) as date) from documents where store_id = :storeId and type = 'PZ'",
            nativeQuery = true)
    Optional<LocalDate> findLastReceiptDate(UUID storeId);

    interface ArticleEan {
        String getItm8();

        String getEan();
    }

    /** Wszystkie EAN-y artykułów (poza głównym z kartoteki). */
    @Query(value = """
            select p.itm8, e.ean
            from product_eans e
            join products p on p.id = e.product_id
            where p.store_id = :storeId and p.itm8 = any (cast(:itm8s as varchar[]))
            """, nativeQuery = true)
    List<ArticleEan> findEans(UUID storeId, String[] itm8s);
}
