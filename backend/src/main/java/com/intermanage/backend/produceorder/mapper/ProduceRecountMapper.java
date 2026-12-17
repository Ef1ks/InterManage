package com.intermanage.backend.produceorder.mapper;

import java.math.BigDecimal;
import java.math.RoundingMode;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.produceorder.dto.ProduceRecountList;
import com.intermanage.backend.produceorder.entity.ProduceRecount;

@Mapper
public interface ProduceRecountMapper {

    @Mapping(target = "id", source = "recount.id")
    @Mapping(target = "countedBy", source = "recount.countedBy.displayName")
    @Mapping(target = "difference", expression = "java(difference(recount))")
    ProduceRecountList.Counted toCounted(ProduceRecount recount, boolean loaded);

    default BigDecimal difference(ProduceRecount recount) {
        return recount.getUnitCost() == null ? null
                : recount.getQuantity().subtract(recount.getStockBefore()).multiply(recount.getUnitCost())
                        .setScale(2, RoundingMode.HALF_UP);
    }
}
