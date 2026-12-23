package com.intermanage.backend.stocktransfer.mapper;

import java.util.ArrayList;
import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.document.dto.GratisArticleItem;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.stocktransfer.dto.StockTransferDraft;
import com.intermanage.backend.stocktransfer.dto.StockTransferResponse;
import com.intermanage.backend.stocktransfer.entity.StockTransfer;
import com.intermanage.backend.stocktransfer.entity.StockTransferLine;
import com.intermanage.backend.stocktransfer.entity.StockTransferTarget;

@Mapper
public interface StockTransferMapper {

    @Mapping(target = "id", source = "transfer.id")
    @Mapping(target = "status", source = "status")
    @Mapping(target = "failure", source = "failure")
    @Mapping(target = "lines", source = "lines")
    @Mapping(target = "computer", source = "macro.computer")
    @Mapping(target = "queuePosition", source = "macro.queuePosition")
    StockTransferResponse toResponse(StockTransfer transfer, String status, String failure,
            List<StockTransferResponse.Line> lines, AgentMacroApi.Job macro);

    default StockTransferResponse.Line toLine(StockTransferLine line, String state) {
        List<StockTransferResponse.Item> to = new ArrayList<>();
        to.add(new StockTransferResponse.Item(line.getToItm8(), line.getToEan(), line.getToName(),
                line.getToQuantity()));
        line.getOthers().forEach(other -> to.add(toItem(other)));
        return new StockTransferResponse.Line(line.getId(), line.getProposalId(), state,
                new StockTransferResponse.Item(line.getFromItm8(), line.getFromEan(), line.getFromName(),
                        line.getFromQuantity()), to);
    }

    StockTransferResponse.Item toItem(StockTransferTarget target);

    StockTransferDraft.Candidate toCandidate(Product product);

    StockTransferDraft.Candidate toCandidate(GratisArticleItem article);
}
