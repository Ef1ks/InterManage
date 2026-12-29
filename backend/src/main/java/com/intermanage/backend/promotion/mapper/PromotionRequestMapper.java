package com.intermanage.backend.promotion.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.promotion.dto.PromotionRequestResponse;
import com.intermanage.backend.promotion.entity.PromotionRequest;

@Mapper
public interface PromotionRequestMapper {

    @Mapping(target = "id", source = "request.id")
    @Mapping(target = "status", source = "status")
    @Mapping(target = "failure", source = "failure")
    @Mapping(target = "itemCount", source = "itemCount")
    @Mapping(target = "stepsDone", source = "macro.stepsDone")
    @Mapping(target = "stepsTotal", source = "macro.stepsTotal")
    @Mapping(target = "resumable", source = "macro.resumable")
    @Mapping(target = "computer", source = "macro.computer")
    @Mapping(target = "queuePosition", source = "macro.queuePosition")
    @Mapping(target = "note", source = "note")
    PromotionRequestResponse toResponse(PromotionRequest request, String status, String failure, int itemCount,
            AgentMacroApi.Job macro, String note);
}
