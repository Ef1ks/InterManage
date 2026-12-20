package com.intermanage.backend.pricecheck.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.pricecheck.dto.ArticleMarginReport;
import com.intermanage.backend.pricecheck.dto.CadencierImportResponse;
import com.intermanage.backend.pricecheck.entity.ArticleMarginVerification;
import com.intermanage.backend.pricecheck.dto.IncidentImportResponse;
import com.intermanage.backend.pricecheck.dto.ReportSupplier;
import com.intermanage.backend.pricecheck.entity.ReportExcludedSupplier;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.pricecheck.entity.IncidentImport;
import com.intermanage.backend.pricecheck.dto.PriceCheckCategoryResponse;
import com.intermanage.backend.pricecheck.entity.PriceCheckCategory;
import com.intermanage.backend.pricecheck.dto.PriceCheckReviewResponse;
import com.intermanage.backend.pricecheck.entity.CadencierImport;
import com.intermanage.backend.pricecheck.dto.PriceCheckSettingsResponse;
import com.intermanage.backend.pricecheck.entity.PriceCheckReview;
import com.intermanage.backend.pricecheck.entity.PriceCheckSettings;
import com.intermanage.backend.pricecheck.dto.PriceOpportunityReport;
import com.intermanage.backend.pricecheck.entity.PriceOpportunityNote;

@Mapper
public interface PriceCheckMapper {

    @Mapping(target = "createdBy", source = "createdBy.displayName")
    PriceCheckReviewResponse toResponse(PriceCheckReview review);

    @Mapping(target = "importedBy", source = "importedBy.displayName")
    CadencierImportResponse toResponse(CadencierImport cadencierImport);

    @Mapping(target = "importedBy", source = "importedBy.displayName")
    IncidentImportResponse toResponse(IncidentImport incidentImport);

    PriceCheckCategoryResponse toResponse(PriceCheckCategory category);

    @Mapping(target = "code", source = "supplierCode")
    @Mapping(target = "name", source = "supplierName")
    ReportSupplier toResponse(ReportExcludedSupplier supplier);

    ReportSupplier toResponse(Supplier supplier);

    PriceOpportunityReport.Note toNote(PriceOpportunityNote note);

    @Mapping(target = "verifiedBy", source = "verifiedBy.displayName")
    ArticleMarginReport.Verification toResponse(ArticleMarginVerification verification);

    /** {@code settings} pusty = sklep jeszcze nie ustawił minimalnej marży. */
    @Mapping(target = "updatedBy", source = "updatedBy.displayName")
    PriceCheckSettingsResponse toResponse(PriceCheckSettings settings);
}
