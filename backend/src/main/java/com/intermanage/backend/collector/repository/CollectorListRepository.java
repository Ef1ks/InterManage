package com.intermanage.backend.collector.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.collector.entity.CollectorList;

public interface CollectorListRepository extends JpaRepository<CollectorList, UUID> {

    /** Bieżące listy: przyjęte od {@code since} (ostatnie 24 godziny). */
    @Query("""
            select l from CollectorList l join fetch l.collector
            where l.storeId = :storeId and l.deletedAt is null and l.receivedAt >= :since
            order by l.receivedAt desc, l.id desc""")
    List<CollectorList> findLatest(UUID storeId, Instant since, Limit limit);

    /** Archiwum: listy przyjęte przed {@code before}, najnowsze najpierw. */
    @Query("""
            select l from CollectorList l join fetch l.collector
            where l.storeId = :storeId and l.deletedAt is null and l.receivedAt < :before
            order by l.receivedAt desc, l.id desc""")
    List<CollectorList> findArchived(UUID storeId, Instant before, Limit limit);

    @Query("""
            select l from CollectorList l join fetch l.collector
            where l.storeId = :storeId and l.id in :ids and l.deletedAt is null
            order by l.receivedAt, l.id""")
    List<CollectorList> findActive(UUID storeId, Collection<UUID> ids);

    /** Bieżące listy (od {@code since}) bez protokołu (licznik w menu); archiwum się nie liczy. */
    @Query("""
            select count(l) from CollectorList l
            where l.storeId = :storeId and l.deletedAt is null and l.receivedAt >= :since and not exists (
                select 1 from CollectorListProtocol p where p.listId = l.id and p.undoneAt is null)""")
    long countWaiting(UUID storeId, Instant since);

    /** Listy, z których nic jeszcze nie powstało (jak {@link #countWaiting}, z kolektorem). */
    @Query("""
            select l from CollectorList l join fetch l.collector
            where l.storeId = :storeId and l.deletedAt is null and l.receivedAt >= :since and not exists (
                select 1 from CollectorListProtocol p where p.listId = l.id and p.undoneAt is null)
            order by l.receivedAt, l.id""")
    List<CollectorList> findWithoutOutput(UUID storeId, Instant since);

    /** Ile nieusuniętych inwentaryzacji powstało z listy. */
    @Query(value = """
            select count(*) from collector_files f join collector_file_sources s on s.file_id = f.id
            where s.list_id = :listId and f.kind = 'INVENTORY' and f.deleted_at is null""", nativeQuery = true)
    long countInventories(UUID listId);
}
