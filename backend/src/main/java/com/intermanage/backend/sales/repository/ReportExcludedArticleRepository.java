package com.intermanage.backend.sales.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.sales.entity.ArticleExclusionReport;
import com.intermanage.backend.sales.entity.ReportExcludedArticle;

public interface ReportExcludedArticleRepository extends JpaRepository<ReportExcludedArticle, UUID> {

    @Query("""
            select excluded from ReportExcludedArticle excluded
            join fetch excluded.product product
            left join fetch excluded.excludedBy
            where product.store.id = :storeId and excluded.report = :report and excluded.removedAt is null
            order by excluded.excludedAt desc, product.name, product.itm8""")
    List<ReportExcludedArticle> findActive(UUID storeId, ArticleExclusionReport report);

    @Query("""
            select excluded.product.itm8 from ReportExcludedArticle excluded
            where excluded.product.store.id = :storeId and excluded.report = :report and excluded.removedAt is null""")
    Set<String> findActiveItm8s(UUID storeId, ArticleExclusionReport report);

    @Query("""
            select excluded from ReportExcludedArticle excluded
            where excluded.product.id in :productIds and excluded.report = :report and excluded.removedAt is null""")
    List<ReportExcludedArticle> findActiveByProducts(Collection<UUID> productIds, ArticleExclusionReport report);

    @Query("""
            select excluded from ReportExcludedArticle excluded
            where excluded.id = :id and excluded.product.store.id = :storeId and excluded.report = :report
                and excluded.removedAt is null""")
    Optional<ReportExcludedArticle> findActiveInStore(UUID storeId, ArticleExclusionReport report, UUID id);
}
