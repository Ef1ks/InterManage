package com.intermanage.backend.document.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.document.entity.DocumentLine;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.leaflet.repository.PromoLeafletRepository;
import com.intermanage.backend.product.repository.ArticleMergeRepository;
import com.intermanage.backend.promotion.repository.PromotionReportRepository;

public interface DocumentLineRepository extends JpaRepository<DocumentLine, UUID> {

    /** Ostatnia linia przyjęcia artykułu z ceną zakupu: ITM8 artykułu z kartoteki i id linii. */
    interface PricedLine {
        String getItm8();

        UUID getLineId();
    }

    /**
     * Ostatnia linia przyjęcia PZ z ceną zakupu dla każdego z podanych artykułów (kalkulator cen garmażu bierze z niej
     * cenę składnika). Linia należy do artykułu po ITM8, a linia z lokalnym ITM8 dostawcy spoza kartoteki
     * ({@code 99…}) po EAN-ie artykułu (główny, multikody, dawne pary; bez zer wiodących), jak w {@link #ARTICLE_LINE}:
     * kapusta kiszona luz przyjeżdża pod 99014275 z EAN-em 219621 artykułu 5442835.
     */
    @Query(value = """
            with codes as (
                select ltrim(btrim(p.ean), '0') as ean, p.itm8 from products p
                where p.store_id = :storeId and p.itm8 in (:itm8s)
                union
                select ltrim(btrim(pc.ean), '0'), pc.itm8 from product_codes pc
                where pc.store_id = :storeId and pc.itm8 in (:itm8s) and pc.current
                union
                select ltrim(btrim(pe.ean), '0'), p.itm8 from product_eans pe join products p on p.id = pe.product_id
                where p.store_id = :storeId and p.itm8 in (:itm8s)
            ), lines as (
                select l.itm8, l.id as line_id from document_lines l where l.itm8 in (:itm8s)
                union
                select c.itm8, l.id from codes c
                join document_lines l on ltrim(btrim(l.ean), '0') = c.ean
                where c.ean <> ''
                  and not exists (select 1 from products o where o.store_id = :storeId and o.itm8 = l.itm8)
            )
            select distinct on (x.itm8) x.itm8 as itm8, x.line_id as line_id
            from lines x
            join document_lines l on l.id = x.line_id
            join documents d on d.id = l.document_id
            where d.store_id = :storeId and d.type = 'PZ' and d.error_marked_at is null
              and l.purchase_price > 0 and l.quantity > 0
            order by x.itm8, d.document_date desc, length(d.number) desc, d.number desc, l.line_number desc
            """, nativeQuery = true)
    List<PricedLine> findLastPricedLines(UUID storeId, Collection<String> itm8s);

    @Query("select l from DocumentLine l join fetch l.document where l.id in :ids")
    List<DocumentLine> findWithDocument(Collection<UUID> ids);

    /** Dostawa artykułu: przyjęcie PZ z sumą jego linii (ilość, wartość zakupu netto). */
    interface ArticleDelivery {
        UUID getDocumentId();

        String getDocumentNumber();

        LocalDateTime getDocumentDate();

        String getSupplierCode();

        String getSupplierName();

        BigDecimal getQuantity();

        BigDecimal getPurchaseValue();

        BigDecimal getCorrectedQuantity();

        BigDecimal getCorrectedValue();

        boolean getCorrected();

        /** Kody MEA artykułu z dostawy z bazy, której Nr_Bl = nr dok. dostawcy przyjęcia, po przecinku; bez nich pusty. */
        String getMeaCodes();

        /** Cena zakupu po korektach poprzedniej (starszej) dostawy artykułu, bez względu na filtr i sortowanie. */
        BigDecimal getPreviousPrice();

        /** Ile dostaw pasuje do wyszukiwania (wszystkie strony). */
        long getTotal();
    }

    /** Linie przypiętych korekt przyjęć z CTE {@code lines}, po artykule, CTE {@code fixes}. */
    String DELIVERY_FIXES = """
            fixes as (
                select c.delivery_id, cl.itm8, sum(cl.quantity) as quantity, sum(cl.purchase_value) as purchase_value
                from delivery_corrections c
                join document_lines cl on cl.document_id = c.correction_id
                where c.unlinked_at is null and c.delivery_id in (select document_id from lines)
                group by c.delivery_id, cl.itm8
            )
            """;

    interface DeliveryHistory {
        UUID getDocumentId();

        String getDocumentNumber();

        LocalDateTime getDocumentDate();

        String getItm8();

        String getEan();

        String getName();

        String getBrand();

        String getNomenclatureCode();

        String getSupplierCode();

        String getSupplierName();

        BigDecimal getQuantity();

        BigDecimal getPurchaseValue();

        BigDecimal getCorrectedQuantity();

        BigDecimal getCorrectedValue();

        boolean getCorrected();
    }

    /**
     * Dostawy z datą w [since, until) artykułów przyjętych w [from, until) albo w przyjęciach {@code documentIds}, od
     * najstarszej. Linie tego samego ITM8 w przyjęciu są sumowane; linie bez wartości (gratis) nie liczą się do ceny.
     * Tylko artykuły, które mogą być przepłacone: sprawdzana dostawa jest droższa niż {@code priceFactor} × najniższa
     * cena powyżej {@code minPrice} z całej historii, więc bez nich raport nie wczytuje dziesiątek tysięcy wierszy.
     */
    @Query(value = """
            with lines as (
                select d.id as document_id, d.number as document_number, d.document_date, l.itm8,
                       max(l.ean) as ean, max(l.name) as name, max(l.brand) as brand,
                       max(l.nomenclature_code) as nomenclature_code, max(l.supplier_code) as supplier_code,
                       max(l.supplier_name) as supplier_name,
                       sum(l.quantity) as quantity, sum(l.purchase_value) as purchase_value
                from document_lines l
                join documents d on d.id = l.document_id and d.error_marked_at is null
                where d.store_id = :storeId and d.type = 'PZ' and l.quantity > 0 and l.purchase_value > 0
                  and d.document_date >= :since and d.document_date < :until
                  and l.itm8 in (select c.itm8 from document_lines c
                                 join documents cd on cd.id = c.document_id and cd.error_marked_at is null
                                 where cd.store_id = :storeId and cd.type = 'PZ'
                                   and ((cd.document_date >= :from and cd.document_date < :until)
                                        or cast(cd.id as varchar) = any(cast(:documentIds as varchar[]))))
                group by d.id, d.number, d.document_date, l.itm8
            ), """ + DELIVERY_FIXES + """
            , history as (
                select l.*, l.quantity + coalesce(f.quantity, 0) as corrected_quantity,
                       l.purchase_value + coalesce(f.purchase_value, 0) as corrected_value,
                       f.delivery_id is not null as corrected,
                       min(round(l.purchase_value / l.quantity, 4))
                           filter (where round(l.purchase_value / l.quantity, 4) > :minPrice)
                           over (partition by l.itm8) as lowest_price
                from lines l
                left join fixes f on f.delivery_id = l.document_id and f.itm8 = l.itm8
            ), suspects as (
                select distinct h.itm8
                from history h
                where (h.document_date >= :from or cast(h.document_id as varchar) = any(cast(:documentIds as varchar[])))
                  and h.corrected_quantity > 0 and h.corrected_value > 0
                  and round(h.corrected_value / h.corrected_quantity, 4) > h.lowest_price * :priceFactor
            )
            select h.document_id as documentId, h.document_number as documentNumber,
                   h.document_date as documentDate, h.itm8 as itm8, h.ean as ean, h.name as name, h.brand as brand,
                   h.nomenclature_code as nomenclatureCode, h.supplier_code as supplierCode,
                   h.supplier_name as supplierName,
                   h.quantity as quantity, h.purchase_value as purchaseValue,
                   h.corrected_quantity as correctedQuantity, h.corrected_value as correctedValue,
                   h.corrected as corrected
            from history h
            where h.itm8 in (select itm8 from suspects)
            order by h.document_date, length(h.document_number), h.document_number
            """, nativeQuery = true)
    List<DeliveryHistory> findDeliveryHistory(UUID storeId, LocalDateTime since, LocalDateTime from,
            LocalDateTime until, String[] documentIds, BigDecimal minPrice, BigDecimal priceFactor);

    interface DeliveryMargin {
        UUID getDocumentId();

        String getItm8();

        String getEan();

        String getName();

        String getBrand();

        String getNomenclatureCode();

        String getSupplierCode();

        BigDecimal getSalePrice();

        Short getVatRate();

        BigDecimal getCorrectedQuantity();

        BigDecimal getCorrectedValue();

        boolean getCorrected();

        BigDecimal getListedPrice();

        BigDecimal getTillPrice();

        boolean getLeaflet();

        BigDecimal getReferencePrice();

        BigDecimal getCatalogPrice();

        BigDecimal getCurrentPrice();

        BigDecimal getCurrentPromoPrice();

        LocalDate getCurrentPromoTo();
    }

