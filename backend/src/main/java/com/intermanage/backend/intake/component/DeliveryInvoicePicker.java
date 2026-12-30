package com.intermanage.backend.intake.component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Wybór faktury dostawy ze zdjęcia dokumentu (WZ), gdy numer i data nie wystarczą: kilka faktur jednego dostawcy z tych
 * samych dni. Model porównuje numer WZ, datę, pozycje i ilości ze zdjęcia z fakturami KSeF.
 */
public interface DeliveryInvoicePicker {

    /** Czy serwer ma klucz do modelu. */
    boolean available();

    /** {@code photos}: kolejne strony dokumentu. {@code null}, gdy model nie odpowiedział. */
    Pick pick(List<Photo> photos, List<Candidate> candidates);

    record Photo(byte[] content, String contentType) {
    }

    /**
     * Faktura do wyboru; {@code no} od 1. {@code supplyDate}: data dostawy z faktury ({@code null}, gdy jej nie podaje),
     * {@code taken}: refaktura bazy przypięta już do innej WZ z tego dnia. {@code lines} z XML (puste, gdy XML jeszcze
     * nie pobrany).
     */
    record Candidate(int no, String invoiceNumber, LocalDate issueDate, LocalDate supplyDate, boolean taken,
            List<String> deliveryNotes,
            BigDecimal netAmount, BigDecimal grossAmount, List<Line> lines) {
    }

    record Line(String name, BigDecimal quantity, String unit) {
    }

    /** {@code no} 0 = żadna nie pasuje; {@code certain} tylko przy zgodnym numerze WZ albo ilościach. */
    record Pick(int no, boolean certain, String reason) {
    }
}
