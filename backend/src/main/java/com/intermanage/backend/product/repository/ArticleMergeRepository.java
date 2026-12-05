package com.intermanage.backend.product.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.product.entity.ArticleMerge;

/**
 * Wcielenia ITM8 ({@code article_epochs}, V231) i połączenia artykułów w sklepie (patrz {@link ArticleMerge}).
 * Wcielenie: kolejne EAN-y ITM8 z kartoteki; EAN, który pojawił się dopiero po zniknięciu wszystkich wcześniejszych,
 * zaczyna nowe wcielenie (kod dostał inny towar), więc historia ITM8 liczy się od nowa. Połączenie: zamknięte
 * wcielenie (artykuł usunięty albo kod zajęty przez inny towar), którego EAN jest teraz obowiązującym multikodem albo
 * głównym EAN-em jednego artykułu z najnowszego raportu, należy do niego. EAN prowadzący do kilku artykułów nie łączy
 * niczego. Linię dokumentu i sprzedaży przypisuje wcieleniu funkcja {@code article_line_epoch} (EAN, potem data).
 */
public interface ArticleMergeRepository extends JpaRepository<ArticleMerge, UUID> {

    /** Najnowszy raport kartoteki sklepu {@code :storeId}. */
    String LATEST_IMPORT = """
            (select i.id from product_imports i where i.store_id = :storeId
             order by i.report_generated_at desc limit 1)""";

    /**
     * CTE {@code article_members} (bez {@code with}): wcielenia artykułu {@code :itm8} sklepu {@code :storeId} w
     * karcie: jego bieżące ({@code until} = infinity; artykuł spoza najnowszego raportu: ostatnie zamknięte) i
     * połączone z nim wcielenia innych ITM8. {@code plain}: ITM8 bez zamkniętych wcieleń, wszystkie jego linie należą do
     * artykułu bez sprawdzania. Linia {@code l} należy do artykułu, gdy {@code m.itm8 = l.itm8 and (m.plain or m.until =
     * article_line_epoch(:storeId, l.itm8, l.ean, dzień))}.
     */
    String ARTICLE_MEMBERS = """
            article_members as materialized (
                select x.itm8, x.until,
                       not exists (select 1 from article_epochs e
                                   where e.store_id = :storeId and e.itm8 = x.itm8) as plain
                from (select cast(:itm8 as varchar) as itm8,
                             case when exists (select 1 from products p
                                               where p.store_id = :storeId and p.itm8 = :itm8
                                                 and p.last_seen_import_id = """ + LATEST_IMPORT + """
            )
                                  then date 'infinity'
                                  else coalesce((select max(e.until_day) from article_epochs e
                                                 where e.store_id = :storeId and e.itm8 = :itm8),
                                                date 'infinity') end as until
                      union
                      select am.alias_itm8, am.until_day from article_merges am
                      where am.store_id = :storeId and am.main_itm8 = :itm8 and am.ended_at is null) x
            )""";

    /**
     * Połączenia obowiązujące sklepu {@code :storeId} jako CTE {@code merged} (alias_itm8 i until_day wcielenia →
     * main_itm8, eans wcielenia), do raportów, które przypisują linie dokumentów artykułom. Linię {@code l} dokumentu
     * {@code d} łączy {@code mm.alias_itm8 = l.itm8 and mm.until_day is not distinct from
     * article_line_epoch(:storeId, l.itm8, l.ean, cast(d.document_date as date))}. Nie {@code =}: przy {@code =}
     * planista wkłada funkcję do klucza złączenia haszującego i woła ją dla każdej linii sklepu (912 tys. linii PZ
     * w 09575: 45 s zamiast 10 s), a {@code is not distinct from} jest tylko filtrem złączenia, więc liczy się dla
     * linii aliasów ({@code until_day} nigdy nie jest {@code null}, wynik ten sam).
     */
    String MERGED = """
            merged as (select am.alias_itm8, am.main_itm8, am.until_day, e.eans from article_merges am
                       join article_epochs e on e.store_id = am.store_id and e.itm8 = am.alias_itm8
                                            and e.until_day = am.until_day
                       where am.store_id = :storeId and am.ended_at is null)""";

