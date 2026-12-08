package com.intermanage.backend.collector.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import com.intermanage.backend.product.entity.Product;

/** Dane kartoteki sklepu do pliku kolektora: artykuły z najnowszego raportu kartoteki, ich EAN-y i promocje. */
public interface CollectorCatalogRepository extends Repository<Product, UUID> {

    /**
     * Ślad danych, z których powstaje plik: ostatnie importy sklepu. Zmienia się tylko po nowym raporcie albo pliku
     * cen, więc kolektor nie pobiera tego samego drugi raz.
     */
    @Query(nativeQuery = true, value = """
            select concat_ws('|',
                (select cast(max(imported_at) as text) from product_imports where store_id = :storeId),
                (select cast(max(imported_at) as text) from price_file_imports where store_id = :storeId),
                (select cast(max(imported_at) as text) from product_code_imports where store_id = :storeId),
                (select cast(max(imported_at) as text) from promotion_imports where store_id = :storeId),
                (select cast(max(imported_at) as text) from document_imports where store_id = :storeId),
                (select cast(max(imported_at) as text) from cadencier_imports where store_id = :storeId),
                (select cast(max(imported_at) as text) from nomenclature_imports where store_id = :storeId),
                (select cast(max(imported_at) as text) from deposit_kind_imports where store_id = :storeId),
                (select cast(max(imported_at) as text) from sales_imports where store_id = :storeId))""")
    String fingerprint(UUID storeId);

    /** Ostatni dzień ze sprzedażą w sklepie. */
    @Query(nativeQuery = true, value = "select max(sale_date) from sales where store_id = :storeId")
    LocalDate findLastSaleDay(UUID storeId);

    /** Sprzedaż dzienna artykułu (z połączonymi przez multikod) w dniach {@code from}..{@code to}. */
    interface DaySale {
        String getItm8();

        LocalDate getSaleDate();

        BigDecimal getQuantity();
    }

    @Query(nativeQuery = true, value = "with " + com.intermanage.backend.product.repository.ArticleMergeRepository.MERGED
            + """
            select coalesce(m.main_itm8, s.itm8) as itm8, s.sale_date, sum(s.quantity) as quantity
            from sales s left join merged m on m.alias_itm8 = s.itm8
                and m.until_day is not distinct from article_line_epoch(:storeId, s.itm8, s.ean, s.sale_date)
            where s.store_id = :storeId and s.sale_date between :from and :to
            group by 1, 2""")
    List<DaySale> findDaySales(UUID storeId, LocalDate from, LocalDate to);

    interface Article {
        String getItm8();

        String getEan();

        String getName();

        String getBrand();

        String getSubfamilyCode();

        BigDecimal getSalePrice();

        BigDecimal getPromoPrice();

        LocalDate getPromoFrom();

        LocalDate getPromoTo();

        /**
         * Cena zwykła promocji z kasy (z pliku TRACEART, a bez niego z listy promocji); pusta bez takiej promocji. W trakcie
         * promocji raport kartoteki podaje jako cenę sprzedaży cenę promocyjną, więc cena zwykła nie może iść z niego.
         */
        BigDecimal getPromoRegularPrice();

        BigDecimal getStock();

        BigDecimal getRotation();

        BigDecimal getCaseSize();

        String getUnit();

        BigDecimal getNetContent();

        BigDecimal getCadencierPrice();

        Boolean getActive();

        Boolean getCadencier();

        /** Kod kaucji z kartoteki (lista opakowań zwrotnych); 0 i pusty = bez kaucji. */
        Short getDepositCode();
    }

