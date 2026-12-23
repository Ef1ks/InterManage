package com.intermanage.backend.assistant.component;

import java.math.BigDecimal;
import java.util.List;

/**
 * Odczyt dowolnego dokumentu z towarami dołączonego do pytania (WZ dostawcy, faktura, lista). Co z nim zrobić, mówi
 * osoba, więc odczyt niczego nie zakłada. Testy podstawiają własny odczyt.
 */
public interface AssistantDocumentReader {

    /** Wszystkie pliki pytania naraz, w kolejności. */
    Document read(List<AssistantPhotoReader.Photo> files);

    /** {@code title}: rodzaj, numer i data z nagłówka, {@code issuer}: kto wystawił. */
    record Document(String title, String issuer, List<Line> lines) {
    }

    /**
     * {@code name}: nazwa z dokumentu bez krotności i numerów dostawcy, {@code fullName}: ta sama z rozwiniętą marką i
     * skrótami. {@code quantity}: liczba z kolumny ilości, {@code pack}: ile sztuk ma opakowanie, gdy ilość jest w
     * opakowaniach ({@code null} = ilość jest w sztukach albo kg). {@code details}: pozostałe kolumny (cena, data
     * ważności, partia). {@code note}: co jest nieczytelne.
     */
    record Line(String name, String fullName, String ean, BigDecimal quantity, BigDecimal pack, String details,
            String note) {
    }
}
