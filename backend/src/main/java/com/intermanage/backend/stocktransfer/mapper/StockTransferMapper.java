package com.intermanage.backend.stocktransfer.mapper;

import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.stocktransfer.dto.StockTransferResponse;
import com.intermanage.backend.stocktransfer.entity.StockTransfer;
import com.intermanage.backend.stocktransfer.entity.StockTransferLine;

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

    StockTransferResponse.Line toLine(StockTransferLine line, String state);
}
