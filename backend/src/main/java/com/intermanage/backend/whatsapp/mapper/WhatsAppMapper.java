package com.intermanage.backend.whatsapp.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.whatsapp.component.WhatsAppClient;
import com.intermanage.backend.whatsapp.dto.WhatsAppStatusResponse;
import com.intermanage.backend.whatsapp.entity.WhatsAppDeliveryMessage;
import com.intermanage.backend.whatsapp.entity.WhatsAppStoreSettings;

@Mapper
public interface WhatsAppMapper {

    @Mapping(target = "configured", source = "configured")
    @Mapping(target = "waiting", source = "waiting")
    @Mapping(target = "lastSentAt", source = "last.sentAt")
    @Mapping(target = "lastError", source = "last.lastError")
    WhatsAppStatusResponse toStatus(boolean configured, WhatsAppClient.Session session,
            WhatsAppStoreSettings settings, WhatsAppDeliveryMessage last, long waiting);
}
