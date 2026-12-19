package com.intermanage.backend.product.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.product.dto.ProductCodeLinkResponse;
import com.intermanage.backend.product.entity.ProductCodeLink;

@Mapper
public interface ProductCodeLinkMapper {

    @Mapping(target = "createdBy", source = "link.createdBy.displayName")
    @Mapping(target = "inMacro", expression = "java(link.getJobId() != null)")
    @Mapping(target = "articleQueued", expression = "java(link.getNoArticleAt() != null && link.getFileItemId() != null)")
    @Mapping(target = "newArticle", expression = "java(link.getArticleEan() != null)")
    ProductCodeLinkResponse toResponse(ProductCodeLink link, ProductCodeLinkResponse.Status status,
            boolean confirmed);
}
