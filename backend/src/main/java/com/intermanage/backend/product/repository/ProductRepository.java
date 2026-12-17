package com.intermanage.backend.product.repository;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.store.entity.Store;

/** Wyszukiwanie produktów po słowach: {@link ProductSearch}. */
public interface ProductRepository extends JpaRepository<Product, UUID>, JpaSpecificationExecutor<Product> {

    List<Product> findByStore(Store store);

    long countByStoreId(UUID storeId);

    Optional<Product> findByIdAndStoreId(UUID id, UUID storeId);

    Optional<Product> findByStoreIdAndItm8(UUID storeId, String itm8);

    List<Product> findByIdInAndStoreId(Collection<UUID> ids, UUID storeId);

    /** Produkty sklepu po bieżącym EAN-ie (np. lista wklejona z Excela). */
    List<Product> findByStoreIdAndEanIn(UUID storeId, Collection<String> eans);

    List<Product> findByStoreIdAndItm8In(UUID storeId, Collection<String> itm8s);

    /** Inne artykuły tej marki z raportu kartoteki (podpowiedź cen przy zakładaniu odmiany). */
    @Query("""
            select p from Product p
            where p.store.id = :storeId and lower(p.brand) = lower(:brand) and p.lastSeenImport.id = :importId
              and p.itm8 <> :itm8
            order by p.name""")
    List<Product> findBrandSiblings(UUID storeId, String brand, UUID importId, String itm8, Limit limit);

    /**
     * ITM8 artykułów, których kod bez zer wiodących zaczyna się od {@code from} ({@code to} = {@code from} jako liczba
     * o jeden większa, {@link ProductSearch#codeRangeEnd}): główny EAN, obowiązujący EAN z multikodów albo ITM8.
     * Przedział zamiast {@code like 'kod%'}, bo przy kolacji C.UTF-8 Postgres nie używa do LIKE zwykłego indeksu;
     * każda gałąź idzie po swoim indeksie (V51, V61, V243), więc to ułamek milisekundy zamiast przeglądania kartoteki.
     */
    @Query(value = """
            select p.itm8 from products p
            where p.store_id = :storeId and ltrim(p.ean, '0') >= :from and ltrim(p.ean, '0') < :to
            union
            select c.itm8 from product_codes c
            where c.store_id = :storeId and c.current and ltrim(c.ean, '0') >= :from and ltrim(c.ean, '0') < :to
            union
            select p.itm8 from products p
            where p.store_id = :storeId and ltrim(p.itm8, '0') >= :from and ltrim(p.itm8, '0') < :to
            """, nativeQuery = true)
    List<String> findItm8sByCodePrefix(UUID storeId, String from, String to);

    /** Artykuły sklepu z podrodziną w przedziale ({@code from} włącznie, {@code to} bez), np. rejon 14 = „14”–„15”. */
    @Query("""
            select p from Product p
            where p.store.id = :storeId and p.subfamilyCode >= :from and p.subfamilyCode < :to
            order by p.name""")
    List<Product> findBySubfamilyRange(UUID storeId, String from, String to);

    /** Artykuł z ceną sprzedaży narzuconą przez centralę (CENA_CAD). */
    interface CadencierPrice {
        String getItm8();

        BigDecimal getCadencierPrice();
    }

    /** CENA_CAD podanych artykułów (tablica, bo ITM8 bywa kilka tysięcy). */
    @Query(value = """
            select p.itm8 as itm8, p.cadencier_price as cadencier_price from products p
            where p.store_id = :storeId and p.cadencier_price > 0 and p.itm8 = any(cast(:itm8s as varchar[]))
            """, nativeQuery = true)
    List<CadencierPrice> findCadencierPrices(UUID storeId, String[] itm8s);

    /** Produkty sklepu, których nie było w danym imporcie (zostają w bazie z danymi z wcześniejszego). */
    long countByStoreIdAndLastSeenImportIdNot(UUID storeId, UUID importId);

    /**
     * Artykułów nie ma w raporcie: zostają w kartotece, ale tracą to, co obowiązuje tylko z ostatniego raportu:
     * CENA_CAD, stan i rotację, i nie są już aktywne. Zwykle system sklepu przeniósł EAN na nowy ITM8 razem ze stanem,
     * więc stary stan na starej karcie liczyłby się drugi raz (ujemne stany, zerówki, magazyn). Gdy karta wróci do
     * raportu, {@link Product#seenIn} wpisze jej dane z pliku. Jedno zapytanie zamiast encji, bo kartoteka dużego
     * sklepu ma ok. 200 tys. artykułów.
     */
    @Modifying
    @Query(value = """
            update products set cadencier_price = null, stock = null, rotation = null, active = false, updated_at = now()
            where store_id = :storeId and last_seen_import_id <> :importId
              and (cadencier_price is not null or stock is not null or rotation is not null
                   or active is distinct from false)
            """, nativeQuery = true)
    int clearMissingFromImport(UUID storeId, UUID importId);

    /**
     * Artykuły paczki były w imporcie: jedno zapytanie zamiast UPDATE-u encji na każdy wiersz (encja nie zapisuje
     * {@code last_seen_import_id}). Pomija te, które już go mają (nowe artykuły tego importu).
     */
    @Modifying
    @Query(value = """
            update products set last_seen_import_id = :importId
            where store_id = :storeId and itm8 = any(cast(:itm8s as varchar[])) and last_seen_import_id <> :importId
            """, nativeQuery = true)
    int markSeenInImport(UUID storeId, UUID importId, String[] itm8s);

    /**
     * Blokada doradcza Postgresa na czas transakcji: dwa importy do tego samego sklepu wykonają się po kolei.
     * Funkcja zwraca {@code void}, więc owijamy ją w zapytanie zwracające liczbę.
     */
    @Query(value = "select 1 from (select pg_advisory_xact_lock(hashtextextended(:key, 0))) l", nativeQuery = true)
    int lockForImport(String key);

    /** Wszystkie EAN-y artykułu: bieżący, dawne pary ITM8 + EAN i obowiązujące multikody. */
    @Query(value = """
            select p.ean from products p where p.id = :productId
            union select e.ean from product_eans e where e.product_id = :productId
            union select c.ean from product_codes c
                  where c.store_id = :storeId and c.itm8 = :itm8 and c.current
            """, nativeQuery = true)
    List<String> findAllEans(UUID storeId, UUID productId, String itm8);
}