    /**
     * Zamknięte wcielenia sklepu wyliczone z kartoteki (CTE {@code epochs}). Pary ITM8 + EAN z product_eans (produkt
     * bez par: products.ean z datami wiersza; daty wiersza to daty ITM8, nie EAN-u, więc przy parach go nie bierzemy)
     * z datami pierwszego i ostatniego raportu tworzą wyspy: para widziana pierwszy raz później niż
     * ostatni raz wszystkie wcześniejsze zaczyna nową. Zamknięta jest wyspa bez pary z najnowszego raportu, chyba że
     * to ten sam towar z nowym EAN-em: jej EAN jest obowiązującym multikodem tego samego ITM8 albo linia dokumentu
     * z jej EAN-em ma nazwę bieżącego artykułu (zmieniony kod wagi: SCHAB HETMANSKI 1KG 2239103 → 2415460 w 10023). Wyspy z tego samego dnia
     * są jednym wcieleniem.
     */
    String EPOCHS = """
            with pairs as (
                select p.itm8, ltrim(btrim(x.ean), '0') as ean, f.report_generated_at as first_at,
                       s.report_generated_at as last_at, x.last_seen_import_id = """ + LATEST_IMPORT + """
             as seen_now
                from products p
                cross join lateral (select pe.ean, pe.first_seen_import_id, pe.last_seen_import_id
                                    from product_eans pe where pe.product_id = p.id
                                    union all
                                    select p.ean, p.first_seen_import_id, p.last_seen_import_id
                                    where not exists (select 1 from product_eans pe where pe.product_id = p.id)) x
                join product_imports f on f.id = x.first_seen_import_id
                join product_imports s on s.id = x.last_seen_import_id
                where p.store_id = :storeId and ltrim(btrim(x.ean), '0') <> ''
            ), ordered as (
                select q.*, max(q.last_at) over (partition by q.itm8 order by q.first_at, q.last_at
                                                 rows between unbounded preceding and 1 preceding) as before_last
                from pairs q
            ), numbered as (
                select o.*, count(*) filter (where o.first_at > o.before_last)
                                over (partition by o.itm8 order by o.first_at, o.last_at
                                      rows between unbounded preceding and current row) as island
                from ordered o
            ), islands as (
                select n.itm8, n.island, array_agg(distinct n.ean) as eans, min(n.first_at) as first_at,
                       max(n.last_at) as last_at, bool_or(n.seen_now) as seen_now
                from numbered n
                group by n.itm8, n.island
            ), closed as (
                select i.*, lead(i.first_at) over (partition by i.itm8 order by i.island) as next_at,
                       bool_or(i.seen_now) over (partition by i.itm8) as has_current
                from islands i
            ), epochs as materialized (
                select c.itm8, cast(c.last_at as date) as until_day, cast(max(c.next_at) as date) as next_from,
                       array_agg(distinct u.ean order by u.ean) as eans
                from closed c
                cross join unnest(c.eans) as u(ean)
                where not c.seen_now
                  and not (c.has_current and exists (select 1 from product_codes pc
                                                 where pc.store_id = :storeId and pc.itm8 = c.itm8 and pc.current
                                                   and ltrim(btrim(pc.ean), '0') = any (c.eans)))
                  and not (c.has_current and exists (select 1 from products p
                                                 join document_lines l on l.itm8 = p.itm8
                                                 join documents d on d.id = l.document_id and d.store_id = :storeId
                                                 where p.store_id = :storeId and p.itm8 = c.itm8
                                                   and ltrim(btrim(l.ean), '0') = any (c.eans)
                                                   and upper(btrim(l.name)) = upper(btrim(p.name))))
                group by c.itm8, cast(c.last_at as date)
            )
            """;

