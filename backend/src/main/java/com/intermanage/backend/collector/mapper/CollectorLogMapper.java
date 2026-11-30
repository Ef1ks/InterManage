package com.intermanage.backend.collector.mapper;

import org.mapstruct.Mapper;

import com.intermanage.backend.collector.dto.CollectorLogResponse;
import com.intermanage.backend.collector.repository.CollectorLogRepository;

@Mapper
public interface CollectorLogMapper {

    CollectorLogResponse toResponse(CollectorLogRepository.Entry entry);
}
