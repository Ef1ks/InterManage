package com.intermanage.backend.plucard.component;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.intermanage.backend.product.entity.Product;

/**
 * Sekcja wagi i format etykiety nowego kodu PLU. Ciasta i słodycze świeże (rejon 35) mają swoją wagę w sekcji 2, reszta
 * lady (tradycja) w sekcji 1. Pusty format = makro zostawia ten, który jest na karcie.
 */
@Component
public class PluSections {

    private static final String CAKES = "35";

    public record Section(String number, String labelFormat) {
    }

    private final Section counter;
    private final Section cakes;

    public PluSections(@Value("${app.plu-card.section:1}") String section,
            @Value("${app.plu-card.label-format:83}") String labelFormat,
            @Value("${app.plu-card.cakes-section:2}") String cakesSection,
            @Value("${app.plu-card.cakes-label-format:}") String cakesLabelFormat) {
        this.counter = new Section(section, labelFormat);
        this.cakes = new Section(cakesSection, cakesLabelFormat);
    }

    public Section of(Product product) {
        return CAKES.equals(product.getRegionCode()) ? cakes : counter;
    }
}
