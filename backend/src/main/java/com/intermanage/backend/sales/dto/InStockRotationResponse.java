package com.intermanage.backend.sales.dto;

import java.math.BigDecimal;

/**
 * Stan artykułu z kartoteki i sprzedaż tygodniowa w dniach na stanie ({@code days}); puste {@code weekly}, gdy po
 * żadnej dostawie z ostatniego roku nic się nie sprzedało.
 */
public record InStockRotationResponse(String itm8, BigDecimal stock, BigDecimal weekly, Integer days) {
}
