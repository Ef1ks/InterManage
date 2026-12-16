package com.intermanage.backend.promotion.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Faktury do wyboru w ustawianiu promocji, najnowsze na górze. {@code more}: pasuje więcej, niż widać.
 * {@code connected}: sklep ma połączenie z KSeF. {@code listedSuppliersOnly}: konto widzi tylko dostawców z listy
 * dostawców sklepu.
 */
public record PromotionInvoices(List<Item> invoices, boolean more, boolean connected, boolean listedSuppliersOnly) {

    /**
     * {@code baseSupplier}: dostawca towaru przy refakturze bazy. {@code matchedItems}: nazwy pozycji, przez które
     * faktura pasuje do wyszukiwania (pusto, gdy pasuje tylko dostawca, numer albo kwota).
     */
    public record Item(UUID id, String invoiceNumber, LocalDate issueDate, String supplier, String baseSupplier,
            BigDecimal netAmount, BigDecimal grossAmount, List<String> matchedItems) {
    }
}
