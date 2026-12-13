package com.intermanage.backend.offer.mapper;

import java.time.Instant;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.dataentry.repository.DataEntryCatalogRepository.CatalogProduct;
import com.intermanage.backend.offer.dto.OfferCatalogArticle;
import com.intermanage.backend.offer.dto.OfferSenderResponse;
import com.intermanage.backend.offer.dto.SupplierOfferLineResponse;
import com.intermanage.backend.offer.dto.SupplierOfferSummary;
import com.intermanage.backend.offer.entity.OfferSender;
import com.intermanage.backend.offer.entity.SupplierOffer;
import com.intermanage.backend.offer.entity.SupplierOfferLine;
import com.intermanage.backend.product.service.ProductPhotoStore.StoredPhoto;

@Mapper
public interface SupplierOfferMapper {

    SupplierOfferSummary toSummary(SupplierOffer offer);

    OfferCatalogArticle toArticle(CatalogProduct product);

    @Mapping(target = "id", source = "sender.id")
    @Mapping(target = "address", source = "sender.address")
    @Mapping(target = "name", source = "sender.name")
    @Mapping(target = "lastOfferAt", source = "lastOfferAt")
    @Mapping(target = "receivedToday", source = "receivedToday")
    OfferSenderResponse toSender(OfferSender sender, Instant lastOfferAt, boolean receivedToday);

    @Mapping(target = "position", source = "line.position")
    @Mapping(target = "name", source = "line.name")
    @Mapping(target = "article", source = "article")
    @Mapping(target = "photoChecked", source = "photo.checked")
    @Mapping(target = "photoUrl", source = "photo.url")
    @Mapping(target = "photoThumbnailUrl", source = "photo.thumbnailUrl")
    SupplierOfferLineResponse toLine(SupplierOfferLine line, OfferCatalogArticle article, StoredPhoto photo);
}
