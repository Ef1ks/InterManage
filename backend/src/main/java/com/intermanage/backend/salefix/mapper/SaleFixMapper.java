package com.intermanage.backend.salefix.mapper;

import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.salefix.component.SaleFixMacro;
import com.intermanage.backend.salefix.dto.SaleFixResponse;
import com.intermanage.backend.salefix.entity.SaleFix;
import com.intermanage.backend.salefix.entity.SaleFixLine;

@Mapper
public interface SaleFixMapper {

    @Mapping(target = "id", source = "fix.id")
    @Mapping(target = "status", source = "status")
    @Mapping(target = "failure", source = "failure")
    @Mapping(target = "itemCount", source = "itemCount")
    @Mapping(target = "results", source = "results")
    @Mapping(target = "stepsDone", source = "macro.stepsDone")
    @Mapping(target = "stepsTotal", source = "macro.stepsTotal")
    @Mapping(target = "computer", source = "macro.computer")
    @Mapping(target = "queuePosition", source = "macro.queuePosition")
    SaleFixResponse toResponse(SaleFix fix, String status, String failure, int itemCount,
            List<SaleFixResponse.Result> results, AgentMacroApi.Job macro);

    SaleFixResponse.Result toResult(String itm8, SaleFixMacro.Outcome outcome);

    @Mapping(target = "codes", source = "codes")
    SaleFixMacro.Item toItem(SaleFixLine line, List<String> codes);
}
