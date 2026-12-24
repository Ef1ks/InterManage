package com.intermanage.backend.storeprotocol.mapper;

import java.math.BigDecimal;
import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.storeprotocol.dto.ProtocolDraft;
import com.intermanage.backend.storeprotocol.dto.StoreProtocolResponse;
import com.intermanage.backend.storeprotocol.entity.StoreProtocol;
import com.intermanage.backend.storeprotocol.entity.StoreProtocolLine;

@Mapper
public interface StoreProtocolMapper {

    @Mapping(target = "id", source = "protocol.id")
    @Mapping(target = "kind", source = "protocol.kind")
    @Mapping(target = "copies", source = "protocol.copies")
    @Mapping(target = "createdAt", source = "protocol.createdAt")
    @Mapping(target = "status", source = "status")
    @Mapping(target = "failure", source = "failure")
    @Mapping(target = "label", expression = "java(protocol.getKind().label())")
    @Mapping(target = "lines", source = "lines")
    @Mapping(target = "computer", source = "macro.computer")
    @Mapping(target = "queuePosition", source = "macro.queuePosition")
    StoreProtocolResponse toResponse(StoreProtocol protocol, String status, String failure,
            List<StoreProtocolLine> lines, AgentMacroApi.Job macro);

    ProtocolDraft.Candidate toCandidate(Product product);

    @Mapping(target = "unit", source = "unit")
    @Mapping(target = "candidates", expression = "java(java.util.List.of())")
    ProtocolDraft.Item toItem(Product product, String unit, BigDecimal unitNet, BigDecimal quantity, String readName,
            String note);
}
