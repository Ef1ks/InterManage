package com.intermanage.backend.transfernote.entity;

/** Skąd jest linia MM. Nazwa stałej trafia do bazy. */
public enum TransferLineSource {
    /** Pozycja wydrukowana na formularzu. */
    FORM,
    /** Towar dopisany długopisem na formularzu. */
    HANDWRITTEN,
    /** Dodana przez osobę kodem albo nazwą. */
    ADDED,
    /** Zmiana ilości z wycofywanej albo poprawianej MM. */
    CORRECTION,
    /** Pozycja MM drugiego sklepu, którą ten sklep przyjmuje. */
    TRANSFER
}
