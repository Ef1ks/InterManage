package com.intermanage.backend.produceorder.mapper;

import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.produceorder.dto.ProduceLeaflets;
import com.intermanage.backend.produceorder.dto.ProduceOrderProposal;
import com.intermanage.backend.produceorder.entity.ProduceKind;
import com.intermanage.backend.produceorder.entity.ProduceLeafletForm;
import com.intermanage.backend.produceorder.entity.ProduceLeafletLine;

@Mapper
public interface ProduceLeafletMapper {

    @Mapping(target = "number", source = "form.portalNumber")
    @Mapping(target = "read", expression = "java(form.getReadAt() != null)")
    ProduceLeaflets.Form toForm(ProduceLeafletForm form, List<ProduceLeaflets.Line> lines);

    @Mapping(target = "kindId", source = "line.kind.id")
    @Mapping(target = "kindName", source = "line.kind.name")
    @Mapping(target = "edited", expression = "java(line.getEditedAt() != null)")
    ProduceLeaflets.Line toLine(ProduceLeafletLine line, List<String> articles);

    ProduceLeaflets.Kind toKind(ProduceKind kind);

    @Mapping(target = "dateFrom", source = "form.validFrom")
    @Mapping(target = "dateTo", source = "form.validTo")
    @Mapping(target = "orderUntil", source = "form.orderUntil")
    @Mapping(target = "deliveries", source = "form.deliveries")
    ProduceOrderProposal.Promotion toPromotion(ProduceLeafletLine line);
}
