package com.intermanage.backend.sales.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.sales.entity.DddSupplierNip;

public interface DddSupplierNipRepository extends JpaRepository<DddSupplierNip, UUID> {

    /** Dopisuje NIP-y z szablonu albo odświeża znane (nazwa, miesiąc). */
    @Modifying
    @Query(value = """
            insert into ddd_supplier_nips (store_id, nip, name, month)
            select :storeId, r.nip, r.name, :month
            from unnest(cast(:nips as varchar[]), cast(:names as varchar[])) as r(nip, name)
            on conflict (store_id, nip) do update set name = excluded.name,
                month = greatest(ddd_supplier_nips.month, excluded.month), seen_at = now()
            """, nativeQuery = true)
    int remember(UUID storeId, LocalDate month, String[] nips, String[] names);

    @Query("select d.nip from DddSupplierNip d where d.storeId = :storeId")
    List<String> findNips(UUID storeId);

    @Query("select distinct d.nip from DddSupplierNip d")
    List<String> findAllNips();

    @Query("select max(d.month) from DddSupplierNip d where d.storeId = :storeId")
    Optional<LocalDate> findLastMonth(UUID storeId);
}
