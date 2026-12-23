package com.intermanage.backend.intake.mapper;

import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.intake.dto.DeliveryResponse;
import com.intermanage.backend.intake.dto.IntakeSettingsResponse;
import com.intermanage.backend.intake.dto.InvoiceCandidate;
import com.intermanage.backend.intake.dto.DeliveryScanResponse;
import com.intermanage.backend.intake.entity.Delivery;
import com.intermanage.backend.intake.entity.DeliveryPhoto;
import com.intermanage.backend.intake.entity.IntakeSupplierSettings;
import com.intermanage.backend.ksef.entity.KsefInvoice;
import com.intermanage.backend.supplier.entity.Supplier;

@Mapper
public interface DeliveryMapper {

    @Mapping(target = "id", source = "delivery.id")
    @Mapping(target = "kind", source = "delivery.kind")
    @Mapping(target = "category", source = "delivery.category")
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
    @Mapping(target = "autoEntry", source = "autoEntry")
    @Mapping(target = "duplicate", source = "duplicate")
    @Mapping(target = "sharedInvoice", source = "sharedInvoice")
    @Mapping(target = "xmlRegenerable", expression = "java(delivery.getEntryState()"
            + " == com.intermanage.backend.intake.entity.EntryState.FAILED && delivery.getXmlSavedAt() != null)")
    DeliveryResponse.Progress toProgress(Delivery delivery, String stage, DeliveryResponse.InvoiceRef invoice,
            DeliveryResponse.InvoiceRef correction, boolean autoEntry, DeliveryResponse.Duplicate duplicate,
            DeliveryResponse.Duplicate sharedInvoice);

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
    @Mapping(target = "supplierNip", source = "settings.supplier.nip")
    @Mapping(target = "entered", source = "entered")
    @Mapping(target = "withoutEdits", source = "withoutEdits")
    IntakeSettingsResponse.SupplierSetting toSupplierSetting(IntakeSupplierSettings settings, long entered,
            long withoutEdits);

    @Mapping(target = "supplierId", source = "supplier.id")
    @Mapping(target = "supplierCode", source = "supplier.code")
    @Mapping(target = "supplierName", source = "supplier.name")
    @Mapping(target = "supplierNip", source = "supplier.nip")
    @Mapping(target = "autoEntry", constant = "false")
    @Mapping(target = "invoiceDeliveries", constant = "false")
    @Mapping(target = "entered", source = "entered")
    @Mapping(target = "withoutEdits", source = "withoutEdits")
    IntakeSettingsResponse.SupplierSetting toSupplierSetting(Supplier supplier, long entered, long withoutEdits);


    DeliveryResponse.SupplierRef toSupplier(Supplier supplier);

    @Mapping(target = "id", source = "photo.id")
    @Mapping(target = "kind", source = "photo.kind")
    @Mapping(target = "path", source = "path")
    @Mapping(target = "expiresAt", source = "photo.expiresAt")
    @Mapping(target = "rotation", source = "photo.rotation")
    DeliveryResponse.Photo toPhoto(DeliveryPhoto photo, String path);

    @Mapping(target = "photoId", source = "photo.id")
    @Mapping(target = "nip", source = "photo.readNip")
    @Mapping(target = "name", source = "photo.readName")
    @Mapping(target = "documentNumber", source = "photo.readDocumentNumber")
    @Mapping(target = "documentDate", source = "photo.readDocumentDate")
    @Mapping(target = "supplier", source = "supplier")
    @Mapping(target = "readFailed", source = "readFailed")
    @Mapping(target = "rotation", source = "photo.rotation")
    DeliveryScanResponse toScan(DeliveryPhoto photo, Supplier supplier, boolean readFailed);
}
