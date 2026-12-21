package com.intermanage.backend.produce.mapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.produce.dto.ProduceLinkCandidate;
import com.intermanage.backend.produce.dto.ProduceOverview;
import com.intermanage.backend.produce.entity.ProduceBatch;
import com.intermanage.backend.produce.entity.ProduceLine;

@Mapper
public interface ProduceMapper {

    @Mapping(target = "id", source = "batch.id")
    @Mapping(target = "source", source = "batch.source")
    @Mapping(target = "createdBy", source = "batch.createdBy.displayName")
    @Mapping(target = "hidesUnchangedAt", source = "hidesUnchangedAt")
    @Mapping(target = "lineCount", source = "lineCount")
    @Mapping(target = "changedCount", source = "changedCount")
    @Mapping(target = "lines", source = "lines")
    ProduceOverview.Batch toBatch(ProduceBatch batch, Instant hidesUnchangedAt, int lineCount, int changedCount,
            List<ProduceOverview.Line> lines);

    @Mapping(target = "id", source = "line.id")
    @Mapping(target = "loadedPrice", source = "line.salePrice")
    @Mapping(target = "salePrice", source = "salePrice")
    @Mapping(target = "promoPrice", source = "promoPrice")
    @Mapping(target = "promoTo", source = "promoTo")
    @Mapping(target = "stores", source = "stores")
    @Mapping(target = "itm8", source = "itm8")
    @Mapping(target = "newArticle", source = "newArticle")
    @Mapping(target = "otherDeliveries", source = "otherDeliveries")
    @Mapping(target = "category", source = "category")
    ProduceOverview.Line toLine(ProduceLine line, String itm8, boolean newArticle, String category, BigDecimal salePrice,
            BigDecimal promoPrice, LocalDate promoTo, List<ProduceOverview.StorePrice> stores,
            List<ProduceOverview.OtherDelivery> otherDeliveries);

    @Mapping(target = "batchId", source = "batch.id")
    @Mapping(target = "source", source = "batch.source")
    @Mapping(target = "supplierName", source = "batch.supplierName")
    @Mapping(target = "documentNumber", source = "batch.documentNumber")
    @Mapping(target = "documentDate", source = "batch.documentDate")
    ProduceOverview.OtherDelivery toOtherDelivery(ProduceLine line);

    @Mapping(target = "nomenclature", source = "subfamilyCode")
    ProduceLinkCandidate toCandidate(Product product);
}
