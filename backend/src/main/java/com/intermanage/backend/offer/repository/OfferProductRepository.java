package com.intermanage.backend.offer.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.offer.entity.OfferProduct;

/** Katalog towarów hurtowni i dopasowanie im podrodziny. */
public interface OfferProductRepository extends JpaRepository<OfferProduct, Long> {

    List<OfferProduct> findBySenderId(UUID senderId);

    boolean existsBySenderId(UUID senderId);

    /** Towary z najnowszych ofert hurtowni, które są na liście. */
    @Query("""
            select p from OfferProduct p
            where p.active and p.senderId in (select s.id from OfferSender s where s.deletedAt is null)
            order by p.id""")
    List<OfferProduct> findOffered();

    /**
     * Podrodzina z kartotek wszystkich sklepów: ta, którą ma najwięcej sklepów (przy remisie ta z większą liczbą
     * artykułów, potem niższy kod). Zmienia też wcześniejsze dopasowanie modelu, gdy towar trafił już do kartoteki.
     * Kody wewnętrzne 2… (waga, sklep) pomijamy: w każdym sklepie to inny towar.
     */
    @Transactional
    @Modifying
    @Query(value = """
            with keys as materialized (
                select distinct item_key as k from offer_products
                where active and item_key ~ '^[0-9]+$' and item_key !~ '^2([0-9]{7}|[0-9]{12})$'
            ), found as materialized (
                select k.k, p.store_id, p.id, p.subfamily_code
                from keys k join products p on ltrim(p.ean, '0') = k.k
                where length(p.subfamily_code) = 6
                union
                select k.k, p.store_id, p.id, p.subfamily_code
                from keys k
                join product_codes c on c.current and ltrim(c.ean, '0') = k.k
                join products p on p.store_id = c.store_id and p.itm8 = c.itm8
                where length(p.subfamily_code) = 6
            ), best as (
                select distinct on (k) k, subfamily_code
                from (select k, subfamily_code, count(distinct store_id) as stores, count(*) as articles
                      from found group by 1, 2) votes
                order by k, stores desc, articles desc, subfamily_code
            )
            update offer_products o set subfamily_code = b.subfamily_code, subfamily_source = 'CATALOG'
            from best b
            where o.active and o.item_key = b.k
              and (o.subfamily_code is distinct from b.subfamily_code or o.subfamily_source <> 'CATALOG')
            """, nativeQuery = true)
    int assignFromCatalogs();

    /** Ten sam EAN u innej hurtowni ma już podrodzinę: model nie musi go oceniać drugi raz. */
    @Transactional
    @Modifying
    @Query(value = """
            update offer_products o set subfamily_code = k.subfamily_code, subfamily_source = k.subfamily_source
            from (select distinct on (item_key) item_key, subfamily_code, subfamily_source from offer_products
                  where subfamily_code is not null and item_key ~ '^[0-9]+$'
                  order by item_key, subfamily_source desc) k
            where o.active and o.subfamily_code is null and o.item_key = k.item_key
            """, nativeQuery = true)
    int copyBetweenSenders();

    /** Towary bez podrodziny, których model jeszcze nie oceniał albo oceniał dawno. */
    @Query("""
            select p from OfferProduct p
            where p.active and p.subfamilyCode is null and (p.aiCheckedAt is null or p.aiCheckedAt < :before)
              and p.senderId in (select s.id from OfferSender s where s.deletedAt is null)
            order by p.id""")
    List<OfferProduct> findWithoutSubfamily(Instant before, Limit limit);

    @Transactional
    @Modifying
    @Query("""
            update OfferProduct p set p.subfamilyCode = :code, p.subfamilySource = 'AI', p.aiCheckedAt = :at
            where p.id = :id and p.subfamilyCode is null""")
    int assignByAi(Long id, String code, Instant at);

    @Transactional
    @Modifying
    @Query("update OfferProduct p set p.aiCheckedAt = :at where p.id in :ids and p.subfamilyCode is null")
    int markAiChecked(List<Long> ids, Instant at);
}
