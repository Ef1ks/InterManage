package com.intermanage.backend.product.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.product.dto.ProductCodeLinkResponse;
import com.intermanage.backend.product.entity.ProductCodeLink;

@Mapper
public interface ProductCodeLinkMapper {

    @Mapping(target = "createdBy", source = "link.createdBy.displayName")
    ProductCodeLinkResponse toResponse(ProductCodeLink link, ProductCodeLinkResponse.Status status,
            boolean confirmed);
}
