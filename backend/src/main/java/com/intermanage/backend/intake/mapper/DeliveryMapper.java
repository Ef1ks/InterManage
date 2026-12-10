package com.intermanage.backend.intake.mapper;

import java.math.BigDecimal;
import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.intake.dto.DeliveryResponse;
import com.intermanage.backend.intake.dto.FreshPriceResponse;
import com.intermanage.backend.intake.dto.IntakeSettingsResponse;
import com.intermanage.backend.intake.dto.InvoiceCandidate;
import com.intermanage.backend.intake.dto.DeliveryScanResponse;
import com.intermanage.backend.intake.entity.Delivery;
import com.intermanage.backend.intake.entity.DeliveryPhoto;
import com.intermanage.backend.intake.entity.IntakeFreshPrice;
import com.intermanage.backend.intake.entity.IntakeSupplierSettings;
import com.intermanage.backend.ksef.entity.KsefInvoice;
import com.intermanage.backend.supplier.entity.Supplier;

@Mapper
public interface DeliveryMapper {

    @Mapping(target = "id", source = "delivery.id")
    @Mapping(target = "kind", source = "delivery.kind")
    @Mapping(target = "status", source = "status")
    @Mapping(target = "supplier", source = "delivery.supplier")
    @Mapping(target = "temperatureAlert", source = "temperatureAlert")
    @Mapping(target = "photos", source = "photos")
    @Mapping(target = "canConfirm", source = "canConfirm")
    @Mapping(target = "progress", source = "progress")
    @Mapping(target = "createdBy", source = "delivery.createdBy.displayName")
    @Mapping(target = "createdAt", source = "delivery.createdAt")
    @Mapping(target = "confirmedBy", source = "delivery.confirmedBy.displayName")
    @Mapping(target = "cancelledBy", source = "delivery.cancelledBy.displayName")
    DeliveryResponse toResponse(Delivery delivery, String status, boolean temperatureAlert,
            List<DeliveryResponse.Photo> photos, boolean canConfirm, DeliveryResponse.Progress progress);

    @Mapping(target = "stage", source = "stage")
    @Mapping(target = "invoice", source = "invoice")
    @Mapping(target = "correction", source = "correction")
    @Mapping(target = "invoiceLinkedManually", expression = "java(delivery.getInvoiceLinkedBy() != null)")
    @Mapping(target = "invoicePickedByAi", source = "delivery.invoicePickedByAi")
    @Mapping(target = "invoiceAiReason", expression = "java(delivery.isInvoicePickedByAi()"
            + " || delivery.getKsefInvoiceId() == null ? delivery.getInvoiceAiReason() : null)")
    @Mapping(target = "fresh", source = "fresh")
    @Mapping(target = "autoEntry", source = "autoEntry")
    DeliveryResponse.Progress toProgress(Delivery delivery, String stage, DeliveryResponse.InvoiceRef invoice,
            DeliveryResponse.InvoiceRef correction, boolean fresh, boolean autoEntry);

    DeliveryResponse.InvoiceRef toInvoice(KsefInvoice invoice);

    @Mapping(target = "correction", expression = "java(invoice.isCorrection())")
    @Mapping(target = "numberMatches", source = "numberMatches")
    @Mapping(target = "takenBy", source = "takenBy")
    @Mapping(target = "entered", source = "entered")
    InvoiceCandidate toCandidate(KsefInvoice invoice, boolean numberMatches, java.time.LocalDate takenBy,
            boolean entered);

    @Mapping(target = "supplierId", source = "settings.supplier.id")
    @Mapping(target = "supplierCode", source = "settings.supplier.code")
    @Mapping(target = "supplierName", source = "settings.supplier.name")
    @Mapping(target = "assigneeId", source = "settings.assignee.id")
    @Mapping(target = "assigneeName", source = "settings.assignee.displayName")
    @Mapping(target = "entered", source = "entered")
    @Mapping(target = "withoutEdits", source = "withoutEdits")
    IntakeSettingsResponse.SupplierSetting toSupplierSetting(IntakeSupplierSettings settings, long entered,
            long withoutEdits);

    @Mapping(target = "supplierId", source = "supplier.id")
    @Mapping(target = "supplierCode", source = "supplier.code")
    @Mapping(target = "supplierName", source = "supplier.name")
    @Mapping(target = "fresh", constant = "false")
    @Mapping(target = "assigneeId", ignore = true)
    @Mapping(target = "assigneeName", ignore = true)
    @Mapping(target = "marginAlert", ignore = true)
    @Mapping(target = "autoEntry", constant = "false")
    @Mapping(target = "entered", source = "entered")
    @Mapping(target = "withoutEdits", source = "withoutEdits")
    IntakeSettingsResponse.SupplierSetting toSupplierSetting(Supplier supplier, long entered, long withoutEdits);

    @Mapping(target = "name", source = "displayName")
    IntakeSettingsResponse.Person toPerson(AppUser user);

    @Mapping(target = "id", source = "price.id")
    @Mapping(target = "deliveryId", source = "price.delivery.id")
    @Mapping(target = "supplierName", expression = "java(price.getDelivery().getSupplier() != null ? price.getDelivery().getSupplier().getName() : price.getDelivery().getSupplierName())")
    @Mapping(target = "documentNumber", source = "price.delivery.documentNumber")
    @Mapping(target = "deliveredAt", source = "price.delivery.createdAt")
    @Mapping(target = "itm8", source = "price.product.itm8")
    @Mapping(target = "ean", source = "price.product.ean")
    @Mapping(target = "name", source = "price.product.name")
    @Mapping(target = "status", expression = "java(price.getStatus().name())")
    @Mapping(target = "doneBy", source = "price.doneBy.displayName")
    @Mapping(target = "marginAlert", source = "marginAlert")
    @Mapping(target = "belowAlert", source = "belowAlert")
    @Mapping(target = "assignee", source = "assignee")
    @Mapping(target = "canDecide", source = "canDecide")
    FreshPriceResponse toFreshPrice(IntakeFreshPrice price, BigDecimal marginAlert, boolean belowAlert,
            String assignee, boolean canDecide);

    DeliveryResponse.SupplierRef toSupplier(Supplier supplier);

    @Mapping(target = "id", source = "photo.id")
    @Mapping(target = "kind", source = "photo.kind")
    @Mapping(target = "path", source = "path")
    @Mapping(target = "expiresAt", source = "photo.expiresAt")
    DeliveryResponse.Photo toPhoto(DeliveryPhoto photo, String path);

    @Mapping(target = "photoId", source = "photo.id")
    @Mapping(target = "nip", source = "photo.readNip")
    @Mapping(target = "name", source = "photo.readName")
    @Mapping(target = "documentNumber", source = "photo.readDocumentNumber")
    @Mapping(target = "documentDate", source = "photo.readDocumentDate")
    @Mapping(target = "supplier", source = "supplier")
    @Mapping(target = "readFailed", source = "readFailed")
    DeliveryScanResponse toScan(DeliveryPhoto photo, Supplier supplier, boolean readFailed);
}
