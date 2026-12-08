package com.intermanage.backend.download.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.download.entity.DownloadIcon;

public interface DownloadIconRepository extends JpaRepository<DownloadIcon, UUID> {

    /** Obowiązująca ikona pozycji (bez zastąpienia), także usunięta: ją przywraca „Przywróć”. */
    @Query("select i from DownloadIcon i where i.download.id = :downloadId and i.replacedAt is null")
    Optional<DownloadIcon> findCurrent(UUID downloadId);

    /** Pozycja i jej widoczna ikona (bez treści), do listy. */
    interface Current {
        UUID getDownloadId();

        UUID getId();
    }

    @Query("""
            select i.download.id as downloadId, i.id as id from DownloadIcon i
            where i.replacedAt is null and i.removedAt is null""")
    List<Current> findVisible();
}
