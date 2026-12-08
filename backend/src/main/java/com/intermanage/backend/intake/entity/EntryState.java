package com.intermanage.backend.intake.entity;

/** Wprowadzanie dostawy przez serwer. Nazwa stałej trafia do bazy ({@code deliveries.entry_state}). */
public enum EntryState {
    /** Podgląd zmian gotowy, czeka na akceptację. */
    PREVIEW,
    /** Zaakceptowana: plik XML czeka na zapis agenta na komputerze sklepu. */
    SAVING,
    /** Plik zapisany, makro zamyka dostawę z wydrukiem. */
    CLOSING,
    /** Dostawa zamknięta. */
    ENTERED,
    /** Coś się nie udało (opis w {@code entry_error}); można spróbować jeszcze raz. */
    FAILED,
    /** Automat nie poradzi sobie z fakturą: wymaga wprowadzenia ręcznego. */
    MANUAL
}
