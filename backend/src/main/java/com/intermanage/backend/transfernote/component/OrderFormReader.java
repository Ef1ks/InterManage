package com.intermanage.backend.transfernote.component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Odczyt skanów wydrukowanego formularza zamówienia garmażu z ilościami wpisanymi długopisem. */
public interface OrderFormReader {

    /** Wszystkie kartki naraz (zdjęcia i PDF-y w kolejności), pogrupowane w formularze według numeru zamówienia. */
    List<Form> read(List<Scan> scans);

    record Scan(byte[] content, String contentType) {
    }

    /** {@code store}: sklep zamawiający tak, jak stoi na kartce. */
    record Form(String orderNumber, String store, LocalDate deliveryDate, List<Line> lines) {
    }

    /**
     * {@code ordered}: wydrukowana ilość zamówiona, {@code delivered}: ilość wpisana długopisem ({@code null} = nie
     * wpisano). {@code handwritten}: towar dopisany długopisem, którego na formularzu nie było. {@code unsure}: liczba
     * nieczytelna albo poprawiana, {@code note} mówi dlaczego.
     */
    record Line(String name, String ean, BigDecimal ordered, BigDecimal delivered, boolean handwritten,
            boolean unsure, String note) {
    }
}
