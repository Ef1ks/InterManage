package com.intermanage.backend.layout.mapper;

import java.util.List;
import java.util.UUID;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.layout.dto.PageLayoutContent;
import com.intermanage.backend.layout.dto.PageLayoutVersion;
import com.intermanage.backend.layout.entity.PageLayout;

@Mapper
public interface PageLayoutMapper {

    @Mapping(target = "savedAt", source = "layout.createdAt")
    @Mapping(target = "savedBy", source = "layout.createdBy.displayName")
    @Mapping(target = "content", source = "content")
    PageLayoutVersion toVersion(PageLayout layout, List<String> stores, List<UUID> activeStores,
            PageLayoutContent content);
}
