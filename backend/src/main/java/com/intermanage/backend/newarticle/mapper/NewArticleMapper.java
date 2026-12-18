package com.intermanage.backend.newarticle.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.newarticle.dto.NewArticleResponse;
import com.intermanage.backend.newarticle.entity.NewArticle;

@Mapper
public interface NewArticleMapper {

    @Mapping(target = "createdBy", source = "article.createdBy.displayName")
    @Mapping(target = "supplier", source = "article.supplier.name")
    @Mapping(target = "articleLoaded", expression = "java(article.getStage() != com.intermanage.backend.newarticle.entity.NewArticleStage.ARTICLE)")
    @Mapping(target = "cardReady", expression = "java(article.getStage() == com.intermanage.backend.newarticle.entity.NewArticleStage.PRICES || article.getStage() == com.intermanage.backend.newarticle.entity.NewArticleStage.DONE)")
    NewArticleResponse toResponse(NewArticle article, NewArticleResponse.Status status);
}
