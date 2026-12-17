package com.intermanage.backend.produceorder.mapper;

import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.produceorder.dto.ProduceCalendar;
import com.intermanage.backend.produceorder.dto.ProduceOrderProposal;
import com.intermanage.backend.produceorder.entity.ProduceCalendarRun;
import com.intermanage.backend.produceorder.entity.ProduceKind;
import com.intermanage.backend.produceorder.entity.ProduceKindName;

@Mapper
public interface ProduceCalendarMapper {

    ProduceCalendar.Run toRun(ProduceCalendarRun run);

    ProduceCalendar.Kind toKind(ProduceKind kind, List<ProduceKindName> articles);

    @Mapping(target = "name", source = "sampleName")
    ProduceCalendar.ArticleName toName(ProduceKindName name);

    @Mapping(target = "kindId", source = "id")
    ProduceOrderProposal.MissingKind toMissing(ProduceKind kind);
}
