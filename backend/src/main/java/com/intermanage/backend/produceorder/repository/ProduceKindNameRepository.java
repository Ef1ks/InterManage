package com.intermanage.backend.produceorder.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.produceorder.entity.ProduceKindName;

public interface ProduceKindNameRepository extends JpaRepository<ProduceKindName, String> {

    @Query("select n from ProduceKindName n left join fetch n.kind order by n.sampleName")
    List<ProduceKindName> findAllWithKind();
}
