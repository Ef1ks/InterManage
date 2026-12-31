package com.intermanage.backend.collector.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.collector.entity.CollectorFile;
import com.intermanage.backend.collector.entity.CollectorFileLine;

import jakarta.persistence.LockModeType;

public interface CollectorFileRepository extends JpaRepository<CollectorFile, UUID> {

    @Query("""
            select f from CollectorFile f left join fetch f.createdBy left join fetch f.loadedBy
            where f.storeId = :storeId and f.deletedAt is null order by f.createdAt desc""")
    List<CollectorFile> findLatest(UUID storeId, Limit limit);

    @Query("""
            select count(f) from CollectorFile f
            where f.storeId = :storeId and f.deletedAt is null and f.status = 'WAITING' and f.kind = :kind""")
    long countWaiting(UUID storeId, CollectorFile.Kind kind);

    @Query("""
            select f from CollectorFile f left join fetch f.createdBy
            where f.storeId = :storeId and f.deletedAt is null and f.status = 'WAITING' and f.createdAt >= :since
            order by f.createdAt""")
    List<CollectorFile> findWaiting(UUID storeId, Instant since);

    /** Czekająca pozycja, do której dopisują się kolejne artykuły (przeliczenia warzyw); najwyżej jedna na sklep. */
    @Query("""
            select f from CollectorFile f
            where f.storeId = :storeId and f.origin = :origin and f.status = 'WAITING' and f.deletedAt is null""")
    Optional<CollectorFile> findOpen(UUID storeId, CollectorFile.Origin origin);

    /** Pozycja z blokadą wiersza (wgranie inwentaryzacji). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from CollectorFile f where f.id = :id and f.storeId = :storeId and f.deletedAt is null")
    Optional<CollectorFile> findForUpdate(UUID storeId, UUID id);

    @Query("""
            select f from CollectorFile f left join fetch f.createdBy left join fetch f.loadedBy
            where f.storeId = :storeId and f.kind = 'INVENTORY' and f.status = 'WAITING' and f.deletedAt is null
            order by f.createdAt desc""")
    List<CollectorFile> findWaitingInventories(UUID storeId, Limit limit);

    /** Inwentaryzacje wgrane w tym czasie, od najnowszej. */
    @Query("""
            select f from CollectorFile f left join fetch f.createdBy left join fetch f.loadedBy
            where f.storeId = :storeId and f.kind = 'INVENTORY' and f.status = 'LOADED' and f.deletedAt is null
              and f.loadedAt >= :from and f.loadedAt < :to order by f.loadedAt desc""")
    List<CollectorFile> findLoadedInventories(UUID storeId, Instant from, Instant to, Limit limit);

    @Query("""
            select f.id from CollectorFile f
            where f.storeId = :storeId and f.kind = 'INVENTORY' and f.fileName = :fileName and f.deletedAt is null""")
    List<UUID> findInventoryByFileName(UUID storeId, String fileName);

    /** Inwentaryzacje (nieusunięte) z tych list kolektora. */
    @Query(value = """
            select distinct f.id from collector_files f join collector_file_sources s on s.file_id = f.id
            where s.list_id in (:listIds) and f.kind = 'INVENTORY' and f.deleted_at is null""", nativeQuery = true)
    List<UUID> findInventoriesOfLists(Collection<UUID> listIds);

    /** Listy kolektora, które złożyły się na pozycje: nazwa listy, a bez niej nazwa kolektora. */
    @Query(value = """
            select s.file_id as fileId, s.list_id as listId, coalesce(l.name, c.name) as name
            from collector_file_sources s join collector_lists l on l.id = s.list_id
            join store_collectors c on c.id = l.collector_id
            where s.file_id in (:ids) order by l.received_at""", nativeQuery = true)
    List<Source> findSources(Collection<UUID> ids);

    interface Source {
        UUID getFileId();

        UUID getListId();

        String getName();
    }

    @Query("select l from CollectorFileLine l where l.fileId = :fileId order by l.position")
    List<CollectorFileLine> findLines(UUID fileId);

    @Query("select l.fileId as fileId, count(l) as lines from CollectorFileLine l where l.fileId in :ids group by l.fileId")
    List<LineCount> countLines(Collection<UUID> ids);

    interface LineCount {
        UUID getFileId();

        long getLines();
    }

    /** Ile list kolektora złożyło się na pozycję (0 = z tabeli wprowadzania danych albo Protokołów). */
    @Query(value = "select count(*) from collector_file_sources where file_id = :fileId", nativeQuery = true)
    long countSources(UUID fileId);

    @Modifying
    @Query(value = "insert into collector_file_sources (file_id, list_id) values (:fileId, :listId) on conflict do nothing",
            nativeQuery = true)
    void addSource(UUID fileId, UUID listId);
}