    /** Artykuły najnowszego raportu kartoteki, jak na liście Magazynu: najpierw aktywne, alfabetycznie. */
    @Query(nativeQuery = true, value = """
            select p.itm8, p.ean, p.name, p.brand, p.subfamily_code as subfamilyCode, p.sale_price as salePrice,
                   p.promo_price as promoPrice, p.promo_from as promoFrom, p.promo_to as promoTo, p.stock, p.rotation,
                   p.case_size as caseSize, p.unit, p.net_content as netContent,
                   p.cadencier_price as cadencierPrice, p.active, (c.itm8 is not null) as cadencier,
                   p.deposit_code as depositCode,
                   case when p.promo_price is not null then coalesce(
                       (select t.regular_price from till_promotions t
                        where t.store_id = p.store_id and t.itm8 = p.itm8 and t.promo_price = p.promo_price
                          and t.promo_to = p.promo_to
                        order by t.file_time desc limit 1),
                       (select pr.regular_sale_price from promotions pr
                        where pr.store_id = p.store_id and pr.itm8 = p.itm8 and pr.promo_price = p.promo_price
                          and pr.effective_end >= p.promo_to and pr.start_date <= p.promo_to
                        order by pr.start_date desc limit 1)) end as promoRegularPrice
            from products p
            left join cadencier_items c on c.store_id = p.store_id and c.itm8 = p.itm8
            where p.store_id = :storeId and p.last_seen_import_id = :importId
            order by coalesce(p.active, true) desc, p.name, p.itm8""")
    List<Article> findArticles(UUID storeId, UUID importId);

    interface Code {
        String getItm8();

        String getEan();

        /** Opakowanie sprzedaży kodu (puszka z czteropaka: 0,25); w dawnych parach nieznane. */
        BigDecimal getPack();

        /** Jednostka sprzedaży kodu, np. Szt albo kg. */
        String getUnit();

        /** Nazwa kodu z multikodów (puszka z czteropaka ma własną); w dawnych parach pusta. */
        String getName();

        /** Współczynnik ceny kodu (cena kodu = cena artykułu × opakowanie × współczynnik); pusty = 1. */
        BigDecimal getFactor();

        /** Kod kaucji kodu z multikodów; 0 i pusty = bez kaucji. */
        Short getDepositCode();

        /** Cena kodu z raportu multikodów (cena z kasy, np. 5,99 przy 23,99 × 0,25); w dawnych parach pusta. */
        BigDecimal getPrice();
    }

    /** Obowiązujące multikody artykułów najnowszego raportu. */
    @Query(nativeQuery = true, value = """
            select c.itm8, c.ean, c.sale_pack as pack, c.sale_unit as unit, c.name, c.price_factor as factor,
                   c.deposit_code as depositCode, c.sale_price as price from product_codes c
            join products p on p.store_id = c.store_id and p.itm8 = c.itm8 and p.last_seen_import_id = :importId
            where c.store_id = :storeId and c.current""")
    List<Code> findCodes(UUID storeId, UUID importId);

    /** Dawne pary ITM8 + EAN artykułów najnowszego raportu (kod działa, gdy nie ma go dziś inny artykuł). */
    @Query(nativeQuery = true, value = """
            select p.itm8, e.ean, cast(null as numeric) as pack,
                   cast(null as varchar) as unit, cast(null as varchar) as name, cast(null as numeric) as factor,
                   cast(null as smallint) as depositCode, cast(null as numeric) as price from product_eans e
            join products p on p.id = e.product_id
            where p.store_id = :storeId and p.last_seen_import_id = :importId""")
    List<Code> findFormerCodes(UUID storeId, UUID importId);

    interface Promo {
        String getItm8();

        LocalDate getStartDate();

        LocalDate getEndDate();

        BigDecimal getPromoPrice();

        BigDecimal getRegularPrice();
    }

    /** Trwające i przyszłe promocje z listy promocji, od najwcześniejszej. */
    @Query(nativeQuery = true, value = """
            select itm8, start_date as startDate, effective_end as endDate, promo_price as promoPrice,
                   regular_sale_price as regularPrice
            from promotions
            where store_id = :storeId and effective_end >= :today and effective_end >= start_date
              and promo_price is not null
            order by itm8, start_date, effective_end""")
    List<Promo> findPromotions(UUID storeId, LocalDate today);
}
