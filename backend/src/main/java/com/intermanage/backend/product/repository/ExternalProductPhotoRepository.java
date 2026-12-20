package com.intermanage.backend.product.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.product.entity.ExternalProductPhoto;

public interface ExternalProductPhotoRepository extends JpaRepository<ExternalProductPhoto, ExternalProductPhoto.Key> {

    @Query("select p from ExternalProductPhoto p where p.id.code in :codes and p.url is not null")
    List<ExternalProductPhoto> findFound(Collection<String> codes);

    /**
     * Kody bez zdjęcia z portalu, których źródło jeszcze nie sprawdzało albo sprawdzało dawno. Pomija kody sklepowe (2…).
     */
    @Query(nativeQuery = true, value = """
            select p.code from product_photos p
            left join external_product_photos e on e.code = p.code and e.source = :source
            where p.url is null and p.code !~ '^0?2'
              and (e.code is null or e.checked_at < case when e.url is null then cast(:missingBefore as timestamptz)
                                                         else cast(:foundBefore as timestamptz) end)
            order by e.checked_at nulls first, p.code
            limit :size""")
    List<String> findDue(String source, Instant foundBefore, Instant missingBefore, int size);
}
