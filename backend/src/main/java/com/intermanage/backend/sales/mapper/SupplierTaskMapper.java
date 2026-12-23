package com.intermanage.backend.sales.mapper;

import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.sales.dto.SupplierTaskAnswerResponse;
import com.intermanage.backend.sales.dto.SupplierTaskListResponse;
import com.intermanage.backend.sales.entity.SupplierTask;
import com.intermanage.backend.sales.entity.SupplierTaskAnswer;
import com.intermanage.backend.sales.entity.SupplierTaskList;

@Mapper
public interface SupplierTaskMapper {

    @Mapping(target = "id", source = "list.id")
    @Mapping(target = "fileName", source = "list.fileName")
    @Mapping(target = "createdAt", source = "list.createdAt")
    SupplierTaskListResponse toResponse(SupplierTaskList list, List<SupplierTask> rows, List<String> skipped);

    SupplierTaskListResponse.Row toRow(SupplierTask task);

    SupplierTaskAnswerResponse toResponse(SupplierTaskAnswer answer);
}