    /**
     * Artykuły przyjęć PZ z datą w [from, until) i przyjęć {@code documentIds}, po korektach, z tym, co wiadomo o cenie
     * sprzedaży w dniu przyjęcia: {@code salePrice} z dokumentu (w promocji to cena promocyjna), {@code listedPrice}
     * cena zwykła z promocji trwającej tego dnia na liście promocji, {@code tillPrice} to samo z plików kasy (promocje
     * założone ręcznie są tylko tam), {@code leaflet} artykuł w gazetce tego dnia,
     * {@code referencePrice} cena zwykła ze sprzedaży ({@link PromotionReportRepository#REGULAR_PRICES}),
     * {@code catalogPrice} cena z kartoteki, {@code currentPrice} aktualna cena zwykła na kasie (dziś = {@code dataTo}):
     * {@code products.sale_price}, a gdy jest w niej trwająca promocja rozpoczęta przed raportem kartoteki, cena zwykła
     * z listy promocji albo z plików kasy (jak w ustawianiu promocji). {@code currentPromoPrice} i
     * {@code currentPromoTo}: promocja trwająca dziś (ta z kartoteki, z plików kasy albo z listy promocji). Linie bez wartości (gratis) się nie liczą. Linia z lokalnym ITM8 dostawcy
     * ({@code 99…}, spoza kartoteki) bierze to wszystko z artykułu z kartoteki o tym EAN-ie (główny, multikody, dawne
     * pary), bo promocja jest na artykule sklepu, a nie na ITM8 dostawcy.
     */
    @Query(value = """
            with raw_lines as (
                select d.id as document_id, cast(d.document_date as date) as day, l.itm8,
                       max(l.ean) as ean, max(l.name) as name, max(l.brand) as brand,
                       max(l.nomenclature_code) as nomenclature_code, max(l.supplier_code) as supplier_code,
                       max(l.sale_price_document) as sale_price, max(l.vat_rate) as vat_rate,
                       sum(l.quantity) as quantity, sum(l.purchase_value) as purchase_value
                from document_lines l
                join documents d on d.id = l.document_id and d.error_marked_at is null
                where d.store_id = :storeId and d.type = 'PZ' and l.quantity > 0 and l.purchase_value > 0
                  and ((d.document_date >= :from and d.document_date < :until)
                       or cast(d.id as varchar) = any(cast(:documentIds as varchar[])))
                group by d.id, d.document_date, l.itm8
            ), local_eans as (
                select distinct ltrim(btrim(r.ean), '0') as ean
                from raw_lines r
                where not exists (select 1 from products p where p.store_id = :storeId and p.itm8 = r.itm8)
                  and ltrim(btrim(r.ean), '0') <> ''
            ), local_articles as (
                select ean, min(itm8) as itm8 from (
                    select ltrim(btrim(p.ean), '0') as ean, p.itm8 from products p
                    where p.store_id = :storeId and ltrim(btrim(p.ean), '0') in (select ean from local_eans)
                    union
                    select ltrim(btrim(pc.ean), '0'), pc.itm8 from product_codes pc
                    where pc.store_id = :storeId and pc.current
                      and ltrim(btrim(pc.ean), '0') in (select ean from local_eans)
                    union
                    select ltrim(btrim(pe.ean), '0'), p.itm8 from product_eans pe join products p on p.id = pe.product_id
                    where p.store_id = :storeId and ltrim(btrim(pe.ean), '0') in (select ean from local_eans)
                ) codes
                group by ean
            ), lines as (
                select r.*, coalesce(a.itm8, r.itm8) as article
                from raw_lines r
                left join local_articles a
                       on a.ean = ltrim(btrim(r.ean), '0')
                      and not exists (select 1 from products p where p.store_id = :storeId and p.itm8 = r.itm8)
            ), """ + DELIVERY_FIXES + ", leaflet as (" + PromoLeafletRepository.ARTICLE_PERIODS + "), "
            + PromotionReportRepository.REGULAR_PRICES + """
            , listed as (
                select l.document_id, l.itm8, max(p.regular_sale_price) as price
                from lines l
                join promotions p on p.store_id = :storeId and p.itm8 = l.article
                                 and l.day between p.start_date and p.effective_end
                group by l.document_id, l.itm8
            ), till as (
                select l.document_id, l.itm8, max(t.regular_price) as price
                from lines l
                join till_promotions t on t.store_id = :storeId and t.itm8 = l.article
                                      and l.day between t.promo_from and t.promo_to
                group by l.document_id, l.itm8
            ), in_leaflet as (
                select distinct l.document_id, l.itm8
                from lines l
                join leaflet g on g.itm8 = l.article and l.day between g.date_from and g.date_to
            )
            select l.document_id as documentId, l.itm8 as itm8, l.ean as ean, l.name as name, l.brand as brand,
                   l.nomenclature_code as nomenclatureCode, l.supplier_code as supplierCode,
                   l.sale_price as salePrice, l.vat_rate as vatRate,
                   l.quantity + coalesce(f.quantity, 0) as correctedQuantity,
                   l.purchase_value + coalesce(f.purchase_value, 0) as correctedValue,
                   f.delivery_id is not null as corrected,
                   p.price as listedPrice, t.price as tillPrice, g.itm8 is not null as leaflet,
                   round(cast(r.price as numeric), 2) as referencePrice,
                   c.sale_price as catalogPrice,
                   coalesce(cp.regular_sale_price, ct.regular_price, ce.regular, c.sale_price) as currentPrice,
                   case when cp.regular_sale_price is not null or ct.regular_price is not null then c.sale_price
                        when c.promo_price is not null and c.promo_from <= cast(:dataTo as date)
                             and c.promo_to >= cast(:dataTo as date) then c.promo_price
                        else cn.promo_price end as currentPromoPrice,
                   case when cp.regular_sale_price is not null then cp.end_date
                        when ct.regular_price is not null then ct.promo_to
                        when c.promo_price is not null and c.promo_from <= cast(:dataTo as date)
                             and c.promo_to >= cast(:dataTo as date) then c.promo_to
                        else cn.end_date end as currentPromoTo
            from lines l
            left join fixes f on f.delivery_id = l.document_id and f.itm8 = l.itm8
            left join listed p on p.document_id = l.document_id and p.itm8 = l.itm8
            left join till t on t.document_id = l.document_id and t.itm8 = l.itm8
            left join in_leaflet g on g.document_id = l.document_id and g.itm8 = l.itm8
            left join reference r on r.itm8 = l.article
                                 and r.month = cast(date_trunc('month', l.day) as date)
            left join products c on c.store_id = :storeId and c.itm8 = l.article
            left join lateral (
                select pr.regular_sale_price, pr.effective_end as end_date from promotions pr
                where pr.store_id = c.store_id and pr.itm8 = c.itm8 and pr.promo_price = c.sale_price
                    and pr.start_date <= cast(:dataTo as date) and pr.effective_end >= cast(:dataTo as date)
                order by pr.effective_end desc limit 1) cp on true
            left join lateral (
                select t.regular_price, t.promo_to from till_promotions t
                where t.store_id = c.store_id and t.itm8 = c.itm8 and t.promo_price = c.sale_price
                    and t.promo_from <= cast(:dataTo as date) and t.promo_to >= cast(:dataTo as date)
                order by t.file_time desc limit 1) ct on true
            left join lateral (
                select greatest(coalesce(
                    (select t.regular_price from till_promotions t
                     where t.store_id = c.store_id and t.itm8 = c.itm8 and t.promo_price = c.promo_price
                       and t.promo_to = c.promo_to
                     order by t.file_time desc limit 1),
                    (select pr.regular_sale_price from promotions pr
                     where pr.store_id = c.store_id and pr.itm8 = c.itm8 and pr.promo_price = c.promo_price
                       and pr.end_date = c.promo_to
                     order by pr.start_date desc limit 1)), c.sale_price) as regular
                where c.promo_price is not null and c.promo_price = c.sale_price
                  and c.promo_to < cast(:dataTo as date)) ce on true
            left join lateral (
                select pr.promo_price, pr.effective_end as end_date from promotions pr
                where pr.store_id = c.store_id and pr.itm8 = c.itm8
                    and pr.start_date <= cast(:dataTo as date) and pr.effective_end >= cast(:dataTo as date)
                order by pr.effective_end desc limit 1) cn on true
            """, nativeQuery = true)
    List<DeliveryMargin> findDeliveryMargins(UUID storeId, LocalDateTime from, LocalDateTime until,
            String[] documentIds, LocalDate dataFrom, LocalDate dataTo, LocalDate referenceFrom, int minReferenceDays);

    /**
     * Linie artykułu {@code :itm8}. Dostawca spoza bazy przywozi towar pod własnym, lokalnym ITM8 ({@code 99…}),
     * którego nie ma w kartotece, więc taka linia należy do artykułu po EAN-ie (główny, dawne pary, multikody; bez zer
     * wiodących, też krótkie kody towaru luzem, np. 219394). Linia z ITM8 z kartoteki należy tylko do swojego
     * artykułu, bo EAN-y bywają przenoszone między artykułami. Warunek {@link #ARTICLE_LINE} korzysta z {@link #ARTICLE_EANS}.
     * Artykuł to jego wcielenia ({@code article_members}): bieżące i połączone z nim zamknięte wcielenia innych ITM8
     * (artykuły usunięte z kartoteki), z ich liniami i EAN-ami. Zamknięte wcielenia własnego ITM8 (kod miał wcześniej
     * inny towar) do artykułu nie należą.
     */
    String ARTICLE_EANS = "with " + ArticleMergeRepository.ARTICLE_MEMBERS + """

            , article_eans as (
                select ltrim(btrim(p.ean), '0') as ean
                from article_members m join products p on p.store_id = :storeId and p.itm8 = m.itm8
                where m.until = date 'infinity'
                union
                select ltrim(btrim(pe.ean), '0')
                from article_members m
                join products p on p.store_id = :storeId and p.itm8 = m.itm8
                join product_eans pe on pe.product_id = p.id
                where m.until = date 'infinity'
                  and (m.plain or not exists (select 1 from article_epochs e
                                              where e.store_id = :storeId and e.itm8 = m.itm8
                                                and ltrim(btrim(pe.ean), '0') = any (e.eans)))
                union
                select u.ean
                from article_members m
                join article_epochs e on e.store_id = :storeId and e.itm8 = m.itm8 and e.until_day = m.until
                cross join unnest(e.eans) as u(ean)
                union
                select ltrim(btrim(pc.ean), '0') from product_codes pc
                where pc.store_id = :storeId and pc.itm8 = :itm8 and pc.current
            )
            """;

