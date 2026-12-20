package com.intermanage.backend.offer.component;

import java.util.List;
import java.util.Map;

/** Dopasowanie podrodziny towarom hurtowni, których nie zna żadna kartoteka. */
public interface OfferCategoryModel {

    boolean available();

    /**
     * @param nomenclature kod i nazwa całej nomenklatury, w kolejności kodów
     * @param names        nazwy towarów z oferty
     * @return kod podrodziny po numerze towaru na liście (od 0); brak wpisu = model nie odpowiedział
     */
    Map<Integer, String> categorize(Map<String, String> nomenclature, List<String> names);
}
