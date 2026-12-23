package com.intermanage.backend.store.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.store.entity.Store;

public interface StoreRepository extends JpaRepository<Store, UUID> {

    @Query("select s from Store s order by s.number")
    List<Store> findAllOrdered();

    @Query("select s from Store s where s.active = true order by s.number")
    List<Store> findActiveOrdered();

    /** Aktywne sklepy firmy. */
    @Query("select s from Store s where s.active = true and s.nip = :nip order by s.number")
    List<Store> findActiveByNip(String nip);

    /** Dwa sklepy jednej firmy (ten sam, wpisany NIP). */
    @Query("select count(a) > 0 from Store a, Store b where a.id = :first and b.id = :second and a.nip = b.nip")
    boolean isSameCompany(UUID first, UUID second);

    boolean existsByNumber(String number);

    boolean existsByNumberAndIdNot(String number, UUID id);

    @Query("select s.id, count(u) from AppUser u join u.stores s group by s.id")
    List<Object[]> countUsersPerStore();

    /** Czy pracownik ma przypisany ten sklep i sklep jest aktywny. */
    @Query("""
            select count(s) > 0 from AppUser u join u.stores s
            where u.id = :userId and s.id = :storeId and s.active = true""")
    boolean isAssigned(UUID userId, UUID storeId);
}
