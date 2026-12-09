package com.intermanage.backend.collector.mapper;

import org.mapstruct.Mapper;

import com.intermanage.backend.collector.dto.CollectorNightSyncResponse;
import com.intermanage.backend.collector.entity.CollectorNightSync;

@Mapper
public interface CollectorNightSyncMapper {

    CollectorNightSyncResponse toResponse(CollectorNightSync night);
}
