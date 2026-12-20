package com.intermanage.backend.offer.mapper;

import java.math.BigDecimal;
import java.time.Instant;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.offer.dto.OfferCartLine;
import com.intermanage.backend.offer.dto.OfferOrderResponse;
import com.intermanage.backend.offer.dto.OfferOrderSummary;
import com.intermanage.backend.offer.dto.OfferPriceResponse;
import com.intermanage.backend.offer.dto.OfferSenderResponse;
import com.intermanage.backend.offer.dto.OfferSettings;
import com.intermanage.backend.offer.dto.SupplierOfferSummary;
import com.intermanage.backend.offer.entity.OfferOrder;
import com.intermanage.backend.offer.entity.OfferOrderLine;
import com.intermanage.backend.offer.entity.OfferProduct;
import com.intermanage.backend.offer.entity.OfferSender;
import com.intermanage.backend.offer.entity.OfferStoreSettings;
import com.intermanage.backend.offer.entity.SupplierOffer;
import com.intermanage.backend.offer.service.OfferOrderService.LineSales;

@Mapper
public interface SupplierOfferMapper {

    SupplierOfferSummary toSummary(SupplierOffer offer);

    OfferSettings toSettings(OfferStoreSettings settings);

    @Mapping(target = "id", source = "sender.id")
    @Mapping(target = "address", source = "sender.address")
    @Mapping(target = "name", source = "sender.name")
    @Mapping(target = "lastOfferAt", source = "lastOfferAt")
    @Mapping(target = "receivedToday", source = "receivedToday")
    OfferSenderResponse toSender(OfferSender sender, Instant lastOfferAt, boolean receivedToday);

    OfferPriceResponse toPrice(OfferProduct product, String senderName, BigDecimal piecePrice, Integer pieces);

    OfferCartLine toCartLine(OfferProduct product, String senderName, boolean available);

    OfferOrderSummary toOrder(OfferOrder order, String orderedByName);

    @Mapping(target = "soldMargin", source = "sales.soldMargin")
    OfferOrderResponse.Line toOrderLine(OfferOrderLine line, LineSales sales);
}
