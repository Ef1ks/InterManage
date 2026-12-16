package com.intermanage.backend.supplier.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.document.repository.DocumentRepository;
import com.intermanage.backend.common.component.Nip;
import com.intermanage.backend.supplier.entity.Supplier;

public interface SupplierRepository extends JpaRepository<Supplier, UUID> {

    /** Dostawcy z raportu (z kodem), do scalenia z nowym plikiem. */
    @Query("select s from Supplier s where s.store.id = :storeId and s.code is not null")
    List<Supplier> findImported(UUID storeId);

    @Query("select s from Supplier s where s.store.id = :storeId order by lower(s.name), s.code")
    List<Supplier> findByStore(UUID storeId);

    /** Dostawcy sklepu z tym NIP-em (dostawca z raportu przed dodanym ręcznie). */
    @Query("select s from Supplier s where s.store.id = :storeId and s.nip = :nip order by s.code nulls last, s.name")
    List<Supplier> findByNip(UUID storeId, String nip);

    /**
     * Dostawcy sklepu dla NIP-u źle odczytanego ze zdjęcia w jednej cyfrze ({@link Nip#isMisreadOf}); puste, gdy NIP
     * jest poprawny albo pasuje do więcej niż jednego NIP-u z listy.
     */
    default List<Supplier> findByMisreadNip(UUID storeId, String nip) {
        if (nip == null || Nip.isValid(nip)) {
            return List.of();
        }
        List<String> similar = findByStore(storeId).stream().map(Supplier::getNip)
                .filter(actual -> Nip.isMisreadOf(nip, actual)).distinct().toList();
        return similar.size() == 1 ? findByNip(storeId, similar.getFirst()) : List.of();
    }

    @Query("select s from Supplier s where s.id = :id and s.store.id = :storeId")
    Optional<Supplier> findInStore(UUID storeId, UUID id);

    @Query("""
            select count(s) > 0 from Supplier s where s.store.id = :storeId and s.code is null
            and lower(s.name) = lower(:name) and (:exceptId is null or s.id <> :exceptId)""")
    boolean existsManualByName(UUID storeId, String name, UUID exceptId);

    /** Kody dostawców sklepu o podanych NIP-ach; dodani ręcznie nie mają kodu. */
    @Query("select s.code from Supplier s where s.store.id = :storeId and s.code is not null and s.nip in :nips")
    List<String> findCodesByNips(UUID storeId, Collection<String> nips);

    /** Dostawcy z raportu z NIP-em w podanych sklepach (do sprawdzania, czyja jest faktura o numerze z przyjęcia). */
    @Query("""
            select s from Supplier s join fetch s.store where s.store.id in :storeIds and s.code is not null
            and s.nip is not null""")
    List<Supplier> findWithRealNip(Collection<UUID> storeIds);

    long countByStoreId(UUID storeId);

    @Query("select count(s) from Supplier s where s.store.id = :storeId and s.code is null")
    long countManual(UUID storeId);

    /** Blokada importu listy dostawców sklepu do końca transakcji, jak w {@link DocumentRepository#lockForImport}. */
    @Query(value = "select 1 from (select pg_advisory_xact_lock(hashtextextended(:key, 0))) l", nativeQuery = true)
    int lockForImport(String key);
}
