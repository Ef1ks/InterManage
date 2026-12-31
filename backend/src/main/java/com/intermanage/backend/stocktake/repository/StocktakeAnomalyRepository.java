package com.intermanage.backend.stocktake.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.stocktake.entity.StocktakeAnomalyReport;

/** Raporty anomalii i dane, z których powstają. Dokumenty oznaczone jako błędne nie wchodzą. */
public interface StocktakeAnomalyRepository extends JpaRepository<StocktakeAnomalyReport, UUID> {

    /** Raporty źródła od najnowszego. */
    @Query("""
            select r from StocktakeAnomalyReport r left join fetch r.createdBy
            where r.stocktakeId = :sourceId or r.inventoryId = :sourceId order by r.createdAt desc""")
    List<StocktakeAnomalyReport> findBySource(UUID sourceId);

    /** Jedno uruchomienie naraz w źródle, do końca transakcji. */
    @Query(value = "select 1 from (select pg_advisory_xact_lock(hashtextextended(:key, 0))) l", nativeQuery = true)
    int lock(String key);

    /** Poprzednia inwentaryzacja znana programowi: wgrany wydruk albo zakończone liczenie, co najmniej miesiąc wcześniej. */
    @Query(value = """
            select max(day) from (
                select stocktake_date as day from stocktakes where store_id = :storeId and deleted_at is null
                union all
                select stock_date from store_inventories where store_id = :storeId and closed_at is not null) d
            where day <= cast(:day as date) - 30""", nativeQuery = true)
    LocalDate findPreviousDay(UUID storeId, LocalDate day);

    interface ArticleInfo {
        String getItm8();

        String getNomenclature();

        String getBrand();

        BigDecimal getCaseSize();
    }

    /**
     * Podrodzina z ostatniego dokumentu przed liczeniem (kartoteka mogła ją od tego czasu zmienić), bez niego
     * z kartoteki; marka i opakowanie z kartoteki.
     */
    @Query(value = """
            select a.itm8 as itm8, coalesce(nullif(replace(l.nomenclature_code, ' ', ''), ''), p.subfamily_code) as nomenclature,
                   coalesce(nullif(p.brand, ''), l.brand) as brand, p.case_size as caseSize
            from unnest(cast(:itm8s as varchar[])) as a(itm8)
            left join products p on p.store_id = :storeId and p.itm8 = a.itm8
            left join lateral (
                select l.nomenclature_code, l.brand from document_lines l
                join documents d on d.id = l.document_id
                where l.itm8 = a.itm8 and d.store_id = :storeId and d.document_date <= cast(:day as date)
                order by d.document_date desc limit 1) l on true""", nativeQuery = true)
    List<ArticleInfo> findArticleInfo(UUID storeId, String[] itm8s, LocalDate day);

    interface ArticleEan {
        String getItm8();

        String getEan();
    }

    /** Obowiązujące kody pojedynczych sztuk. */
    @Query(value = """
            select itm8 as itm8, ean as ean from product_codes
            where store_id = :storeId and itm8 = any(cast(:itm8s as varchar[])) and current
              and price_factor = 1 and sale_pack = 1""", nativeQuery = true)
    List<ArticleEan> findSingleCodes(UUID storeId, String[] itm8s);

    interface MovementLine {
        String getItm8();

        String getEan();

        String getType();

        LocalDate getDay();

        String getNumber();

        String getSupplierName();

        String getSupplierDocument();

        BigDecimal getQuantity();

        BigDecimal getPrice();

        BigDecimal getValue();
    }

    /** Ruchy artykułów i ruchy innych ITM8 z ich EAN-em ({@code eans} bez zer wiodących); bez inwentaryzacji PI. */
    @Query(value = """
            with lines as (
                select l.* from document_lines l where l.itm8 = any(cast(:itm8s as varchar[]))
                union all
                select l.* from document_lines l
                where ltrim(btrim(l.ean), '0') = any(cast(:eans as text[]))
                  and l.itm8 <> all(cast(:itm8s as varchar[])))
            select l.itm8 as itm8, ltrim(btrim(l.ean), '0') as ean, d.type as type,
                   cast(d.document_date as date) as day, d.number as number, d.supplier_name as supplierName,
                   d.supplier_document_number as supplierDocument, l.quantity as quantity,
                   l.purchase_price as price, l.purchase_value as value
            from lines l join documents d on d.id = l.document_id
            where d.store_id = :storeId and d.document_date >= :since and d.document_date < :until
              and d.type <> 'PI' and d.error_marked_at is null and l.quantity <> 0""", nativeQuery = true)
    List<MovementLine> findMovements(UUID storeId, String[] itm8s, String[] eans, LocalDate since, LocalDate until);

    /** ITM8 (albo EAN bez zer) artykułów, które kiedykolwiek przed liczeniem przybyły dokumentem. */
    @Query(value = """
            with lines as (
                select l.document_id, l.itm8 as code, l.quantity, l.purchase_value from document_lines l
                where l.itm8 = any(cast(:itm8s as varchar[]))
                union all
                select l.document_id, ltrim(btrim(l.ean), '0'), l.quantity, l.purchase_value from document_lines l
                where ltrim(btrim(l.ean), '0') = any(cast(:eans as text[])))
            select distinct l.code from lines l join documents d on d.id = l.document_id
            where d.store_id = :storeId and d.document_date < :day and d.error_marked_at is null
              and d.type in ('PZ', 'MM', 'PPP', 'NB', 'WZ', 'PK')
              and (l.purchase_value > 0 or l.purchase_value = 0 and l.quantity > 0 and d.type <> 'WZ')""",
            nativeQuery = true)
    List<String> findEverReceived(UUID storeId, String[] itm8s, String[] eans, LocalDate day);

    interface SoldArticle {
        String getItm8();

        BigDecimal getSold();

        BigDecimal getAfter();

        LocalDate getLast();
    }

    /** Sprzedaż od poprzedniej inwentaryzacji, po liczeniu do {@code until} i ostatni dzień sprzedaży przed nim. */
    @Query(value = """
            select itm8 as itm8,
                   coalesce(sum(quantity) filter (where sale_date >= :previous and sale_date < :day), 0) as sold,
                   coalesce(sum(quantity) filter (where sale_date >= :day), 0) as after,
                   max(sale_date) filter (where sale_date < :day) as last
            from sales
            where store_id = :storeId and itm8 = any(cast(:itm8s as varchar[]))
              and sale_date >= least(cast(:previous as date), cast(:day as date) - 365) and sale_date < :until
            group by itm8""", nativeQuery = true)
    List<SoldArticle> findSold(UUID storeId, String[] itm8s, LocalDate previous, LocalDate day, LocalDate until);

    interface TransferredLine {
        String getNumber();

        LocalDate getDay();

        String getItm8();

        String getName();

        BigDecimal getQuantity();

        BigDecimal getValue();
    }

    /** Wszystkie linie protokołów przeniesienia z okresu, także artykułów spoza różnic. */
    @Query(value = """
            select d.number as number, cast(d.document_date as date) as day, l.itm8 as itm8,
                   coalesce(l.name, '') as name, l.quantity as quantity, coalesce(l.purchase_value, 0) as value
            from document_lines l join documents d on d.id = l.document_id
            where d.store_id = :storeId and d.type = 'PPP' and d.document_date >= :previous
              and d.document_date < :day and d.error_marked_at is null
            order by d.document_date, d.number, l.line_number""", nativeQuery = true)
    List<TransferredLine> findTransfers(UUID storeId, LocalDate previous, LocalDate day);
}
