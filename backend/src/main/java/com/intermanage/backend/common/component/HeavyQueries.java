package com.intermanage.backend.common.component;

import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Limit ciężkich zapytań raportów liczonych równolegle (sumy sprzedaży sklepów, przyjęcia wszystkich sklepów). Pula ma
 * 10 połączeń, a jeden raport kilku sklepów otwierał ich naraz kilkanaście. Inne żądania (okno łączenia artykułów,
 * zwykłe strony) czekały wtedy na połączenie do 30 s. Z limitem raporty biorą najwyżej {@code app.heavy-queries}
 * połączeń, a reszta puli zostaje dla pozostałych żądań.
 * <p>
 * Zadanie z limitem nie może czekać na inne zadanie z limitem (zakleszczenie): limit obejmuje tylko samo zapytanie.
 */
@Component
public class HeavyQueries {

    private final Semaphore slots;

    public HeavyQueries(@Value("${app.heavy-queries:4}") int permits) {
        this.slots = new Semaphore(permits, true);
    }

    public <T> T run(Supplier<T> query) {
        try {
            slots.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        try {
            return query.get();
        } finally {
            slots.release();
        }
    }
}
