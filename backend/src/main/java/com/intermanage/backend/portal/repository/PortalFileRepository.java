package com.intermanage.backend.portal.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.portal.entity.PortalFile;
import com.intermanage.backend.portal.entity.PortalTaskKind;

public interface PortalFileRepository extends JpaRepository<PortalFile, UUID> {

    /** Które z podanych plików sklepu już mamy. */
    @Query("select f.sourceKey from PortalFile f where f.kind = :kind and f.storeId = :storeId "
            + "and f.sourceKey in :keys")
    List<String> findStoreKeys(PortalTaskKind kind, UUID storeId, Collection<String> keys);

    /** Które z podanych plików wspólnych dla sieci już mamy. */
    @Query("select f.sourceKey from PortalFile f where f.kind = :kind and f.storeId is null "
            + "and f.sourceKey in :keys")
    List<String> findNetworkKeys(PortalTaskKind kind, Collection<String> keys);
}