    /** Linia {@code l} artykułu w zapytaniu z {@link #ARTICLE_EANS}; {@code d} to dokument, którego datę bierze. */
    String ARTICLE_LINE = """
            (exists (select 1 from article_members m
                     where m.itm8 = l.itm8
                       and (m.plain or m.until = article_line_epoch(:storeId, l.itm8, l.ean,
                                                                    cast(d.document_date as date))))
             or ltrim(btrim(l.ean), '0') in (select ean from article_eans where ean <> '')
                and not exists (select 1 from products o where o.store_id = :storeId and o.itm8 = l.itm8))
            """;

    /**
     * Id linii dokumentów artykułu, ta sama reguła co {@link #ARTICLE_LINE}, ale jako dwie gałęzie po indeksach
     * ({@code document_lines_itm8_idx} i {@code document_lines_ean_plain}, V164) zamiast warunku z OR, przy którym
     * baza przeglądała całe {@code document_lines} (ok. 0,6 s przy każdym otwarciu karty). Liczone raz
     * ({@code materialized}). Linie wszystkich sklepów: sklep zawęża złączenie z dokumentem; wcielenie linii liczy
     * się tylko dla ITM8 z zamkniętymi wcieleniami i tylko dla linii sklepu.
     */
    String ARTICLE_LINE_IDS = """
            , article_line_ids as materialized (
                select l.id
                from article_members m
                join document_lines l on l.itm8 = m.itm8
                where m.plain
                   or exists (select 1 from documents d
                              where d.id = l.document_id and d.store_id = :storeId
                                and m.until = article_line_epoch(:storeId, l.itm8, l.ean,
                                                                 cast(d.document_date as date)))
                union
                select l.id
                from article_eans e
                join document_lines l on ltrim(btrim(l.ean), '0') = e.ean
                where e.ean <> ''
                  and not exists (select 1 from products o where o.store_id = :storeId and o.itm8 = l.itm8)
            )
            """;

    /**
     * Ostatnie dostawy artykułu (przyjęcia PZ z ilością > 0), od najnowszej. Linie tego samego ITM8 w jednym
     * przyjęciu są sumowane, więc cena to wartość / ilość. Linie przypiętych korekt artykułu (ta sama reguła co linie
     * przyjęcia albo ITM8 z linii przyjęcia) zmieniają ilość i wartość, a przyjęcie, do którego artykuł doszedł tylko
     * korektą (błąd sklepu: zamiana artykułu), też jest dostawą, gdy po korekcie ilość jest dodatnia. Kody MEA
     * z aktywnego dokumentu dostawy z bazy o numerze (Nr_Bl) równym nr dok. dostawcy przyjęcia, z linii tego samego
     * ITM8 (w pliku 8 cyfr, więc bez zer wiodących), a do tego z formularzy MEA: towar na gazetkę przychodzi pod ITM8
     * promocyjnym z formularza, więc linia z tym ITM8 przyjęta między początkiem rezerwacji a 2 dni po końcu promocji
     * to dostawa na to MEA (przy kilku MEA z tym ITM8 to z rozrzutem najbliższym dacie przyjęcia). Bywa też pod ITM8
     * artykułu, więc przyjęcie od bazy (538, 88110) do 2 dni od daty rozrzutu MEA z tym artykułem (ITM8 równoległy
     * albo EAN) też jest dostawą na to MEA: przyjęcie bywa zamykane dzień, dwa po rozrzucie.
     */
    @Query(value = ARTICLE_EANS + ARTICLE_LINE_IDS + """
            , lines as materialized (
                select d.id as document_id, l.itm8,
                       max(l.supplier_code) as supplier_code, max(l.supplier_name) as supplier_name,
                       sum(l.quantity) as quantity, coalesce(sum(l.purchase_value), 0) as purchase_value
                from article_line_ids a
                join document_lines l on l.id = a.id
                join documents d on d.id = l.document_id and d.error_marked_at is null
                where d.store_id = :storeId and d.type = 'PZ' and l.quantity > 0
                group by d.id, l.itm8
            ), fix_lines as (
                -- Najpierw kandydaci po indeksach (ITM8 artykułu, jego EAN-y, linie korekt dostaw z `lines`), dopiero
                -- na nich warunek niżej. Złączenie wszystkich przypiętych korekt z liniami przeglądało całe
                -- document_lines (5,1 mln wierszy, na produkcji 3,1 s z kodami MEA, po zmianie 10-40 ms, wynik ten sam).
                select c.delivery_id, l.itm8,
                       max(l.supplier_code) as supplier_code, max(l.supplier_name) as supplier_name,
                       sum(l.quantity) as quantity, coalesce(sum(l.purchase_value), 0) as purchase_value
                from (select l.id from article_members m join document_lines l on l.itm8 = m.itm8
                      union
                      select l.id from article_eans e join document_lines l on ltrim(btrim(l.ean), '0') = e.ean
                      where e.ean <> ''
                      union
                      select l.id from lines x
                      join delivery_corrections c on c.delivery_id = x.document_id and c.unlinked_at is null
                      join document_lines l on l.document_id = c.correction_id and l.itm8 = x.itm8) candidate
                join document_lines l on l.id = candidate.id
                join delivery_corrections c on c.correction_id = l.document_id and c.unlinked_at is null
                join documents d on d.id = c.delivery_id and d.store_id = :storeId and d.type = 'PZ'
                                and d.error_marked_at is null
                where c.unlinked_at is null
                  and (""" + ARTICLE_LINE + """
                       or exists (select 1 from lines x where x.document_id = c.delivery_id and x.itm8 = l.itm8))
                group by c.delivery_id, l.itm8
            ), received as (
                select document_id, max(supplier_code) as supplier_code, max(supplier_name) as supplier_name,
                       sum(quantity) as quantity, sum(purchase_value) as purchase_value
                from lines
                group by document_id
            ), fixed as (
                select delivery_id, max(supplier_code) as supplier_code, max(supplier_name) as supplier_name,
                       sum(quantity) as quantity, sum(purchase_value) as purchase_value
                from fix_lines
                group by delivery_id
            ), deliveries as (
                select document_id as id from received
                union
                select delivery_id from fixed where quantity > 0
            ), article_mea as materialized (
                -- Raz na zapytanie (bez materialized baza wklejała je w podzapytanie przy każdej dostawie: 50 × pełny
                -- skan linii MEA, ok. 3,7 s), dwie gałęzie po indeksach V164 zamiast warunku z OR.
                select distinct md.number, x.day
                from (select ml.document_id from mea_document_lines ml
                      where ltrim(ml.parallel_itm8, '0') = ltrim(:itm8, '0')
                      union
                      select ml.document_id from article_eans e
                      join mea_document_lines ml on ltrim(btrim(ml.ean), '0') = e.ean
                      where e.ean <> '') a
                join mea_documents md on md.id = a.document_id
                cross join lateral unnest(array[md.dispatch_1, md.dispatch_2, md.dispatch_3, md.dispatch_4]) x(day)
                where x.day is not null
            ), found as (
                select d.id, d.number, d.document_date, d.supplier_document_number,
                       coalesce(r.supplier_code, f.supplier_code) as supplier_code,
                       coalesce(r.supplier_name, f.supplier_name) as supplier_name,
                       coalesce(r.quantity, 0) as quantity, coalesce(r.purchase_value, 0) as purchase_value,
                       coalesce(r.quantity, 0) + coalesce(f.quantity, 0) as corrected_quantity,
                       coalesce(r.purchase_value, 0) + coalesce(f.purchase_value, 0) as corrected_value,
                       f.delivery_id is not null as corrected
                from deliveries ids
                join documents d on d.id = ids.id
                left join received r on r.document_id = d.id
                left join fixed f on f.delivery_id = d.id
            ), priced as (
                select x.*, case when x.corrected_quantity <> 0
                                 then round(x.corrected_value / x.corrected_quantity, 4) end as price
                from found x
            ), chronology as (
                -- Cena poprzedniej (starszej) dostawy liczona na wszystkich dostawach, przed filtrem i stroną.
                select p.*, lag(p.price) over (order by p.document_date, length(p.number), p.number) as previous_price
                from priced p
            ), matched as (
                select c.*, count(*) over () as total
                from chronology c
                where cardinality(cast(:patterns as text[])) = 0
                   or upper(translate(concat_ws(' ', c.number, c.supplier_code, c.supplier_name,
                                                c.supplier_document_number),
                                      'ąćęłńóśźżĄĆĘŁŃÓŚŹŻ', 'acelnoszzACELNOSZZ'))
                      like all (cast(:patterns as text[]))
            ), page as (
                select d.* from matched d
                """ + DELIVERY_ORDER + """
                offset :offset limit :limit
            )
            select d.id as document_id, d.number as document_number, d.document_date,
                   (select string_agg(distinct code, ',' order by code)
                    from (select btrim(bl.mea_code) as code
                          from base_deliveries b
                          join base_delivery_lines bl on bl.delivery_id = b.id
                          where b.store_id = :storeId and b.replaced_at is null
                            and b.number = d.supplier_document_number
                            and btrim(bl.mea_code) <> ''
                            and ltrim(bl.itm8, '0') in (select ltrim(x.itm8, '0') from lines x
                                                        where x.document_id = d.id
                                                        union
                                                        select ltrim(x.itm8, '0') from fix_lines x
                                                        where x.delivery_id = d.id)
                          union
                          select m.number
                          from (select ltrim(x.itm8, '0') as itm8 from lines x where x.document_id = d.id
                                union
                                select ltrim(x.itm8, '0') from fix_lines x where x.delivery_id = d.id) a
                          cross join lateral (
                              select md.number
                              from mea_document_lines ml
                              join mea_documents md on md.id = ml.document_id
                              where ml.mea_itm8 = a.itm8
                                and cast(d.document_date as date)
                                    between coalesce(md.reservation_from, md.promo_from - 45) and md.promo_to + 2
                              order by abs(cast(d.document_date as date)
                                           - coalesce(md.dispatch_1, md.promo_from)) nulls last
                              limit 1) m
                          union
                          select (select am.number from article_mea am
                                  where abs(cast(d.document_date as date) - am.day) <= 2
                                    and ltrim(d.supplier_code, '0') in ('538', '88110')
                                  order by abs(cast(d.document_date as date) - am.day), am.number desc
                                  limit 1)) codes) as mea_codes,
                   d.supplier_code, d.supplier_name, d.quantity, d.purchase_value,
                   d.corrected_quantity, d.corrected_value, d.corrected, d.previous_price, d.total
            from page d
            """ + DELIVERY_ORDER, nativeQuery = true)
    List<ArticleDelivery> findArticleDeliveries(UUID storeId, String itm8, String[] patterns, String sort,
            boolean descending, int offset, int limit);

