package com.intermanage.backend.produceorder.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import com.intermanage.backend.leaflet.repository.PromoLeafletRepository;
import com.intermanage.backend.sales.entity.Sale;

/** Dane propozycji zamówienia warzyw: artykuły stoiska, ich sprzedaż, promocje, likwidacje i wydania. */
public interface ProduceSalesRepository extends Repository<Sale, Sale.Key> {

    /** Rodzina nomenklatury „owoce i warzywa”. */
    String FAMILY = "1401";

    interface Article {
        String getItm8();

        String getEan();

        String getName();

        String getBrand();

        BigDecimal getStock();

        Boolean getActive();

        String getUnit();

        BigDecimal getNetContent();

        /** Sprzedaż z ułamkiem, więc towar na wagę; {@code null} = nie sprzedawał się. */
        Boolean getFractional();
    }

    /** Artykuły stoiska sklepu: aktywne albo sprzedawane od {@code since}. */
    @Query(value = """
            select p.itm8, p.ean, p.name, p.brand, p.stock, p.active, p.unit, p.net_content, s.fractional
            from products p
            left join lateral (
                select bool_or(x.quantity <> trunc(x.quantity)) as fractional
                from sales x
                where x.store_id = p.store_id and x.itm8 = p.itm8 and x.sale_date >= :since
            ) s on true
            where p.store_id = :storeId and p.subfamily_code like '""" + FAMILY + """
            %' and p.name is not null and (p.active or s.fractional is not null)
            order by p.itm8
            """, nativeQuery = true)
    List<Article> findArticles(UUID storeId, LocalDate since);

    interface MonthSales {
        String getName();

        Integer getMonth();

        BigDecimal getGross();
    }

    /**
     * Sprzedaż brutto nazw stoiska w miesiącach roku (1-12) we wszystkich sklepach, które mają sprzedaż z całego okresu:
     * sklep z częścią roku udawałby sezon. Okres to pełne 12 miesięcy.
     */
    @Query(value = """
            select p.name, cast(extract(month from s.sale_date) as integer) as month, sum(s.sale_value_gross) as gross
            from products p
            join sales s on s.store_id = p.store_id and s.itm8 = p.itm8 and s.sale_date between :from and :to
            where p.subfamily_code like '""" + FAMILY + """
            %' and p.name is not null
              and p.store_id in (select x.store_id from sales x where x.sale_date between :from and :to
                                 group by x.store_id having count(distinct x.sale_date) >= :days)
            group by 1, 2
            """, nativeQuery = true)
    List<MonthSales> findMonthSales(LocalDate from, LocalDate to, int days);

    interface DepartmentDay {
        LocalDate getSaleDate();

        BigDecimal getGross();
    }

    /** Sprzedaż brutto całego stoiska dzień po dniu (do mnożnika niedziel handlowych, który potrzebuje roku). */
    @Query(value = """
            select s.sale_date, sum(s.sale_value_gross) as gross
            from sales s
            join products p on p.store_id = s.store_id and p.itm8 = s.itm8 and p.subfamily_code like '""" + FAMILY + """
            %'
            where s.store_id = :storeId and s.sale_date between :from and :to
            group by s.sale_date
            """, nativeQuery = true)
    List<DepartmentDay> findDepartmentDays(UUID storeId, LocalDate from, LocalDate to);

    @Query(value = "select max(sale_date) from sales where store_id = :storeId", nativeQuery = true)
    Optional<LocalDate> findLastSaleDate(UUID storeId);

    @Query(value = "select max(report_generated_at) from product_imports where store_id = :storeId",
            nativeQuery = true)
    Optional<LocalDateTime> findStockDate(UUID storeId);

    /**
     * Artykuły z rodzajem ({@code art}), przekazane jako tablice: {@code factor} to kilogramy w sprzedanej sztuce.
     * Sprzedaż innego towaru, który miał dawniej ten sam ITM8, nie wchodzi. Artykuł tylko usunięty z kartoteki (kod wolny)
     * zostaje: klienci dalej kupują ten rodzaj, zwykle już pod nowym ITM8.
     */
    String KIND_SALES = """
            with art as (
                select * from unnest(cast(:itm8s as varchar[]), cast(:kinds as varchar[]),
                                     cast(:kilograms as boolean[]), cast(:factors as numeric[]))
                    as a(itm8, kind, kilograms, factor)
            ), sold as (
                select a.itm8, a.kind, a.kilograms, s.sale_date, s.quantity * a.factor as quantity,
                       s.sale_value_gross, s.sale_value_net, s.cost_value
                from art a
                join sales s on s.store_id = :storeId and s.itm8 = a.itm8
                where (s.sale_date between :from and :to or s.sale_date between :historyFrom and :historyTo)
                  and not exists (select 1 from article_epochs e
                                  where e.store_id = :storeId and e.itm8 = a.itm8 and e.next_from is not null
                                    and e.until_day = article_line_epoch(:storeId, s.itm8, s.ean, s.sale_date))
            )
            """;

    interface DaySales {
        LocalDate getSaleDate();

        String getKind();

        Boolean getKilograms();

        BigDecimal getQuantity();

        BigDecimal getGross();
    }

