package com.intermanage.backend.newarticle.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.newarticle.entity.NewArticle;

/** Zakładane kartoteki i stan ich plików w kolejce plików sklepu. */
public interface NewArticleRepository extends JpaRepository<NewArticle, UUID> {

    /** Plik nowych artykułów: czy jest już w folderze sklepu, czy czeka na makro i makro, które go wczytuje. */
    interface FileState {
        UUID getItemId();

        boolean getSaved();

        boolean getMacroRequested();

        UUID getJobId();
    }

    @EntityGraph(attributePaths = {"createdBy", "supplier"})
    @Query("""
            select a from NewArticle a where a.storeId = :storeId and a.cancelledAt is null
            order by case when a.doneAt is null then 0 else 1 end, a.createdAt desc, a.id desc""")
    List<NewArticle> findActive(UUID storeId, Limit limit);

    @EntityGraph(attributePaths = {"createdBy", "supplier"})
    @Query("""
            select a from NewArticle a
            where a.storeId = :storeId and a.cancelledAt is null and (a.proposalId in :proposalIds or a.ean in :eans)
            order by a.createdAt desc, a.id desc""")
    List<NewArticle> findForProposals(UUID storeId, Collection<UUID> proposalIds, Collection<String> eans);

    @Query("""
            select a from NewArticle a where a.storeId = :storeId and a.ean = :ean and a.cancelledAt is null
            and a.doneAt is null""")
    List<NewArticle> findOpenByEan(UUID storeId, String ean);

    @Query("select a.ean from NewArticle a where a.storeId = :storeId and a.weighed and a.cancelledAt is null")
    List<String> findScaleEans(UUID storeId);

    Optional<NewArticle> findByIdAndStoreId(UUID id, UUID storeId);

    /** Artykuły, których pliki wczytywało to makro. */
    @Query(value = """
            select a.id from new_articles a join store_file_queue q on q.id = a.file_item_id
            where q.macro_job_id = :jobId and a.stage = 'ARTICLE' and a.cancelled_at is null""", nativeQuery = true)
    List<UUID> findIdsByFileJob(UUID jobId);

    @Query("select a.id from NewArticle a where a.cardJobId = :jobId and a.doneAt is null and a.cancelledAt is null")
    List<UUID> findIdsByCardJob(UUID jobId);

    /** Jedno makro wysyła ceny wszystkich artykułów, które na nie czekały. */
    @Query("select a.id from NewArticle a where a.pricesJobId = :jobId and a.doneAt is null and a.cancelledAt is null")
    List<UUID> findIdsByPricesJob(UUID jobId);

    @Query(value = """
            select q.id as itemId, q.saved_at is not null as saved, q.macro_requested_at is not null as macroRequested,
                q.macro_job_id as jobId
            from store_file_queue q where q.id in (:itemIds)""", nativeQuery = true)
    List<FileState> findFileStates(Collection<UUID> itemIds);

    /** Najczęstszy kod VAT artykułów podrodziny. */
    @Query(value = """
            select p.vat_code from products p
            where p.store_id = :storeId and p.subfamily_code = :subfamily and p.vat_code is not null
            group by p.vat_code order by count(*) desc, p.vat_code limit 1""", nativeQuery = true)
    Short findUsualVatCode(UUID storeId, String subfamily);

    /** Zlecenia sklepu po kolei: dwa naraz nie dostaną tego samego wolnego kodu 24. */
    @Query(value = "select 1 from (select pg_advisory_xact_lock(hashtextextended(:key, 0))) l", nativeQuery = true)
    int lock(String key);
}