    /** Dostawca artykułu z dniem jego ostatniego przyjęcia. */
    interface ArticleSupplier {
        String getSupplierCode();

        String getSupplierName();

        LocalDate getLastDelivery();
    }

    /**
     * Ostatni różni dostawcy artykułu z przyjęć PZ z ilością > 0 (te same linie co {@link #findArticleDeliveries}, bez
     * korekt), od ostatnio dostarczającego. Dostawca po kodzie bez zer wiodących, nazwa z najnowszego przyjęcia.
     */
    @Query(value = ARTICLE_EANS + ARTICLE_LINE_IDS + """
            , latest as (
                select distinct on (ltrim(l.supplier_code, '0')) l.supplier_code, l.supplier_name, d.document_date
                from article_line_ids a
                join document_lines l on l.id = a.id
                join documents d on d.id = l.document_id and d.error_marked_at is null
                where d.store_id = :storeId and d.type = 'PZ' and l.quantity > 0
                  and coalesce(btrim(l.supplier_name), '') <> ''
                order by ltrim(l.supplier_code, '0'), d.document_date desc
            )
            select supplier_code, supplier_name, cast(document_date as date) as last_delivery
            from latest
            order by document_date desc, supplier_name
            limit :limit
            """, nativeQuery = true)
    List<ArticleSupplier> findLastArticleSuppliers(UUID storeId, String itm8, int limit);

    /**
     * Kolejność dostaw artykułu: {@code :sort} = date, number, supplier, quantity, price, value, {@code :descending}
     * kierunek; puste wartości na końcu, a przy równych zawsze od najnowszej.
     */
    String DELIVERY_ORDER = """
            order by
                case when :sort = 'date' and not :descending then d.document_date end asc,
                case when :sort = 'number' and not :descending then length(d.number) end asc,
                case when :sort = 'number' and not :descending then d.number end asc,
                case when :sort = 'number' and :descending then length(d.number) end desc,
                case when :sort = 'number' and :descending then d.number end desc,
                case when :sort = 'supplier' and not :descending then d.supplier_name end asc nulls last,
                case when :sort = 'supplier' and :descending then d.supplier_name end desc nulls last,
                case when :sort = 'quantity' and not :descending then d.corrected_quantity end asc,
                case when :sort = 'quantity' and :descending then d.corrected_quantity end desc,
                case when :sort = 'price' and not :descending then d.price end asc nulls last,
                case when :sort = 'price' and :descending then d.price end desc nulls last,
                case when :sort = 'value' and not :descending then d.corrected_value end asc,
                case when :sort = 'value' and :descending then d.corrected_value end desc,
                d.document_date desc, length(d.number) desc, d.number desc
            """;

    /** Stawka VAT (%) z najnowszej linii dokumentu artykułu, która ją ma. */
    @Query(value = """
            select l.vat_rate from document_lines l
            join documents d on d.id = l.document_id and d.error_marked_at is null
            where d.store_id = :storeId and l.itm8 = :itm8 and l.vat_rate is not null
            order by d.document_date desc
            limit 1
            """, nativeQuery = true)
    Short findLatestVatRate(UUID storeId, String itm8);

    /** Protokół z artykułem: dokument z sumą ilości jego linii i tym, czy jest zarejestrowanym gratisem. */
    interface ArticleProtocol {
        UUID getDocumentId();

        String getDocumentType();

        String getDocumentNumber();

        LocalDateTime getDocumentDate();

        boolean getGratis();

        BigDecimal getQuantity();

        /** Ile protokołów pasuje do wyszukiwania (wszystkie strony). */
        long getTotal();
    }

    /**
     * Dokumenty artykułu inne niż przyjęcia i ich korekty (likwidacje, ruchy międzymagazynowe, przeniesienia stanów,
     * zwroty, wydania), strona po {@code :limit}. Ilość jak w raporcie, więc w przeniesieniu stanów ze znakiem.
     * Wyszukiwanie: numer zawiera każde słowo ({@code :patterns}) albo rodzaj jest w {@code :types} (nazwy rodzajów
     * dopasowuje serwis), a {@code :gratis} dokłada przeniesienia zarejestrowane jako gratis. {@code :sort} = date,
     * type, number, quantity.
     */
    @Query(value = ARTICLE_EANS + ARTICLE_LINE_IDS + """
            , found as (
                select d.id as document_id, d.type as document_type, d.number as document_number,
                       d.document_date as document_date, sum(l.quantity) as quantity,
                       exists (select 1 from document_gratis g
                               where g.document_id = d.id and g.deleted_at is null) as gratis
                from article_line_ids a
                join document_lines l on l.id = a.id
                join documents d on d.id = l.document_id and d.error_marked_at is null
                where d.store_id = :storeId and d.type not in ('PZ', 'PK', 'WZ')
                group by d.id, d.type, d.number, d.document_date
                having sum(l.quantity) <> 0
            )
            select d.*, count(*) over () as total
            from found d
            where cardinality(cast(:patterns as text[])) = 0
               or upper(d.document_number) like all (cast(:patterns as text[]))
               or d.document_type = any (cast(:types as text[]))
               or (:gratis and d.gratis)
            order by
                case when :sort = 'date' and not :descending then d.document_date end asc,
                case when :sort = 'type' and not :descending then d.gratis end asc,
                case when :sort = 'type' and not :descending then d.document_type end asc,
                case when :sort = 'type' and :descending then d.gratis end desc,
                case when :sort = 'type' and :descending then d.document_type end desc,
                case when :sort = 'number' and not :descending then length(d.document_number) end asc,
                case when :sort = 'number' and not :descending then d.document_number end asc,
                case when :sort = 'number' and :descending then length(d.document_number) end desc,
                case when :sort = 'number' and :descending then d.document_number end desc,
                case when :sort = 'quantity' and not :descending then d.quantity end asc,
                case when :sort = 'quantity' and :descending then d.quantity end desc,
                d.document_date desc, length(d.document_number) desc, d.document_number desc
            offset :offset limit :limit
            """, nativeQuery = true)
    List<ArticleProtocol> findArticleProtocols(UUID storeId, String itm8, String[] patterns, String[] types,
            boolean gratis, String sort, boolean descending, int offset, int limit);

    /**
     * Likwidacje (PL) artykułu dzień po dniu wg daty dokumentu, {@code from} i {@code to} włącznie: wartość zakupu
     * netto linii (wydanie, więc z minusem). Dni bez likwidacji nie ma w wyniku.
     */
    @Query(value = "with " + ArticleMergeRepository.ARTICLE_MEMBERS + """

            select cast(d.document_date as date) as day, coalesce(sum(l.purchase_value), 0) as purchase_value
            from article_members m
            join document_lines l on l.itm8 = m.itm8
            join documents d on d.id = l.document_id and d.error_marked_at is null
            where d.store_id = :storeId and d.type = 'PL'
              and (m.plain or m.until = article_line_epoch(:storeId, l.itm8, l.ean, cast(d.document_date as date)))
              and d.document_date >= cast(:from as timestamp)
              and d.document_date < cast(:to as timestamp) + interval '1 day'
            group by 1
            order by 1
            """, nativeQuery = true)
    List<DocumentRepository.DayValue> sumArticleLossesByDay(UUID storeId, String itm8, LocalDate from, LocalDate to);

    /**
     * Likwidacje (PL) pozycji nomenklatury dzień po dniu, pogrupowane jak sprzedaż w raportach: po podrodzinie
     * artykułu z kartoteki, a bez niego po nomenklaturze linii. {@code prefix} pusty = cały sklep, {@code unassigned}
     * = linie bez nomenklatury, {@code codes} (dowolny poziom) zawęża jak filtr porównania.
     */
    @Query(value = """
            select cast(d.document_date as date) as day, coalesce(sum(l.purchase_value), 0) as purchase_value
            from document_lines l
            join documents d on d.id = l.document_id and d.error_marked_at is null
            left join products p on p.store_id = :storeId and p.itm8 = l.itm8
            cross join lateral (select coalesce(p.subfamily_code,
                    nullif(replace(l.nomenclature_code, ' ', ''), '')) as code) n
            where d.store_id = :storeId and d.type = 'PL'
              and d.document_date >= cast(:from as timestamp)
              and d.document_date < cast(:to as timestamp) + interval '1 day'
              and case when :unassigned then n.code is null else :prefix = '' or n.code like :prefix || '%' end
              and (cardinality(cast(:codes as varchar[])) = 0
                   or exists (select 1 from unnest(cast(:codes as varchar[])) c(code) where n.code like c.code || '%'))
            group by 1
            order by 1
            """, nativeQuery = true)
    List<DocumentRepository.DayValue> sumGroupLossesByDay(UUID storeId, String prefix, boolean unassigned,
            String[] codes, LocalDate from, LocalDate to);

    /** Likwidacje artykułu w podrodzinie (jak sprzedaż w raportach: z kartoteki, bez niej z linii). */
    interface ArticleLoss {
        String getItm8();

        String getSubfamilyCode();

        String getName();

        String getBrand();

        /** Wartość zakupu netto zlikwidowanego towaru, na plus. */
        BigDecimal getLossValue();
    }

