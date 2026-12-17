package com.intermanage.backend.produceorder.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.produceorder.entity.ProduceCalendarRun;
import com.intermanage.backend.produceorder.entity.ProduceCategory;

/**
 * Kalendarz sezonowości, wspólny dla wszystkich sklepów.
 *
 * @param aiAvailable  czy klucz modelu jest ustawiony
 * @param newNames     ile nazw artykułów ze wszystkich sklepów nie ma jeszcze rodzaju
 * @param undescribed  ile rodzajów nie ma jeszcze sezonu
 * @param notProduce   nazwy uznane za coś innego niż warzywa i owoce
 */
public record ProduceCalendar(boolean aiAvailable, int newNames, int undescribed, Run run, List<Kind> kinds,
        List<ArticleName> notProduce) {

    public record Run(UUID id, ProduceCalendarRun.Status status, ProduceCalendarRun.Stage stage, int doneCount,
            int totalCount, String message, Instant startedAt, Instant finishedAt) {
    }

    /** @param monthOrigins 12 znaków od stycznia: P = polski, I = z importu, - = praktycznie brak */
    public record Kind(UUID id, String name, ProduceCategory category, boolean core, List<Integer> monthDemand,
            String monthOrigins, Integer shelfLifeDays, String note, Instant editedAt, List<ArticleName> articles) {
    }

    public record ArticleName(String nameKey, String name) {
    }
}
