package com.intermanage.backend.plucard.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.plucard.dto.PluCodeResponse;
import com.intermanage.backend.plucard.entity.PluCodeRequest;

@Mapper
public interface PluCodeMapper {

    @Mapping(target = "id", source = "request.id")
    @Mapping(target = "createdAt", source = "request.createdAt")
    @Mapping(target = "newScaleCode", expression = "java(request.getCodeLinkId() != null)")
    @Mapping(target = "withPluCard", expression = "java(request.getComposition() != null "
            + "|| request.getProducer() != null || request.getStorage() != null)")
    @Mapping(target = "textsOnly", source = "request.textsOnly")
    @Mapping(target = "removePlu", source = "request.removePlu")
    @Mapping(target = "failure", source = "failure")
    @Mapping(target = "status", source = "status")
    @Mapping(target = "pluCode", source = "pluCode")
    @Mapping(target = "computer", source = "macro.computer")
    @Mapping(target = "queuePosition", source = "macro.queuePosition")
    PluCodeResponse toResponse(PluCodeRequest request, String status, String pluCode, String failure,
            AgentMacroApi.Job macro);
}