    /**
     * Likwidacje (PL) po artykułach w okresie (wg daty dokumentu, oba końce włącznie) w pozycji nomenklatury
     * {@code prefix}: podrodzina artykułu z kartoteki, a bez niego nomenklatura linii, więc trafiają tam, gdzie jego
     * sprzedaż ({@code SaleRepository.sumGroupArticles}).
     */
    @Query(value = """
            select l.itm8 as itm8, n.code as subfamily_code, max(coalesce(p.name, l.name)) as name,
                   max(nullif(trim(coalesce(p.brand, l.brand)), '')) as brand,
                   coalesce(-sum(l.purchase_value), 0) as loss_value
            from document_lines l
            join documents d on d.id = l.document_id and d.error_marked_at is null
            left join products p on p.store_id = :storeId and p.itm8 = l.itm8
            cross join lateral (select coalesce(p.subfamily_code,
                    nullif(replace(l.nomenclature_code, ' ', ''), '')) as code) n
            where d.store_id = :storeId and d.type = 'PL'
              and d.document_date >= cast(:from as timestamp)
              and d.document_date < cast(:to as timestamp) + interval '1 day'
              and n.code like :prefix || '%'
            group by 1, 2
            """, nativeQuery = true)
    List<ArticleLoss> sumArticleLosses(UUID storeId, String prefix, LocalDate from, LocalDate to);

    /** Wartość w cenach sprzedaży brutto w miesiącu i rejonie nomenklatury (pusty kod = linie bez nomenklatury). */
    interface MonthRegionGross {
        LocalDate getMonth();

        String getRegionCode();

        BigDecimal getSaleValueGross();
    }

    /**
     * Wartość w cenach sprzedaży brutto linii dokumentów jednego typu (np. likwidacji) w okresie [from, to] wg daty
     * dokumentu, po miesiącu (pierwszy dzień) i rejonie nomenklatury linii. Bez przyjęć oznaczonych jako błąd.
     */
    @Query(value = """
            select cast(date_trunc('month', d.document_date) as date) as month,
                   coalesce(left(replace(l.nomenclature_code, ' ', ''), 2), '') as region_code,
                   coalesce(sum(l.sale_value_gross), 0) as sale_value_gross
            from document_lines l
            join documents d on d.id = l.document_id and d.error_marked_at is null
            where d.store_id = :storeId and d.type = :type
              and d.document_date >= cast(:from as timestamp)
              and d.document_date < cast(:to as timestamp) + interval '1 day'
            group by 1, 2
            """, nativeQuery = true)
    List<MonthRegionGross> sumGrossByMonthAndRegion(UUID storeId, String type, LocalDate from, LocalDate to);

    interface StoreGross {
        UUID getStoreId();

        BigDecimal getSaleValueGross();
    }

    /** Jak {@link #sumGrossByMonthAndRegion}, ale jedna suma na sklep, dla kilku sklepów naraz. */
    @Query(value = """
            select d.store_id as store_id, coalesce(sum(l.sale_value_gross), 0) as sale_value_gross
            from document_lines l
            join documents d on d.id = l.document_id and d.error_marked_at is null
            where d.store_id in :storeIds and d.type = :type
              and d.document_date >= cast(:from as timestamp)
              and d.document_date < cast(:to as timestamp) + interval '1 day'
            group by 1
            """, nativeQuery = true)
    List<StoreGross> sumGrossByStore(Collection<UUID> storeIds, String type, LocalDate from, LocalDate to);

    /** Wartość zakupu linii jednego typu dokumentu w rejonie nomenklatury (pusty kod = linie bez nomenklatury). */
    interface RegionValue {
        String getRegionCode();

        String getType();

        BigDecimal getPurchaseValue();
    }

    /**
     * Wartość zakupu linii dokumentów podanych typów w okresie (wg daty dokumentu, oba końce włącznie), po rejonie
     * nomenklatury linii (pierwsze dwie cyfry kodu). Wydania z magazynu (likwidacje, RW) mają wartość z minusem.
     */
    @Query(value = """
            select coalesce(left(replace(l.nomenclature_code, ' ', ''), 2), '') as region_code, d.type as type,
                   coalesce(sum(l.purchase_value), 0) as purchase_value
            from document_lines l
            join documents d on d.id = l.document_id and d.error_marked_at is null
            where d.store_id = :storeId and d.type in (:types)
              and d.document_date >= cast(:from as timestamp)
              and d.document_date < cast(:to as timestamp) + interval '1 day'
            group by 1, 2
            """, nativeQuery = true)
    List<RegionValue> sumByRegion(UUID storeId, Collection<String> types, LocalDate from, LocalDate to);

    /** Wartość zakupu linii artykułu w podrodzinie nomenklatury linii (kod bez spacji, pusty = bez nomenklatury). */
    interface ArticleValue {
        String getItm8();

        String getNomenclatureCode();

        String getName();

        String getEan();

        String getBrand();

        BigDecimal getPurchaseValue();
    }

    /**
     * Jak {@link #sumByRegion}, ale po artykułach: linie dokumentów jednego typu, których nomenklatura linii zaczyna
     * się od {@code prefix}, a przy {@code unassigned} linie bez nomenklatury. Nazwa, EAN i marka z linii.
     */
    @Query(value = """
            select l.itm8 as itm8, n.code as nomenclature_code, max(l.name) as name, max(l.ean) as ean,
                   max(l.brand) as brand, coalesce(sum(l.purchase_value), 0) as purchase_value
            from document_lines l
            join documents d on d.id = l.document_id and d.error_marked_at is null
            cross join lateral (select coalesce(replace(l.nomenclature_code, ' ', ''), '') as code) n
            where d.store_id = :storeId and d.type = :type
              and d.document_date >= cast(:from as timestamp)
              and d.document_date < cast(:to as timestamp) + interval '1 day'
              and case when :unassigned then left(n.code, 2) = '' else n.code like :prefix || '%' end
            group by 1, 2
            """, nativeQuery = true)
    List<ArticleValue> sumGroupArticles(UUID storeId, String type, String prefix, boolean unassigned, LocalDate from,
            LocalDate to);

    /** Dostawca (przy bazie z marką) artykułów z przyjęć PZ: kiedy ostatnio przywiózł i ile z podanych artykułów. */
    interface RecentSupplier {
        String getSupplierCode();

        String getSupplierName();

        String getBrand();

        LocalDateTime getLastDeliveryDate();

        long getProductCount();
    }

    /**
     * Ostatni dostawcy podanych artykułów z przyjęć PZ, od najświeższej dostawy. Dostawcy z {@code brandSuppliers}
     * (baza) są rozbici na marki artykułów, bo gratis daje producent.
     */
    @Query(value = """
            select l.supplier_code as supplier_code, max(l.supplier_name) as supplier_name,
                   case when l.supplier_code in (:brandSuppliers) then nullif(trim(l.brand), '') end as brand,
                   max(d.document_date) as last_delivery_date, count(distinct l.itm8) as product_count
            from document_lines l
            join documents d on d.id = l.document_id and d.error_marked_at is null
            where d.store_id = :storeId and d.type = 'PZ' and l.itm8 in (:itm8s) and l.quantity > 0
              and l.supplier_code is not null
            group by 1, 3
            order by 4 desc
            limit :limit
            """, nativeQuery = true)
    List<RecentSupplier> findRecentSuppliers(UUID storeId, Collection<String> itm8s,
            Collection<String> brandSuppliers, int limit);

    /** Linie protokołów artykułu w okresie raportu i w okresie porównywanym. */
    interface ProtocolArticle {
        String getItm8();

        String getName();

        String getEan();

        String getBrand();

        String getNomenclatureCode();

        String getSupplierCode();

        String getSupplierName();

        BigDecimal getCurrentQuantity();

        BigDecimal getCurrentPurchaseValue();

        BigDecimal getCurrentSaleValueGross();

        BigDecimal getPreviousQuantity();

        BigDecimal getPreviousPurchaseValue();

        BigDecimal getPreviousSaleValueGross();
    }

    /**
     * Linie dokumentów jednego typu po artykułach (wg daty dokumentu, oba końce włącznie) w okresie {@code current…}
     * i, przy {@code withPrevious}, w okresie {@code previous…} (okresy mogą na siebie nachodzić). Wartość zakupu bez
     * minusa: protokoły to wydania z magazynu. Nazwa, EAN, marka, nomenklatura (bez spacji) i dostawca z linii.
     */
    @Query(value = """
            with lines as (
                select l.*,
                       d.document_date >= cast(:currentFrom as timestamp)
                           and d.document_date < cast(:currentTo as timestamp) + interval '1 day' as in_current,
                       :withPrevious and d.document_date >= cast(:previousFrom as timestamp)
                           and d.document_date < cast(:previousTo as timestamp) + interval '1 day' as in_previous
                from document_lines l
                join documents d on d.id = l.document_id and d.error_marked_at is null
                where d.store_id = :storeId and d.type = :type
                  and ((d.document_date >= cast(:currentFrom as timestamp)
                          and d.document_date < cast(:currentTo as timestamp) + interval '1 day')
                       or (:withPrevious and d.document_date >= cast(:previousFrom as timestamp)
                          and d.document_date < cast(:previousTo as timestamp) + interval '1 day'))
            )
            select itm8, max(name) as name, max(ean) as ean, max(nullif(trim(brand), '')) as brand,
                   max(nullif(replace(nomenclature_code, ' ', ''), '')) as nomenclature_code,
                   max(supplier_code) as supplier_code, max(supplier_name) as supplier_name,
                   coalesce(sum(quantity) filter (where in_current), 0) as current_quantity,
                   coalesce(-sum(purchase_value) filter (where in_current), 0) as current_purchase_value,
                   coalesce(sum(sale_value_gross) filter (where in_current), 0) as current_sale_value_gross,
                   coalesce(sum(quantity) filter (where in_previous), 0) as previous_quantity,
                   coalesce(-sum(purchase_value) filter (where in_previous), 0) as previous_purchase_value,
                   coalesce(sum(sale_value_gross) filter (where in_previous), 0) as previous_sale_value_gross
            from lines
            group by itm8
            """, nativeQuery = true)
    List<ProtocolArticle> sumProtocolArticles(UUID storeId, String type, LocalDate currentFrom, LocalDate currentTo,
            boolean withPrevious, LocalDate previousFrom, LocalDate previousTo);

