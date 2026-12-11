package com.intermanage.backend.intake.dto;

/** Ustawienia dostawcy w automacie przyjęć: {@code autoEntry} = wprowadzanie bez akceptacji. */
public record SupplierSettingRequest(Boolean autoEntry) {
}
