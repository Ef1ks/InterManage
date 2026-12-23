package com.intermanage.backend.whatsapp.component;

import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.intake.entity.Delivery;
import com.intermanage.backend.intake.entity.DiscrepancyResolution;
import com.intermanage.backend.intake.service.DeliveryIntakeService;

/** Opis przyjętej dostawy na grupę WhatsApp ({@code *pogrubienie*}). */
public final class DeliveryMessageText {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm");

    private DeliveryMessageText() {
    }

    public static String of(Delivery delivery) {
        List<String> lines = new ArrayList<>();
        String supplier = delivery.getSupplier() != null ? delivery.getSupplier().getName()
                : delivery.getSupplierName();
        lines.add("*Dostawa przyjęta" + (supplier == null ? "" : ": " + supplier.replace("*", "").strip()) + "*");
        switch (delivery.getCategory()) {
            case COST -> lines.add("Dostawa kosztowa");
            case FREE -> lines.add("Gratis");
            case BASE -> lines.add("Dostawa z bazy");
            case STANDARD -> {
            }
        }
        if (delivery.getDocumentNumber() != null) {
            lines.add("Dokument: " + delivery.getDocumentNumber() + (delivery.getDocumentDate() == null ? ""
                    : " z " + DAY.format(delivery.getDocumentDate())));
        }
        if (!delivery.isQuantitiesMatch()) {
            lines.add("⚠️ Niezgodność: " + delivery.getDiscrepancyNote());
            lines.add(delivery.getDiscrepancyResolution() == DiscrepancyResolution.CORRECTION
                    ? "Dostawca wystawi korektę." : "Dostawca wystawi fakturę na mniejszą ilość.");
        }
        temperature(lines, "Chłodzone", delivery.getChilledTemperature(), DeliveryIntakeService.CHILLED_MAX);
        temperature(lines, "Mrożone", delivery.getFrozenTemperature(), DeliveryIntakeService.FROZEN_MAX);
        if (delivery.getDescription() != null) {
            lines.add("Uwagi: " + delivery.getDescription());
        }
        lines.add("Przyjęcie: " + delivery.getCreatedBy().getDisplayName() + ", "
                + TIME.format(delivery.getCreatedAt().atZone(StoreTime.ZONE)));
        return String.join("\n", lines);
    }

    private static void temperature(List<String> lines, String goods, BigDecimal value, BigDecimal max) {
        if (value != null) {
            boolean tooWarm = value.compareTo(max) > 0;
            lines.add((tooWarm ? "⚠️ " : "") + goods + ": " + value.toPlainString().replace('.', ',') + " °C"
                    + (tooWarm ? " (poza normą)" : ""));
        }
    }
}
