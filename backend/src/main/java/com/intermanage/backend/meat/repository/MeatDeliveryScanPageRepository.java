package com.intermanage.backend.meat.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.meat.entity.MeatDeliveryScanPage;

public interface MeatDeliveryScanPageRepository extends JpaRepository<MeatDeliveryScanPage, UUID> {

    @Query("select p from MeatDeliveryScanPage p where p.scan.id = :scanId order by p.position")
    List<MeatDeliveryScanPage> findPages(UUID scanId);

    @Query("select p from MeatDeliveryScanPage p where p.scan.id = :scanId and p.position = :position")
    Optional<MeatDeliveryScanPage> findPage(UUID scanId, int position);

    /** Same typy plików, bez treści. */
    @Query("select p.contentType from MeatDeliveryScanPage p where p.scan.id = :scanId order by p.position")
    List<String> findContentTypes(UUID scanId);
}
