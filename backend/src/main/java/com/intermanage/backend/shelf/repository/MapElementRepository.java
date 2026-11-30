package com.intermanage.backend.shelf.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.shelf.entity.MapElement;

public interface MapElementRepository extends JpaRepository<MapElement, UUID> {

    /** Kolejny numer kodu regału albo półki (wspólna sekwencja, kody są unikalne w całej aplikacji). */
    @Query(value = "select nextval('shelf_code_seq')", nativeQuery = true)
    long nextCode();

    @Query("select e from MapElement e where e.storeId = :storeId and e.deletedAt is null order by e.routeOrder, e.name")
    List<MapElement> findActive(UUID storeId);

    /** Elementy usunięte razem w tej chwili (jednym zapisem mapy), do przywrócenia. */
    @Query("select e from MapElement e where e.storeId = :storeId and e.deletedAt = :at")
    List<MapElement> findDeletedAt(UUID storeId, Instant at);
}
