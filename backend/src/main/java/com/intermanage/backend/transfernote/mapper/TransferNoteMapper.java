package com.intermanage.backend.transfernote.mapper;

import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.deliorder.entity.DeliOrder;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.transfernote.dto.TransferNoteResponse;
import com.intermanage.backend.transfernote.dto.TransferNoteTargets;
import com.intermanage.backend.transfernote.entity.TransferNote;
import com.intermanage.backend.transfernote.entity.TransferNoteLine;

@Mapper
public interface TransferNoteMapper {

    @Mapping(target = "id", source = "note.id")
    @Mapping(target = "kind", source = "note.kind")
    @Mapping(target = "status", source = "status")
    @Mapping(target = "failure", source = "failure")
    @Mapping(target = "deliveryDate", source = "note.deliveryDate")
    @Mapping(target = "createdAt", source = "note.createdAt")
    @Mapping(target = "order", source = "order")
    @Mapping(target = "warnings", source = "warnings")
    @Mapping(target = "lines", source = "lines")
    @Mapping(target = "countedById", source = "note.countedBy.id")
    @Mapping(target = "countedByName", source = "note.countedBy.displayName")
    @Mapping(target = "computer", source = "macro.computer")
    @Mapping(target = "queuePosition", source = "macro.queuePosition")
    TransferNoteResponse toResponse(TransferNote note, String status, String failure, boolean withdrawal,
            boolean receiptCorrection, boolean forReceipt, TransferNoteResponse.Order order, List<String> warnings, List<TransferNoteResponse.Line> lines,
            AgentMacroApi.Job macro);

    @Mapping(target = "removed", expression = "java(line.getRemovedAt() != null)")
    @Mapping(target = "changedByName", source = "line.changedBy.displayName")
    @Mapping(target = "candidates", source = "candidates")
    TransferNoteResponse.Line toLine(TransferNoteLine line, List<TransferNoteResponse.Candidate> candidates);

    TransferNoteResponse.Candidate toCandidate(Product product);

    @Mapping(target = "storeNumber", source = "store.number")
    @Mapping(target = "storeName", source = "store.name")
    @Mapping(target = "fulfilled", expression = "java(!order.getStatus().isOpen())")
    TransferNoteResponse.Order toOrder(DeliOrder order);

    TransferNoteTargets.TargetStore toStore(Store store);
}
