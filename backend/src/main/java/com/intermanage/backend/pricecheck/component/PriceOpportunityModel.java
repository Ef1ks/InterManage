package com.intermanage.backend.pricecheck.component;

import java.util.List;

import com.intermanage.backend.pricecheck.entity.PriceOpportunityConfidence;

/** Model AI, który uzasadnia okazje cenowe z faktów policzonych przez serwer. */
public interface PriceOpportunityModel {

    boolean available();

    /**
     * Uzasadnienia artykułów w kolejności {@code facts} (opis artykułu w jednej linii); element {@code null} = model
     * pominął artykuł. Jedno zapytanie do modelu na całą listę.
     */
    List<Answer> explain(List<String> facts);

    record Answer(String why, String caution, PriceOpportunityConfidence confidence) {
    }
}
