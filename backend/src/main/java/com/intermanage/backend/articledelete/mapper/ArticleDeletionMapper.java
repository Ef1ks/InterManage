package com.intermanage.backend.articledelete.mapper;

import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.articledelete.component.ArticleDeleteMacro;
import com.intermanage.backend.articledelete.dto.ArticleDeletionResponse;
import com.intermanage.backend.articledelete.entity.ArticleDeletion;
import com.intermanage.backend.articledelete.entity.ArticleDeletionLine;
import com.intermanage.backend.product.dto.ProductCodeLinkResponse;

@Mapper
public interface ArticleDeletionMapper {

    @Mapping(target = "id", source = "deletion.id")
    @Mapping(target = "status", source = "status")
    @Mapping(target = "failure", source = "failure")
    @Mapping(target = "lines", source = "lines")
    @Mapping(target = "computer", source = "macro.computer")
    @Mapping(target = "queuePosition", source = "macro.queuePosition")
    @Mapping(target = "waitsForTransfer", expression = "java(macro == null && status.equals(\"WAITING\"))")
    ArticleDeletionResponse toResponse(ArticleDeletion deletion, String status, String failure,
            List<ArticleDeletionResponse.Line> lines, AgentMacroApi.Job macro);

    @Mapping(target = "id", source = "line.id")
    ArticleDeletionResponse.Line toLine(ArticleDeletionLine line, String state,
            List<ArticleDeletionResponse.Code> codes);

    ArticleDeletionResponse.Code toCode(ProductCodeLinkResponse link);

    ArticleDeleteMacro.Item toItem(ArticleDeletionLine line);
}
