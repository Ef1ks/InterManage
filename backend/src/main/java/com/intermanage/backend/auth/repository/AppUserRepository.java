package com.intermanage.backend.auth.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.auth.entity.AppUser;

public interface AppUserRepository extends JpaRepository<AppUser, UUID> {

    @EntityGraph(attributePaths = {"role", "role.permissions"})
    @Query("select u from AppUser u where u.id = :id")
    Optional<AppUser> findWithRoleById(UUID id);

    @EntityGraph(attributePaths = {"role", "role.permissions"})
    @Query("select u from AppUser u where u.username = :username")
    Optional<AppUser> findWithRoleByUsername(String username);

    /** Konta (nieusunięte) z tym adresem e-mail, do logowania mailem zamiast loginu. */
    @EntityGraph(attributePaths = {"role", "role.permissions"})
    @Query("select u from AppUser u where u.email = :email and u.deletedAt is null")
    List<AppUser> findWithRoleByEmail(String email);

    @EntityGraph(attributePaths = {"role", "stores"})
    @Query("select u from AppUser u order by lower(u.displayName)")
    List<AppUser> findAllWithRole();

    boolean existsByUsername(String username);

    @Query("select count(u) > 0 from AppUser u where u.email = :email and u.deletedAt is null and (:excludedId is null or u.id <> :excludedId)")
    boolean existsByEmailExcluding(String email, UUID excludedId);

    long countByRoleId(UUID roleId);

    @Query("select count(u) from AppUser u where u.role.owner = true and u.enabled = true and u.id <> :excludedId")
    long countOtherActiveOwners(UUID excludedId);

    boolean existsByRoleOwnerTrue();

    /** Aktywni właściciele z adresem e-mail (powiadomienia, np. o nieudanej kopii zapasowej). */
    @Query("select u from AppUser u where u.role.owner = true and u.enabled = true and u.email is not null")
    List<AppUser> findActiveOwnersWithEmail();

    @Query("select u.id from AppUser u where u.role.owner = true and u.enabled = true and u.deletedAt is null")
    List<UUID> findActiveOwnerIds();

    @Query("select u.role.id, count(u) from AppUser u group by u.role.id")
    List<Object[]> countUsersPerRole();

    /** Konta, które mają jeszcze dawną rolę globalną zamiast rang w sklepach (przed przeniesieniem). */
    @Query("select u from AppUser u join fetch u.role r where r.owner = false and r.systemKey is null")
    List<AppUser> findWithLegacyRole();

    /** Aktywne konta z dostępem do sklepu (właściciele i konta przypisane do sklepu), z rangami do uprawnień. */
    @Query("""
            select distinct u from AppUser u join fetch u.role r left join u.stores s
            where u.enabled = true and u.deletedAt is null and (r.owner = true or s.id = :storeId)""")
    List<AppUser> findActiveWithStoreAccess(UUID storeId);
}