    /** Ostatni dostawca artykułu: z najnowszego przyjęcia PZ z ilością > 0. */
    interface LastSupplier {
        String getItm8();

        String getSupplierCode();

        String getSupplierName();
    }

    /**
     * Linie przyjęć PZ z ilością > 0 przypisane do artykułów sklepu: po ITM8 z kartoteki, a linia z lokalnym ITM8
     * dostawcy spoza kartoteki ({@code 99…}) po EAN-ie, jak w {@link #ARTICLE_LINE}. Gdy EAN pasuje do kilku
     * artykułów, wybór ma być powtarzalny, więc bierze najmniejszy ITM8.
     */
    String STORE_ARTICLE_EANS = "with " + ArticleMergeRepository.MERGED + """
            , article_codes as (
                select ltrim(btrim(p.ean), '0') as ean, p.itm8 from products p where p.store_id = :storeId
                union
                select ltrim(btrim(pc.ean), '0'), pc.itm8 from product_codes pc
                where pc.store_id = :storeId and pc.current
                union
                select ltrim(btrim(pe.ean), '0'), p.itm8 from product_eans pe join products p on p.id = pe.product_id
                where p.store_id = :storeId
            ), article_eans as (
                select c.ean, min(coalesce(mm.main_itm8, c.itm8)) as itm8
                from article_codes c left join merged mm on mm.alias_itm8 = c.itm8 and c.ean = any (mm.eans)
                where c.ean <> '' group by c.ean
            )
            """;

    String DELIVERED_LINES = STORE_ARTICLE_EANS + """
            , delivered as (
                select d.id as document_id, d.number as document_number, d.document_date, l.supplier_code,
                       l.supplier_name, l.quantity, l.purchase_value, coalesce(mm.main_itm8, p.itm8, e.itm8) as itm8
                from document_lines l
                join documents d on d.id = l.document_id and d.error_marked_at is null
                left join products p on p.store_id = :storeId and p.itm8 = l.itm8
                left join merged mm on mm.alias_itm8 = l.itm8
                                    and mm.until_day is not distinct from article_line_epoch(:storeId, l.itm8, l.ean,
                                                                          cast(d.document_date as date))
                left join article_eans e on p.id is null and e.ean = ltrim(btrim(l.ean), '0')
                where d.store_id = :storeId and d.type = 'PZ' and l.quantity > 0
                  and d.document_date >= :since
            )
            """;

    /** Ostatnia dostawa artykułu. */
    interface LastDelivery {
        String getItm8();

        LocalDateTime getDocumentDate();

        String getSupplierCode();

        String getSupplierName();
    }

    /** Ostatnia dostawa każdego artykułu sklepu od {@code since} (artykułów bez przyjęcia nie ma w wyniku). */
    @Query(value = DELIVERED_LINES + """
            select distinct on (itm8) itm8, document_date, supplier_code, supplier_name
            from delivered
            where itm8 is not null
            order by itm8, document_date desc, document_number desc
            """, nativeQuery = true)
    List<LastDelivery> findLastDeliveries(UUID storeId, LocalDateTime since);

    /** Ostatnie przyjęcie artykułu z ceną zakupu netto za sztukę (wartość / ilość linii, bez korekt). */
    /** Dostawa artykułu z ilością (linie artykułu w jednym przyjęciu zsumowane), bez cen. */
    interface RecentDelivery extends LastDelivery {
        BigDecimal getQuantity();
    }

    /** Najwyżej {@code count} ostatnich przyjęć PZ każdego artykułu sklepu od {@code since}, od najnowszego. */
    @Query(value = DELIVERED_LINES + """
            , per_document as (
                select itm8, document_id, document_number, document_date, min(supplier_code) as supplier_code,
                       min(supplier_name) as supplier_name, sum(quantity) as quantity
                from delivered where itm8 is not null
                group by itm8, document_id, document_number, document_date
            ), ranked as (
                select p.*, row_number() over (partition by itm8
                       order by document_date desc, document_number desc) as place
                from per_document p
            )
            select itm8, document_date, supplier_code, supplier_name,
                   quantity
            from ranked where place <= :count
            order by itm8, place
            """, nativeQuery = true)
    List<RecentDelivery> findRecentDeliveries(UUID storeId, LocalDateTime since, int count);

    interface LastDeliveryPrice {
        String getItm8();

        LocalDateTime getDocumentDate();

        String getSupplierCode();

        String getSupplierName();

        BigDecimal getPrice();
    }

    /** Ostatnie przyjęcie PZ z wartością każdego artykułu sklepu od {@code since}, z ceną zakupu za sztukę. */
    @Query(value = DELIVERED_LINES + """
            select distinct on (itm8) itm8, document_date, supplier_code, supplier_name,
                   round(purchase_value / quantity, 4) as price
            from delivered
            where itm8 is not null and purchase_value > 0
            order by itm8, document_date desc, length(document_number) desc, document_number desc
            """, nativeQuery = true)
    List<LastDeliveryPrice> findLastDeliveryPrices(UUID storeId, LocalDateTime since);

    /**
     * Najwyżej {@code count} ostatnich przyjęć PZ z wartością każdego z artykułów {@code itm8s} od {@code since}, od
     * najnowszego, z ceną zakupu za sztukę (linie artykułu w przyjęciu zsumowane, bez gratisów).
     */
    @Query(value = DELIVERED_LINES + """
            , per_document as (
                select itm8, document_id, min(document_number) as document_number,
                       min(document_date) as document_date, min(supplier_code) as supplier_code,
                       min(supplier_name) as supplier_name, sum(purchase_value) as purchase_value,
                       sum(quantity) as quantity
                from delivered where itm8 in (:itm8s) and purchase_value > 0
                group by itm8, document_id
            ), ranked as (
                select p.*, row_number() over (partition by itm8
                       order by document_date desc, length(document_number) desc, document_number desc) as place
                from per_document p
            )
            select itm8, document_date, supplier_code, supplier_name, round(purchase_value / quantity, 4) as price
            from ranked where place <= :count
            order by itm8, place
            """, nativeQuery = true)
    List<LastDeliveryPrice> findRecentDeliveryPrices(UUID storeId, LocalDateTime since, Collection<String> itm8s,
            int count);

    /** Artykuł w przyjęciu PZ z ceną zakupu netto za sztukę i danymi z kartoteki. */
    interface DeliveryPrice {
        String getItm8();

        /**
         * Dzień końca wcielenia ITM8 i EAN linii, gdy linia nie należy do artykułu z kartoteki (towar pod
         * zwolnionym kodem): EAN i nazwa są wtedy z linii; {@code null} dla artykułu z kartoteki.
         */
        String getIncarnation();

        /** Linia z {@code incarnation}, a jej ITM8 ma w kartotece inny towar. */
        Boolean getFormerCode();

        UUID getDocumentId();

        String getDocumentNumber();

        LocalDateTime getDocumentDate();

        String getSupplierCode();

        String getSupplierName();

        BigDecimal getQuantity();

        BigDecimal getPrice();

        String getEan();

        String getName();

        /** Marka z kartoteki (przy mięsie gatunek, np. WIEPRZOWE); {@code null} dla towaru spoza niej. */
        String getBrand();

        String getNomenclature();

        /** Cena z cadencier, gdy artykuł jest na bieżącej liście cadencier; inaczej {@code null}. */
        BigDecimal getCadencierPrice();
    }

    /** Para artykuł sklepu + EAN (bez zer wiodących) i ile sztuk artykułu jest w opakowaniu z tym EAN-em. */
    interface ArticleEan {
        String getItm8();

        String getEan();

        BigDecimal getPack();
    }

    /**
     * Obowiązujące EAN-y artykułów sklepu: główny z kartoteki (1 szt.), multikody (z liczbą sztuk {@code sale_pack},
     * np. 4-pak; bez kodów przecen ze współczynnikiem ceny) i dawne pary z kartoteki ({@code product_eans}, 1 szt.),
     * bez zer wiodących. Tylko EAN-y artykułów {@code itm8s} (ITM8 po przecinku: jeden parametr, bez limitu
     * parametrów przy rocznym okresie), ale każdy z nich ze wszystkimi artykułami sklepu, które go mają (kod wspólny
     * dla kilku artykułów nie łączy sklepów). Pary mogą się powtarzać ({@code union all}: bez sortowania całej
     * kartoteki); łączy je wywołujący.
     */
    @Query(value = """
            with wanted as (
                select p.id, p.itm8, p.ean from products p
                where p.store_id = :storeId and p.itm8 = any (string_to_array(:itm8s, ','))
            ), wanted_eans as (
                select ltrim(w.ean, '0') as ean from wanted w
                union
                select ltrim(pc.ean, '0') from product_codes pc
                where pc.store_id = :storeId and pc.current and pc.itm8 = any (string_to_array(:itm8s, ','))
                union
                select ltrim(pe.ean, '0') from product_eans pe join wanted w on w.id = pe.product_id
            ), codes as (
                select ean from wanted_eans where ean <> ''
            )
            select p.itm8, ltrim(btrim(p.ean), '0') as ean, 1 as pack
            from codes c join products p on p.store_id = :storeId and ltrim(p.ean, '0') = c.ean
            union all
            select pc.itm8, ltrim(btrim(pc.ean), '0'), coalesce(nullif(pc.sale_pack, 0), 1)
            from codes c join product_codes pc on pc.store_id = :storeId and pc.current and ltrim(pc.ean, '0') = c.ean
            where pc.price_factor is null or pc.price_factor = 1
            union all
            select p.itm8, ltrim(btrim(pe.ean), '0'), 1
            from codes c join product_eans pe on ltrim(pe.ean, '0') = c.ean
            join products p on p.id = pe.product_id and p.store_id = :storeId
            """, nativeQuery = true)
    List<ArticleEan> findArticleEans(UUID storeId, String itm8s);

