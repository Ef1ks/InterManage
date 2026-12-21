package com.intermanage.backend.bakery.component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Odczyt skanu albo zdjęcia WZ piekarni przez model ({@link GeminiBakeryScanReader}): drukowana ilość i zwrot dopisany
 * długopisem. Model dostaje ponumerowaną listę artykułów i wskazuje numery z niej.
 */
public interface BakeryScanReader {

    /** {@code false} ukrywa odczyt w interfejsie; skan można wtedy tylko przypiąć i obejrzeć. */
    boolean available();

    Reading read(byte[] content, String contentType, List<String> articles);

    /**
     * Skan kilku WZ w jednym pliku (np. PDF ze wszystkimi WZ z faktury): każdy dokument z numerami swoich stron
     * (od 1) i pozycjami, jak w {@link #read}.
     */
    List<Document> readMany(byte[] content, String contentType, List<String> articles);

    record Reading(String documentNumber, LocalDate deliveryDate, List<Line> lines) {
    }

    record Document(List<Integer> pages, Reading reading) {
    }

    /**
     * {@code articleNo}: numer z listy artykułów (od 1, 0 = brak pasującego). {@code returnQuantity}: zwrot dopisany
     * długopisem ({@code null}, gdy go nie ma).
     */
    record Line(String name, BigDecimal quantity, BigDecimal returnQuantity, String note, int articleNo) {
    }

    /** Model niedostępny (brak klucza, limit, przeciążenie, nieczytelna odpowiedź). */
    class Unavailable extends RuntimeException {
        public Unavailable(String message) {
            super(message);
        }
    }
}