    /**
     * Zapisuje zamknięte wcielenia sklepu ({@link #EPOCHS}) i usuwa te, które przestały z kartoteki wynikać (dane
     * techniczne). Nazwa nowego wcielenia: z kartoteki, gdy wiersz produktu jest jeszcze tym wcieleniem, inaczej
     * z ostatniej linii dokumentu z jego EAN-em; istniejące zachowują swoją.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = EPOCHS + """
            , saved as (
                insert into article_epochs (store_id, itm8, until_day, next_from, eans, name)
                select :storeId, e.itm8, e.until_day, e.next_from, e.eans,
                       coalesce((select p.name from products p
                                 where p.store_id = :storeId and p.itm8 = e.itm8
                                   and ltrim(btrim(p.ean), '0') = any (e.eans)),
                                (select l.name from document_lines l
                                 join documents d on d.id = l.document_id and d.store_id = :storeId
                                 where l.itm8 = e.itm8 and ltrim(btrim(l.ean), '0') = any (e.eans)
                                 order by d.document_date desc limit 1))
                from epochs e
                where not exists (select 1 from article_epochs a
                                  where a.store_id = :storeId and a.itm8 = e.itm8 and a.until_day = e.until_day
                                    and a.next_from is not distinct from e.next_from and a.eans = e.eans)
                on conflict (store_id, itm8, until_day)
                    do update set next_from = excluded.next_from, eans = excluded.eans
                returning 1
            )
            delete from article_epochs a
            where a.store_id = :storeId
              and not exists (select 1 from epochs e where e.itm8 = a.itm8 and e.until_day = a.until_day)
            """, nativeQuery = true)
    int refreshEpochs(UUID storeId);

    String PAIRS = """
            with gone as (
                select e.itm8, e.until_day, u.ean
                from article_epochs e cross join unnest(e.eans) as u(ean)
                where e.store_id = :storeId
            ), owners as (
                select c.itm8, ltrim(btrim(c.ean), '0') as ean from product_codes c
                where c.store_id = :storeId and c.current
                union
                select p.itm8, ltrim(btrim(p.ean), '0') from products p
                where p.store_id = :storeId and p.last_seen_import_id = """ + LATEST_IMPORT + """

            ), found as (
                select g.itm8 as alias_itm8, g.until_day, o.itm8 as main_itm8, min(g.ean) as ean
                from gone g
                join owners o on o.ean = g.ean and o.itm8 <> g.itm8
                join products m on m.store_id = :storeId and m.itm8 = o.itm8
                                and m.last_seen_import_id = """ + LATEST_IMPORT + """

                group by g.itm8, g.until_day, o.itm8
            ), pairs as (
                select f.* from found f
                where not exists (select 1 from found x where x.alias_itm8 = f.alias_itm8
                                  and x.until_day = f.until_day and x.main_itm8 <> f.main_itm8)
            )
            """;

    /**
     * Statystyki tabel kartoteki przed {@link #refresh} w transakcji importu. Bez nich planista nie zna wierszy dopisanych
     * w tej transakcji (nowy sklep: kartoteka „pusta”) i łączy {@code gone} z {@code owners} pętlą zagnieżdżoną: przy
     * 20 tys. artykułów ok. 80 s zamiast ułamka sekundy. ANALYZE liczy też wiersze własnej, niezatwierdzonej transakcji.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = "analyze products, product_eans, product_codes", nativeQuery = true)
    void analyze();

    /** Kończy połączenia sklepu, które przestały wynikać z kartoteki i multikodów (po {@link #refreshEpochs}). */
    @Modifying(flushAutomatically = true)
    @Query(value = PAIRS + """
            update article_merges m set ended_at = now()
            where m.store_id = :storeId and m.ended_at is null
              and not exists (select 1 from pairs p where p.alias_itm8 = m.alias_itm8 and p.until_day = m.until_day
                                                     and p.main_itm8 = m.main_itm8)
            """, nativeQuery = true)
    int endStale(UUID storeId);

    /** Zapisuje nowe połączenia sklepu (po {@link #endStale}). */
    @Modifying(flushAutomatically = true)
    @Query(value = PAIRS + """
            insert into article_merges (id, store_id, alias_itm8, until_day, main_itm8, ean, created_at)
            select gen_random_uuid(), :storeId, p.alias_itm8, p.until_day, p.main_itm8, p.ean, now()
            from pairs p
            where not exists (select 1 from article_merges m
                              where m.store_id = :storeId and m.ended_at is null and m.alias_itm8 = p.alias_itm8
                                and m.until_day = p.until_day)
            """, nativeQuery = true)
    int insertNew(UUID storeId);

    /** Połączenia obowiązujące artykułu głównego. */
    @Query("""
            select m from ArticleMerge m
            where m.storeId = :storeId and m.mainItm8 = :itm8 and m.endedAt is null
            order by m.aliasItm8, m.untilDay
            """)
    List<ArticleMerge> findAliases(UUID storeId, String itm8);

    /**
     * Artykuł, z którym połączono {@code itm8}, gdy to artykuł usunięty: połączenie jego ostatniego wcielenia. Kod
     * zajęty teraz przez inny towar (jest w najnowszym raporcie) z nikim połączony nie jest.
     */
    @Query(value = """
            select m.* from article_merges m
            where m.store_id = :storeId and m.alias_itm8 = :itm8 and m.ended_at is null
              and m.until_day = (select max(e.until_day) from article_epochs e
                                 where e.store_id = :storeId and e.itm8 = :itm8)
              and not exists (select 1 from products p
                              where p.store_id = :storeId and p.itm8 = :itm8
                                and p.last_seen_import_id = """ + LATEST_IMPORT + """
            )
            """, nativeQuery = true)
    List<ArticleMerge> findMain(UUID storeId, String itm8);

    /** Nazwa zamkniętego wcielenia ITM8 (kod mógł dostać inny towar, więc nie z kartoteki). */
    @Query(value = """
            select e.name from article_epochs e
            where e.store_id = :storeId and e.itm8 = :itm8 and e.until_day = :untilDay
            """, nativeQuery = true)
    String epochName(UUID storeId, String itm8, LocalDate untilDay);

    /** Czy są już wyliczone wcielenia (pierwsze uruchomienie po V231 liczy je w tle). */
    @Query(value = "select exists (select 1 from article_epochs)", nativeQuery = true)
    boolean anyEpochs();

    /** Odświeża wcielenia i połączenia sklepu po imporcie kartoteki albo multikodów (w transakcji importu). */
    default void refresh(UUID storeId) {
        refreshEpochs(storeId);
        endStale(storeId);
        insertNew(storeId);
    }
}