    /** Sprzedaż rodzajów dzień po dniu w dwóch okresach: ostatnim i odpowiadającym mu rok temu. */
    @Query(value = KIND_SALES + """
            select sale_date, kind, kilograms, sum(quantity) as quantity, sum(sale_value_gross) as gross
            from sold
            group by sale_date, kind, kilograms
            """, nativeQuery = true)
    List<DaySales> findDaySales(UUID storeId, String[] itm8s, String[] kinds, Boolean[] kilograms,
            BigDecimal[] factors, LocalDate from, LocalDate to, LocalDate historyFrom, LocalDate historyTo);

    interface ArticleSales {
        String getItm8();

        /** W jednostce rodzaju (kg albo sztuki), z całego okresu. */
        BigDecimal getQuantity();

        /** Z ostatnich 14 dni okresu. */
        BigDecimal getRecentQuantity();

        BigDecimal getCost();

        /** Zwykła cena brutto jednostki rodzaju: cena dnia, od której 80% dni było taniej, więc promocje jej nie obniżają. */
        BigDecimal getRegularPrice();

        /** Ilość i zakup netto od {@code lossFrom}, czyli z dni, z których znamy straty. */
        BigDecimal getLossPeriodQuantity();

        BigDecimal getLossPeriodCost();

        LocalDate getLastSale();
    }

    @Query(value = """
            select s.itm8, sum(s.quantity * a.factor) as quantity,
                   coalesce(sum(s.quantity * a.factor) filter (where s.sale_date > cast(:to as date) - 14), 0)
                       as recent_quantity,
                   sum(s.cost_value) as cost,
                   percentile_disc(0.8) within group (order by s.sale_value_gross / nullif(s.quantity * a.factor, 0))
                       filter (where s.quantity > 0 and s.sale_value_gross > 0) as regular_price,
                   coalesce(sum(s.quantity * a.factor) filter (where s.sale_date >= :lossFrom), 0)
                       as loss_period_quantity,
                   coalesce(sum(s.cost_value) filter (where s.sale_date >= :lossFrom), 0) as loss_period_cost,
                   max(s.sale_date) as last_sale
            from unnest(cast(:itm8s as varchar[]), cast(:factors as numeric[])) as a(itm8, factor)
            join sales s on s.store_id = :storeId and s.itm8 = a.itm8 and s.sale_date between :from and :to
            group by s.itm8
            """, nativeQuery = true)
    List<ArticleSales> findArticleSales(UUID storeId, String[] itm8s, BigDecimal[] factors, LocalDate from,
            LocalDate to, LocalDate lossFrom);

    /** Pierwszy wgrany protokół likwidacji: strat sprzed tego dnia nie znamy. */
    @Query(value = "select cast(min(document_date) as date) from documents where store_id = :storeId and type = 'PL'",
            nativeQuery = true)
    Optional<LocalDate> findFirstLossDate(UUID storeId);

    interface ArticleIssue {
        String getItm8();

        LocalDate getDay();

        /** Likwidacja, inaczej wydanie na potrzeby sklepu. */
        Boolean getLoss();

        /** W jednostce artykułu, na plus; cofnięcie na minus. */
        BigDecimal getQuantity();

        /** Zakup netto, na plus. */
        BigDecimal getValue();
    }

    /**
     * Linie likwidacji (PL) i wydań wewnętrznych (reklama, reprezentacja, darowizny, potrzeby sklepu) artykułów w
     * okresie. W protokole ilość jest dodatnia, a wartość ujemna, więc o kierunku mówi wartość: dodatnia to cofnięcie.
     */
    @Query(value = """
            select l.itm8, cast(d.document_date as date) as day, d.type = 'PL' as loss,
                   case when l.purchase_value > 0 then -abs(l.quantity) else abs(l.quantity) end as quantity,
                   coalesce(-l.purchase_value, 0) as value
            from document_lines l
            join documents d on d.id = l.document_id and d.error_marked_at is null
            where d.store_id = :storeId and d.type in ('PL', 'RWREK', 'RWREP', 'RWDA', 'RWPO')
              and d.document_date >= cast(:from as timestamp)
              and d.document_date < cast(:to as timestamp) + interval '1 day'
              and l.itm8 = any (cast(:itm8s as varchar[]))
            """, nativeQuery = true)
    List<ArticleIssue> findIssues(UUID storeId, String[] itm8s, LocalDate from, LocalDate to);

    interface PromoPeriod {
        String getItm8();

        LocalDate getDateFrom();

        LocalDate getDateTo();

        /** Z gazetki: ta sama obowiązuje we wszystkich sklepach, lista promocji tylko w swoim. */
        Boolean getLeaflet();

        /** Cena promocyjna i zwykła z listy promocji; {@code null} w wierszu z gazetki. */
        BigDecimal getPrice();

        BigDecimal getRegularPrice();
    }

    /** Promocje z gazetek i z listy promocji nachodzące na okres (też przyszłe). */
    @Query(value = "with leaflet as (" + PromoLeafletRepository.ARTICLE_PERIODS + """
            )
            select itm8, date_from, date_to, true as leaflet, cast(null as numeric) as price,
                   cast(null as numeric) as regular_price
            from leaflet where itm8 = any (cast(:itm8s as varchar[]))
            union
            select p.itm8, p.start_date, p.effective_end, false, p.promo_price, p.regular_sale_price
            from promotions p
            where p.store_id = :storeId and p.itm8 = any (cast(:itm8s as varchar[]))
              and p.effective_end >= cast(:dataFrom as date) and p.start_date <= cast(:dataTo as date)
            """, nativeQuery = true)
    List<PromoPeriod> findPromotions(UUID storeId, String[] itm8s, LocalDate dataFrom, LocalDate dataTo);
}
