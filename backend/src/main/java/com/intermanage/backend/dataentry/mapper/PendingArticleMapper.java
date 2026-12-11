package com.intermanage.backend.dataentry.mapper;

import org.mapstruct.Mapper;

import com.intermanage.backend.dataentry.dto.PendingArticle;
import com.intermanage.backend.product.entity.ProductDraft;

@Mapper
public interface PendingArticleMapper {

    PendingArticle toPending(ProductDraft draft);
}
