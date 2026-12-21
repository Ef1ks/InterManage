package com.intermanage.backend.produceorder.mapper;

import org.mapstruct.Mapper;

import com.intermanage.backend.produceorder.dto.ProduceDeliveryDays;
import com.intermanage.backend.produceorder.entity.ProduceDeliveryDay;

@Mapper
public interface ProduceDeliveryDayMapper {

    ProduceDeliveryDays.Day toDay(ProduceDeliveryDay day);
}