    /**
     * JIT wyłączony do końca transakcji: {@link #findDeliveryPrices} wygląda dla planisty na drogie, więc bez tego
     * Postgres kompiluje je JIT-em w każdym procesie równoległym (na produkcji ok. 2,3 s z 4,3 s).
     */
    @Query(value = "select set_config('jit', 'off', true)", nativeQuery = true)
    String disableJit();

    /**
     * Artykuły przyjęć PZ z okresu {@code since}-{@code until} (bez {@code until}) z ceną zakupu netto za sztukę z bonu
     * (linie artykułu w przyjęciu zsumowane, bez korekt i bez gratisów, czyli linii z wartością 0). EAN, nazwa i
     * nomenklatura z kartoteki sklepu, a bez artykułu w kartotece z linii.
     * <p>
     * ITM8 i kody sklepu (od 2, krótkie) Mercalys daje po usunięciu artykułu innemu towarowi, a oficjalny EAN (GS1,
     * nie od 2) należy zawsze do jednego towaru. Linia należy więc do artykułu z kartoteki tylko w jego wcieleniu
     * ({@code article_line_epoch}, jak karta artykułu): bieżącym, a przy artykule spoza najnowszego raportu kartoteki
     * ostatnim zamkniętym. Linia innego wcielenia (towar pod zwolnionym kodem, którego kartoteka nie zna, albo
     * poprzedni towar pod kodem zajętym przez nowy) i linia z ITM8 spoza kartoteki (np. ITM8 bazy przy świeżych) bez
     * połączenia przez multikod idą do artykułu z kartoteki po kodzie linii: oficjalny EAN łączy zawsze, a kod sklepu
     * tylko z artykułem, który miał go w kartotece w dniu przyjęcia (para od 2 dni przed pierwszym raportem z nią do
     * ostatniego). Bez trafienia linia zostaje osobnym towarem z EAN-em i nazwą z linii ({@code incarnation} = dzień
     * końca wcielenia i kod linii, {@code former_code}: jej ITM8 ma w kartotece inny towar).
     */
    @Query(value = "with " + ArticleMergeRepository.MERGED + """
            , epoch_items as (
                select distinct e.itm8 from article_epochs e where e.store_id = :storeId
            ), stale_epochs as (
                select e.itm8, max(e.until_day) as until_day
                from article_epochs e
                join products p on p.store_id = :storeId and p.itm8 = e.itm8
                                and p.last_seen_import_id is distinct from """
            + ArticleMergeRepository.LATEST_IMPORT + """

                where e.store_id = :storeId
                group by e.itm8
            ), raw_lines as materialized (
                select d.id as document_id, d.number as document_number, d.document_date, l.supplier_code,
                       l.supplier_name, l.quantity, l.purchase_value, l.itm8 as line_itm8, l.ean as line_ean,
                       ltrim(btrim(l.ean), '0') as plain_ean, l.name as line_name, l.nomenclature_code,
                       ltrim(btrim(l.ean), '0') ~ '^[0-9]{8,14}$' and ltrim(btrim(l.ean), '0') !~ '^2' as official,
                       case when l.itm8 in (select itm8 from epoch_items)
                            then article_line_epoch(:storeId, l.itm8, l.ean, cast(d.document_date as date))
                            else date 'infinity' end as epoch
                from document_lines l
                join documents d on d.id = l.document_id and d.error_marked_at is null
                where d.store_id = :storeId and d.type = 'PZ' and l.quantity > 0
                  and d.document_date >= :since and d.document_date < :until
            ), matched as materialized (
                select r.*, mm.main_itm8, p.id is not null as known_itm8,
                       case when r.epoch = coalesce(se.until_day, date 'infinity') then p.itm8 end as product_itm8,
                       -- Znacznik zamiast "main_itm8 is null and product_itm8 is null" w unmatched: dwa "is null" na
                       -- CTE bez statystyk planista szacował na 1 wiersz (zamiast tysięcy) i code_days liczył pętlą
                       -- 5 tys. × 861 par kodów (na produkcji 0,9 s z 2 s); boolean szacuje na połowę.
                       mm.main_itm8 is null and r.plain_ean <> ''
                       and (p.itm8 is null or r.epoch <> coalesce(se.until_day, date 'infinity')) as needs_code
                from raw_lines r
                left join merged mm on mm.alias_itm8 = r.line_itm8 and mm.until_day = r.epoch
                left join products p on p.store_id = :storeId and p.itm8 = r.line_itm8
                left join stale_epochs se on se.itm8 = r.line_itm8
            ), unmatched as (
                select plain_ean, official, cast(document_date as date) as day from matched
                where needs_code
            ), latest_import as (
                select """ + ArticleMergeRepository.LATEST_IMPORT + """
             as id
            ), line_codes as (
                select distinct plain_ean as ean from unmatched where not official
            ), code_pairs as (
                select c.ean, p.itm8, pe.first_seen_import_id, pe.last_seen_import_id
                from line_codes c
                join product_eans pe on ltrim(pe.ean, '0') = c.ean
                join products p on p.id = pe.product_id and p.store_id = :storeId
                union all
                select c.ean, p.itm8, p.first_seen_import_id, p.last_seen_import_id
                from line_codes c
                join products p on p.store_id = :storeId and ltrim(p.ean, '0') = c.ean
                where not exists (select 1 from product_eans pe where pe.product_id = p.id)
            ), store_codes as (
                select x.ean, x.itm8, cast(f.report_generated_at as date) - 2 as from_day,
                       case when x.last_seen_import_id = (select id from latest_import) then date 'infinity'
                            else cast(s.report_generated_at as date) end as to_day
                from code_pairs x
                join product_imports f on f.id = x.first_seen_import_id
                join product_imports s on s.id = x.last_seen_import_id
            ), code_days as (
                select distinct on (u.plain_ean, u.day) u.plain_ean as ean, u.day, sc.itm8
                from (select distinct plain_ean, day from unmatched where not official) u
                join store_codes sc on sc.ean = u.plain_ean and u.day between sc.from_day and sc.to_day
                order by u.plain_ean, u.day, sc.from_day desc, sc.itm8
            ), official_eans as (
                select distinct plain_ean as ean from unmatched where official
            ), official_codes as (
                select c.ean, p.itm8 from official_eans c
                join products p on p.store_id = :storeId and ltrim(p.ean, '0') = c.ean
                union
                select c.ean, pc.itm8 from official_eans c
                join product_codes pc on pc.store_id = :storeId and pc.current and ltrim(pc.ean, '0') = c.ean
                union
                select c.ean, p.itm8 from official_eans c
                join product_eans pe on ltrim(pe.ean, '0') = c.ean
                join products p on p.id = pe.product_id and p.store_id = :storeId
            ), article_eans as (
                select c.ean, min(coalesce(mm.main_itm8, c.itm8)) as itm8
                from official_codes c left join merged mm on mm.alias_itm8 = c.itm8 and c.ean = any (mm.eans)
                group by c.ean
            ), resolved as (
                -- Kod linii jest potrzebny tylko linii bez połączenia i bez artykułu z kartoteki w jej wcieleniu
                -- (pierwsze w coalesce niżej), więc EAN-y i kody sklepu szukamy tylko dla takich linii.
                select m.*, case when m.official then e.itm8 else cd.itm8 end as ean_itm8
                from matched m
                left join article_eans e on m.official and m.main_itm8 is null and m.product_itm8 is null
                                         and e.ean = m.plain_ean
                left join code_days cd on not m.official and m.main_itm8 is null and m.product_itm8 is null
                                       and cd.ean = m.plain_ean and cd.day = cast(m.document_date as date)
            ), delivered as (
                select r.*, coalesce(r.main_itm8, r.product_itm8, r.ean_itm8, r.line_itm8) as itm8,
                       case when coalesce(r.main_itm8, r.product_itm8, r.ean_itm8) is null
                            then cast(r.epoch as varchar) || ':' || r.plain_ean end as incarnation,
                       coalesce(r.main_itm8, r.product_itm8, r.ean_itm8) is null and r.known_itm8 as former_code
                from resolved r
            ), per_document as (
                select itm8, incarnation, bool_or(former_code) as former_code, document_id,
                       min(document_number) as document_number,
                       min(document_date) as document_date, min(supplier_code) as supplier_code,
                       min(supplier_name) as supplier_name, sum(quantity) as quantity,
                       sum(purchase_value) as purchase_value, min(line_ean) as line_ean,
                       min(line_name) as line_name, min(nomenclature_code) as nomenclature_code
                from delivered
                where itm8 is not null and coalesce(purchase_value, 0) > 0
                group by itm8, incarnation, document_id
            )
            select pd.itm8, pd.incarnation, pd.former_code, pd.document_id, pd.document_number, pd.document_date,
                   pd.supplier_code, pd.supplier_name, pd.quantity, round(pd.purchase_value / pd.quantity, 4) as price,
                   coalesce(p.ean, pd.line_ean) as ean, coalesce(p.name, pd.line_name) as name,
                   nullif(btrim(p.brand), '') as brand,
                   coalesce(p.subfamily_code,
                            nullif(left(replace(pd.nomenclature_code, ' ', ''), 6), '')) as nomenclature,
                   case when p.cadencier_price > 0 and c.itm8 is not null then p.cadencier_price end
                       as cadencier_price
            from per_document pd
            left join products p on pd.incarnation is null and p.store_id = :storeId and p.itm8 = pd.itm8
            left join cadencier_items c on pd.incarnation is null and c.store_id = :storeId and c.itm8 = pd.itm8
            """, nativeQuery = true)
    List<DeliveryPrice> findDeliveryPrices(UUID storeId, LocalDateTime since, LocalDateTime until);

    /** Ostatnia dostawa artykułu z datą pierwszej. */
    interface DeliverySpan extends LastDelivery {
        LocalDateTime getFirstDocumentDate();
    }

