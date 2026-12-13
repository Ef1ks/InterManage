package com.intermanage.backend.admin.dto;

/** Opis żądania w logach panelu: obszar aplikacji (np. „Faktury KSeF”) i czynność (np. „Lista faktur”). */
public record RequestLogDescription(String area, String action) {
}
