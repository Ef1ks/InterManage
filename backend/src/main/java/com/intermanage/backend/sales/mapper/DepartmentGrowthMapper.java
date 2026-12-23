package com.intermanage.backend.sales.mapper;

import org.mapstruct.Mapper;

import com.intermanage.backend.sales.dto.DepartmentGrowthReport;
import com.intermanage.backend.sales.entity.DepartmentGrowthNote;

@Mapper
public interface DepartmentGrowthMapper {

    DepartmentGrowthReport.Note toNote(DepartmentGrowthNote note);
}