    /**
     * Ostatnia i pierwsza dostawa każdego artykułu sklepu od {@code since} (artykułów bez przyjęcia nie ma w wyniku),
     * jednym przejściem po przyjęciach: z całej historii to kilka sekund, więc nie liczymy go dwa razy.
     */
    @Query(value = DELIVERED_LINES + """
            select distinct on (itm8) itm8, document_date, supplier_code, supplier_name,
                   min(document_date) over (partition by itm8) as first_document_date
            from delivered
            where itm8 is not null
            order by itm8, document_date desc, document_number desc
            """, nativeQuery = true)
    List<DeliverySpan> findDeliverySpans(UUID storeId, LocalDateTime since);

    /** Artykuł w przyjęciu: linie tego samego artykułu są zsumowane. */
    interface DeliveredArticle {
        UUID getDocumentId();

        String getDocumentNumber();

        LocalDateTime getDocumentDate();

        String getSupplierCode();

        String getSupplierName();

        String getItm8();

        BigDecimal getQuantity();

        BigDecimal getPurchaseValue();
    }

    /** Artykuły przyjęć PZ od {@code since}, od najnowszego przyjęcia; ilości i kwoty z raportu, bez korekt. */
    @Query(value = DELIVERED_LINES + """
            select document_id, document_number, document_date, max(supplier_code) as supplier_code,
                   max(supplier_name) as supplier_name, itm8, sum(quantity) as quantity,
                   coalesce(sum(purchase_value), 0) as purchase_value
            from delivered
            where itm8 is not null
            group by document_id, document_number, document_date, itm8
            order by document_date desc, length(document_number) desc, document_number desc
            """, nativeQuery = true)
    List<DeliveredArticle> findDeliveredArticles(UUID storeId, LocalDateTime since);

    /** Dostarczona ilość artykułu. */
    interface DeliveredQuantity {
        String getItm8();

        BigDecimal getQuantity();
    }

    /** Ile przyjechało każdego artykułu w okresie (przyjęcia PZ, także pod lokalnym ITM8 dostawcy, po EAN-ie). */
    @Query(value = DELIVERED_LINES + """
            select itm8, sum(quantity) as quantity
            from delivered
            where itm8 is not null and document_date < :until
            group by itm8
            """, nativeQuery = true)
    List<DeliveredQuantity> sumDeliveredBetween(UUID storeId, LocalDateTime since, LocalDateTime until);

    /** Ostatni dostawca każdego z podanych artykułów z przyjęć PZ (artykułów bez przyjęcia nie ma w wyniku). */
    @Query(value = """
            select distinct on (l.itm8) l.itm8 as itm8, l.supplier_code as supplier_code,
                   l.supplier_name as supplier_name
            from document_lines l
            join documents d on d.id = l.document_id and d.error_marked_at is null
            where d.store_id = :storeId and d.type = 'PZ' and l.quantity > 0 and l.itm8 in (:itm8s)
              and l.supplier_code is not null
            order by l.itm8, d.document_date desc, d.number desc
            """, nativeQuery = true)
    List<LastSupplier> findLastSuppliers(UUID storeId, Collection<String> itm8s);

    /** Dostawca z przyjęć PZ sklepu: kod z linii, nazwa z najnowszej linii, ostatnia dostawa. */
    interface DeliverySupplier {
        String getSupplierCode();

        String getSupplierName();

        LocalDateTime getLastDelivery();
    }

    @Query(value = """
            select distinct on (l.supplier_code) l.supplier_code as supplierCode, l.supplier_name as supplierName,
                   d.document_date as lastDelivery
            from document_lines l
            join documents d on d.id = l.document_id and d.error_marked_at is null
            where d.store_id = :storeId and d.type = 'PZ' and coalesce(btrim(l.supplier_code), '') <> ''
            order by l.supplier_code, d.document_date desc
            """, nativeQuery = true)
    List<DeliverySupplier> findDeliverySuppliers(UUID storeId);

    /** Zakup od dostawcy w miesiącu i pozycji nomenklatury (kod bez spacji, pusty bez nomenklatury). */
    interface SupplierTurnoverAmount {
        LocalDate getMonth();

        String getNomenclatureCode();

        BigDecimal getDelivered();

        BigDecimal getCorrections();
    }

    /**
     * Przyjęcia PZ: wspólna część zapytań obrotu z dostawcą. Przyjęcie z linią dostawcy, wg daty przyjęcia (oba końce
     * włącznie), z miesiącem, do którego należy.
     */
    String SUPPLIER_DELIVERIES = """
            with deliveries as (
                select distinct d.id, cast(date_trunc('month', d.document_date) as date) as month
                from documents d
                join document_lines l on l.document_id = d.id
                where d.store_id = :storeId and d.type = 'PZ' and d.error_marked_at is null
                  and d.document_date >= cast(:from as timestamp)
                  and d.document_date < cast(:to as timestamp) + interval '1 day'
                  and l.supplier_code = :supplierCode
            )
            """;

    /**
     * Zakup netto od dostawcy po miesiącach i nomenklaturze linii: linie dostawcy w jego przyjęciach PZ i linie korekt
     * przypiętych do tych przyjęć (w miesiącu przyjęcia, jak przyjęcie po korektach). Linia korekty z innym dostawcą
     * się nie liczy, bez dostawcy tak.
     */
    @Query(value = SUPPLIER_DELIVERIES + """
            , amounts as (
                select dl.month, l.nomenclature_code, l.purchase_value as delivered, 0 as corrections
                from deliveries dl
                join document_lines l on l.document_id = dl.id
                where l.supplier_code = :supplierCode
                union all
                select dl.month, cl.nomenclature_code, 0, cl.purchase_value
                from deliveries dl
                join delivery_corrections c on c.delivery_id = dl.id and c.unlinked_at is null
                join document_lines cl on cl.document_id = c.correction_id
                where coalesce(nullif(btrim(cl.supplier_code), ''), :supplierCode) = :supplierCode
            )
            select month, coalesce(replace(nomenclature_code, ' ', ''), '') as nomenclatureCode,
                   sum(delivered) as delivered, sum(corrections) as corrections
            from amounts
            group by 1, 2
            """, nativeQuery = true)
    List<SupplierTurnoverAmount> sumSupplierTurnover(UUID storeId, String supplierCode, LocalDate from, LocalDate to);

    interface SupplierDeliveryCount {
        LocalDate getMonth();

        long getDeliveries();
    }

    @Query(value = SUPPLIER_DELIVERIES + """
            select month, count(*) as deliveries from deliveries group by month
            """, nativeQuery = true)
    List<SupplierDeliveryCount> countSupplierDeliveries(UUID storeId, String supplierCode, LocalDate from,
            LocalDate to);

    /** Korekty dostawcy z okresu, które nie są przypięte do żadnego przyjęcia. */
    interface UnattachedCorrections {
        long getCount();

        BigDecimal getPurchaseValue();
    }

    @Query(value = """
            select count(distinct d.id) as count, coalesce(sum(l.purchase_value), 0) as purchaseValue
            from documents d
            join document_lines l on l.document_id = d.id and l.supplier_code = :supplierCode
            where d.store_id = :storeId and d.type in ('PK', 'WZ')
              and d.document_date >= cast(:from as timestamp)
              and d.document_date < cast(:to as timestamp) + interval '1 day'
              and not exists (select 1 from delivery_corrections c
                              where c.correction_id = d.id and c.unlinked_at is null)
            """, nativeQuery = true)
    UnattachedCorrections sumUnattachedSupplierCorrections(UUID storeId, String supplierCode, LocalDate from,
            LocalDate to);

    /** Zakup netto linii dostawcy (kod z linii, bez niego z nagłówka) w jednej pozycji nomenklatury. */
    interface SupplierPurchase {
        String getSupplierCode();

        String getNomenclatureCode();

        BigDecimal getPurchaseValue();
    }

    /**
     * Zakup netto według dostawcy i nomenklatury linii z dokumentów podanych typów z datą w {@code [from, to)}, bez
     * przyjęć oznaczonych jako błąd. Korekty mają kwoty ze znakiem, więc obniżają sumę miesiąca, w którym je
     * wystawiono.
     */
    @Query("""
            select coalesce(l.supplierCode, d.supplierCode) as supplierCode, l.nomenclatureCode as nomenclatureCode,
                   sum(l.purchaseValue) as purchaseValue
            from DocumentLine l join l.document d
            where d.store.id = :storeId and d.type in :types and d.errorMarkedAt is null
              and d.documentDate >= :from and d.documentDate < :to and l.purchaseValue is not null
            group by coalesce(l.supplierCode, d.supplierCode), l.nomenclatureCode""")
    List<SupplierPurchase> sumPurchaseBySupplierAndNomenclature(UUID storeId, Collection<DocumentType> types,
            LocalDateTime from, LocalDateTime to);

    /** {@link SupplierPurchase} w jednym miesiącu (1-12). */
    interface MonthlySupplierPurchase extends SupplierPurchase {
        int getMonth();
    }

    /**
     * Jak {@link #sumPurchaseBySupplierAndNomenclature}, z podziałem na miesiące; okres {@code [from, to)} mieści się w
     * jednym roku.
     */
    @Query("""
            select coalesce(l.supplierCode, d.supplierCode) as supplierCode, l.nomenclatureCode as nomenclatureCode,
                   month(d.documentDate) as month, sum(l.purchaseValue) as purchaseValue
            from DocumentLine l join l.document d
            where d.store.id = :storeId and d.type in :types and d.errorMarkedAt is null
              and d.documentDate >= :from and d.documentDate < :to and l.purchaseValue is not null
            group by coalesce(l.supplierCode, d.supplierCode), l.nomenclatureCode, month(d.documentDate)""")
    List<MonthlySupplierPurchase> sumMonthlyPurchaseBySupplierAndNomenclature(UUID storeId,
            Collection<DocumentType> types, LocalDateTime from, LocalDateTime to);
}
